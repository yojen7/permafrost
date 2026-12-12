package io.github.yojen7.permafrost.probe

import android.app.KeyguardManager
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import android.security.keystore.UserNotAuthenticatedException
import java.io.File
import java.security.KeyStore
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec

/** What the probe needs from the screen: the report, the clock and the system prompt. */
interface ProbeHost {
    /** Adds one line to the report. Any thread. */
    fun log(line: String)

    /** Milliseconds since the tap on a Run button. */
    fun sinceTap(): Double

    /** Shows the device-credential prompt bound to [crypto] and waits for its end. Not on the main thread. */
    fun prompt(subtitle: String, crypto: BiometricPrompt.CryptoObject): PromptOutcome
}

class PromptOutcome(
    val kind: Kind,
    /** Since the tap: when `authenticate` was called. */
    val shownAt: Double,
    /** Since the tap: when the callback came. */
    val endedAt: Double,
    val authenticationType: Int = 0,
    val errorCode: Int = 0,
    val message: String = "",
    val error: Throwable? = null,
    val pausesWhileShowing: Int = 0,
    val stopsWhileShowing: Int = 0,
    val cancelledInOnStop: Boolean = false,
) {
    enum class Kind { SUCCEEDED, ERROR, THREW, SKIPPED, TIMED_OUT }
}

/**
 * One run of the probe, on a worker thread. Each step logs PASS, FAIL or SKIP; a failed step
 * does not stop the later ones that can still run. The keys are throwaway, the inputs are fixed
 * public bytes, and nothing secret is logged: only lengths, outcomes, times and exceptions.
 */
class Probe(
    private val context: Context,
    private val host: ProbeHost,
    private val strongBox: Boolean,
) {
    private enum class Verdict { PASS, FAIL, SKIP }

    private class Result(val verdict: Verdict, val note: String)

    private val results = LinkedHashMap<Int, Result>()
    private val titles = LinkedHashMap<Int, String>()
    private val placement = if (strongBox) "StrongBox" else "TEE"

    fun run() {
        header()
        try {
            step(1, "Environment") { environment() }
            if (secure) {
                // Also without the StrongBox feature: the failure itself is part of the answer.
                keySteps()
            } else {
                for ((n, t) in listOf(2 to "HMAC key", 3 to "HMAC key: security level", 4 to "HMAC without a prompt",
                    5 to "HMAC through the prompt", 6 to "Per-operation", 7 to "Variant W: AES-256-GCM")) {
                    step(n, t) { Result(Verdict.SKIP, "no secure screen lock") }
                }
            }
        } catch (t: Throwable) {
            host.log("Unexpected error: ${describe(t)}")
        } finally {
            step(8, "Cleanup") { cleanup() }
            summary()
        }
    }

    // ---- steps ----------------------------------------------------------------------------

    private var secure = false
    private var hasStrongBox = false

    private fun environment(): Result {
        val pm = context.packageManager
        detail("API level ${Build.VERSION.SDK_INT}, security patch ${Build.VERSION.SECURITY_PATCH}")
        val features = pm.systemAvailableFeatures
        fun feature(name: String): String {
            val f = features.firstOrNull { it.name == name } ?: return "absent"
            return "present, version ${f.version}"
        }
        hasStrongBox = pm.hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE)
        detail("FEATURE_STRONGBOX_KEYSTORE: ${feature(PackageManager.FEATURE_STRONGBOX_KEYSTORE)}" +
            " (hasSystemFeature: $hasStrongBox)")
        detail("FEATURE_HARDWARE_KEYSTORE: ${feature(PackageManager.FEATURE_HARDWARE_KEYSTORE)}")
        val keyguard = context.getSystemService(KeyguardManager::class.java)
        secure = keyguard.isDeviceSecure
        detail("KeyguardManager.isDeviceSecure: $secure, isDeviceLocked: ${keyguard.isDeviceLocked}")
        val can = try {
            val r = context.getSystemService(BiometricManager::class.java)
                .canAuthenticate(BiometricManager.Authenticators.DEVICE_CREDENTIAL)
            "${canAuthenticateName(r)} ($r)"
        } catch (t: Throwable) {
            "threw ${describe(t)}"
        }
        detail("BiometricManager.canAuthenticate(DEVICE_CREDENTIAL): $can")
        val stale = deleteProbeKeys()
        detail("probe keys left by an earlier run: ${if (stale.isEmpty()) "none" else "deleted ${stale.joinToString()}"}")
        return when {
            !secure -> Result(Verdict.FAIL, "no secure screen lock: set a PIN or password and run again")
            strongBox && !hasStrongBox -> Result(Verdict.FAIL, "no StrongBox feature; the StrongBox steps should fail")
            else -> Result(Verdict.PASS, "")
        }
    }

    private fun keySteps() {
        // 2. The HMAC key of design section 2.2.
        var hmac: SecretKey? = null
        step(2, "HMAC-SHA256 key, 256 bits, PURPOSE_SIGN, $placement") {
            detail("setIsStrongBoxBacked($strongBox), setUserAuthenticationRequired(true),")
            detail("setUserAuthenticationParameters(0, AUTH_DEVICE_CREDENTIAL), setUnlockedDeviceRequired(true)")
            val spec = KeyGenParameterSpec.Builder(HMAC_ALIAS, KeyProperties.PURPOSE_SIGN)
                .setKeySize(256)
                .setIsStrongBoxBacked(strongBox)
                .setUserAuthenticationRequired(true)
                .setUserAuthenticationParameters(0, KeyProperties.AUTH_DEVICE_CREDENTIAL)
                .setUnlockedDeviceRequired(true)
                .build()
            val (key, result) = generate(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, spec)
            hmac = key
            result
        }
        val key = hmac
        if (key == null) {
            step(3, "HMAC key: security level") { Result(Verdict.SKIP, "no key") }
            step(4, "HMAC without a prompt") { Result(Verdict.SKIP, "no key") }
            step(5, "HMAC through the prompt") { Result(Verdict.SKIP, "no key") }
            step(6, "Per-operation") { Result(Verdict.SKIP, "no key") }
        } else {
            // 3. Where the key lives.
            step(3, "HMAC key: security level (KeyInfo)") { checkKeyInfo(key) }
            // 4. No prompt, no MAC.
            step(4, "HMAC without a prompt (PASS = it fails)") { macWithoutPrompt(key) }
            // 5. The check that matters: design section 7.4, check 4.
            step(5, "HMAC through the prompt, CryptoObject(Mac)") { macWithPrompt(key) }
            // 6. The authentication of step 5 does not carry over to a new operation.
            step(6, "Per-operation: new Mac, no new prompt (PASS = it fails)") {
                if (results[5]?.verdict != Verdict.PASS) {
                    Result(Verdict.SKIP, "step 5 did not pass, so there is no earlier authentication to reuse")
                } else {
                    macWithoutPrompt(key)
                }
            }
        }
        // 7. Variant W (design section 2.6), run every time so both answers come from one run.
        step(7, "Variant W: AES-256-GCM key, $placement, two prompts") { variantW() }
    }

    private fun generate(algorithm: String, spec: KeyGenParameterSpec): Pair<SecretKey?, Result> {
        val start = host.sinceTap()
        return try {
            val generator = KeyGenerator.getInstance(algorithm, KEYSTORE)
            generator.init(spec)
            val key = generator.generateKey()
            val ms = host.sinceTap() - start
            detail("generateKey: ${fmt(ms)} ms")
            key to Result(Verdict.PASS, "generated in ${fmt(ms)} ms")
        } catch (t: Throwable) {
            val ms = host.sinceTap() - start
            detail("failed after ${fmt(ms)} ms: ${describe(t)}")
            if (chain(t).any { it is StrongBoxUnavailableException }) {
                null to Result(Verdict.FAIL, "StrongBoxUnavailableException: StrongBox cannot hold this key")
            } else {
                null to Result(Verdict.FAIL, t.javaClass.name)
            }
        }
    }

    private fun checkKeyInfo(key: SecretKey): Result {
        val info = SecretKeyFactory.getInstance(key.algorithm, KEYSTORE).getKeySpec(key, KeyInfo::class.java) as KeyInfo
        val level = info.securityLevel
        detail("securityLevel: ${levelName(level)}")
        detail("isUserAuthenticationRequired: ${info.isUserAuthenticationRequired}")
        detail("userAuthenticationType: ${authTypeNames(info.userAuthenticationType)}")
        detail("userAuthenticationValidityDurationSeconds: ${info.userAuthenticationValidityDurationSeconds}")
        detail("isUserAuthenticationRequirementEnforcedBySecureHardware: " +
            "${info.isUserAuthenticationRequirementEnforcedBySecureHardware}")
        detail("keySize: ${info.keySize}, algorithm: ${key.algorithm}")
        val problems = buildList {
            // In StrongBox mode the placement is the point. TEE mode only exercises the prompt
            // flow (the emulator's keystore reports SOFTWARE), so there the level is shown, not judged.
            if (strongBox && level != KeyProperties.SECURITY_LEVEL_STRONGBOX) add("level is ${levelName(level)}, not STRONGBOX")
            if (strongBox && !info.isUserAuthenticationRequirementEnforcedBySecureHardware) add("auth not enforced by secure hardware")
            if (!info.isUserAuthenticationRequired) add("no user authentication")
            if (info.userAuthenticationType != KeyProperties.AUTH_DEVICE_CREDENTIAL) add("auth type is not credential only")
            if (info.userAuthenticationValidityDurationSeconds > 0) add("auth is time-bound, not per operation")
        }
        val shown = if (strongBox) levelName(level) else "${levelName(level)} (TEE mode: level shown, not checked)"
        return if (problems.isEmpty()) Result(Verdict.PASS, shown)
        else Result(Verdict.FAIL, problems.joinToString("; "))
    }

    private fun macWithoutPrompt(key: SecretKey): Result {
        val mac = Mac.getInstance("HmacSHA256")
        try {
            mac.init(key)
        } catch (t: Throwable) {
            detail("Mac.init failed: ${describe(t)}")
            return Result(Verdict.PASS, "refused at Mac.init (${reason(t)})")
        }
        detail("Mac.init succeeded (provider ${mac.provider.name}); doFinal next")
        return try {
            val out = mac.doFinal(TEST_INPUT)
            val n = out.size
            out.fill(0)
            Result(Verdict.FAIL, "doFinal returned $n bytes with no authentication")
        } catch (t: Throwable) {
            detail("doFinal failed: ${describe(t)}")
            Result(Verdict.PASS, "refused at doFinal (${reason(t)})")
        }
    }

    private fun macWithPrompt(key: SecretKey): Result {
        val mac = Mac.getInstance("HmacSHA256")
        val start = host.sinceTap()
        mac.init(key)
        detail("Mac.init: ${fmt(host.sinceTap() - start)} ms (provider ${mac.provider.name})")
        detail("prompt: enter the device PIN or password")
        val o = host.prompt("Probe step 5: HMAC key in $placement", BiometricPrompt.CryptoObject(mac))
        lifecycleLines(o)
        if (o.kind != PromptOutcome.Kind.SUCCEEDED) return promptFailed(o)
        detail("authenticationType: ${resultTypeName(o.authenticationType)}")
        return try {
            val out = mac.doFinal(TEST_INPUT)
            val done = host.sinceTap()
            val n = out.size
            out.fill(0)
            detail("doFinal output length: $n bytes")
            detail("success callback -> result: ${fmt(done - o.endedAt)} ms")
            detail("prompt shown -> result: ${fmt(done - o.shownAt)} ms")
            detail("tap on Run -> result: ${fmt(done)} ms")
            when {
                n != 32 -> Result(Verdict.FAIL, "output is $n bytes, expected 32")
                o.authenticationType != BiometricPrompt.AUTHENTICATION_RESULT_TYPE_DEVICE_CREDENTIAL ->
                    Result(Verdict.FAIL, "authenticated by ${resultTypeName(o.authenticationType)}, not the credential")
                else -> Result(Verdict.PASS, "32 bytes, ${fmt(done - o.endedAt)} ms after the prompt")
            }
        } catch (t: Throwable) {
            detail("doFinal after the prompt failed: ${describe(t)}")
            Result(Verdict.FAIL, "doFinal after a successful prompt failed (${t.javaClass.name})")
        }
    }

    private fun variantW(): Result {
        detail("PURPOSE_ENCRYPT or PURPOSE_DECRYPT, GCM, no padding, the same placement and auth as step 2")
        val spec = KeyGenParameterSpec.Builder(AES_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setKeySize(256)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setIsStrongBoxBacked(strongBox)
            .setUserAuthenticationRequired(true)
            .setUserAuthenticationParameters(0, KeyProperties.AUTH_DEVICE_CREDENTIAL)
            .setUnlockedDeviceRequired(true)
            .build()
        val (key, generated) = generate(KeyProperties.KEY_ALGORITHM_AES, spec)
        if (key == null) return generated
        val info = checkKeyInfo(key)
        detail("key check: ${info.verdict} ${info.note}")

        // Encrypt: Keystore chooses the IV.
        val enc = Cipher.getInstance("AES/GCM/NoPadding")
        enc.init(Cipher.ENCRYPT_MODE, key)
        detail("prompt 1 of 2 (encrypt): enter the device PIN or password")
        val o1 = host.prompt("Probe step 7: AES key, encrypt", BiometricPrompt.CryptoObject(enc))
        lifecycleLines(o1)
        if (o1.kind != PromptOutcome.Kind.SUCCEEDED) return promptFailed(o1, "encrypt prompt")
        val sealed: ByteArray
        val iv: ByteArray
        try {
            sealed = enc.doFinal(AES_INPUT)
            iv = enc.iv
            detail("encrypt: ${AES_INPUT.size} bytes in, ${sealed.size} bytes out (with tag), IV ${iv.size} bytes, " +
                "${fmt(host.sinceTap() - o1.endedAt)} ms after the prompt; auth ${resultTypeName(o1.authenticationType)}")
        } catch (t: Throwable) {
            detail("encrypt doFinal failed: ${describe(t)}")
            return Result(Verdict.FAIL, "encrypt failed after a successful prompt")
        }

        // Decrypt through a second prompt.
        val dec = Cipher.getInstance("AES/GCM/NoPadding")
        dec.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
        detail("prompt 2 of 2 (decrypt): enter the device PIN or password")
        val o2 = host.prompt("Probe step 7: AES key, decrypt", BiometricPrompt.CryptoObject(dec))
        lifecycleLines(o2)
        if (o2.kind != PromptOutcome.Kind.SUCCEEDED) return promptFailed(o2, "decrypt prompt")
        return try {
            val plain = dec.doFinal(sealed)
            val same = plain.contentEquals(AES_INPUT)
            detail("decrypt: ${plain.size} bytes, equal to the input: $same, " +
                "${fmt(host.sinceTap() - o2.endedAt)} ms after the prompt; auth ${resultTypeName(o2.authenticationType)}")
            when {
                !same -> Result(Verdict.FAIL, "decrypted bytes differ from the input")
                info.verdict != Verdict.PASS -> Result(Verdict.FAIL, "round trip works, but the key check failed: ${info.note}")
                else -> Result(Verdict.PASS, "round trip through two prompts, ${info.note}")
            }
        } catch (t: Throwable) {
            detail("decrypt doFinal failed: ${describe(t)}")
            Result(Verdict.FAIL, "decrypt failed after a successful prompt")
        }
    }

    private fun cleanup(): Result {
        val ks = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        val deleted = deleteProbeKeys()
        detail("deleteEntry: ${if (deleted.isEmpty()) "nothing to delete" else deleted.joinToString()}")
        detail("containsAlias afterwards: " + ALIASES.joinToString { "$it=${ks.containsAlias(it)}" })
        val left = ks.aliases().toList()
        detail("keys left in this app's keystore: ${left.size}")
        detail("files in the app's data directory: ${filesUnder(context.dataDir)}")
        return if (ALIASES.none { ks.containsAlias(it) } && left.isEmpty()) Result(Verdict.PASS, "no keys left")
        else Result(Verdict.FAIL, "keys left: ${left.joinToString()}")
    }

    // ---- report -------------------------------------------------------------------------

    private fun header() {
        host.log("Permafrost StrongBox probe 0.0.1")
        if (strongBox) host.log("Mode: StrongBox") else host.log("TEE mode, not StrongBox")
        host.log("Times: milliseconds since the tap on the Run button.")
        host.log("No key material, MAC or ciphertext bytes are shown.")
    }

    private fun summary() {
        host.log("")
        host.log("== Summary: ${if (strongBox) "StrongBox mode" else "TEE mode, not StrongBox"} ==")
        for ((n, r) in results) {
            host.log("$n ${r.verdict} ${titles[n]}${if (r.note.isNotEmpty()) ": ${r.note}" else ""}")
        }
        val check4 = listOf(2, 3, 4, 5, 6).all { results[it]?.verdict == Verdict.PASS }
        if (strongBox) {
            host.log("Design check 4 (HMAC key, per-operation credential, StrongBox, CryptoObject(Mac)): " +
                if (check4) "PASS" else "FAIL")
            host.log("Variant W (AES-256-GCM, StrongBox): ${results[7]?.verdict ?: "not run"}")
        } else {
            host.log("Prompt flow, steps 2 to 6, TEE-mode key (does not answer check 4): ${if (check4) "PASS" else "FAIL"}")
        }
        host.log("== end of report ==")
    }

    private fun step(n: Int, title: String, block: () -> Result): Result {
        titles[n] = title
        host.log("")
        host.log("[$n] $title")
        val r = try {
            block()
        } catch (t: Throwable) {
            detail("unexpected: ${describe(t)}")
            Result(Verdict.FAIL, "unexpected ${t.javaClass.name}")
        }
        host.log("    ${r.verdict}${if (r.note.isNotEmpty()) " ${r.note}" else ""}")
        results[n] = r
        return r
    }

    private fun detail(line: String) = host.log("    $line")

    private fun lifecycleLines(o: PromptOutcome) {
        detail("prompt ended: ${o.kind} at t+${fmt(o.endedAt)} ms, shown ${fmt(o.endedAt - o.shownAt)} ms")
        detail("activity paused while the prompt showed: ${if (o.pausesWhileShowing > 0) "yes, ${o.pausesWhileShowing}x" else "no"}; " +
            "stopped: ${if (o.stopsWhileShowing > 0) "yes, ${o.stopsWhileShowing}x" else "no"}")
        if (o.cancelledInOnStop) detail("the prompt was cancelled in onStop (the app left the foreground)")
    }

    private fun promptFailed(o: PromptOutcome, what: String = "prompt"): Result = when (o.kind) {
        PromptOutcome.Kind.ERROR -> {
            detail("$what error ${o.errorCode} ${promptErrorName(o.errorCode)}: ${o.message}")
            Result(Verdict.FAIL, "$what error ${o.errorCode} ${promptErrorName(o.errorCode)}" +
                if (o.cancelledInOnStop) " (cancelled in onStop)" else "")
        }
        PromptOutcome.Kind.THREW -> {
            detail("$what: authenticate threw ${o.error?.let { describe(it) }}")
            Result(Verdict.FAIL, "$what: authenticate threw ${o.error?.javaClass?.name}")
        }
        PromptOutcome.Kind.SKIPPED -> Result(Verdict.SKIP, "$what not shown: ${o.message}")
        PromptOutcome.Kind.TIMED_OUT -> Result(Verdict.FAIL, "$what: ${o.message}")
        PromptOutcome.Kind.SUCCEEDED -> Result(Verdict.PASS, "")
    }

    // ---- helpers ------------------------------------------------------------------------

    private fun deleteProbeKeys(): List<String> {
        val ks = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        return ALIASES.filter { ks.containsAlias(it) }.onEach { ks.deleteEntry(it) }
    }

    private fun filesUnder(dir: File): String {
        val files = dir.walkTopDown().maxDepth(6).filter { it.isFile }.toList()
        return if (files.isEmpty()) "none" else files.joinToString { "${it.relativeTo(dir)} (${it.length()} B)" }
    }

    companion object {
        private const val KEYSTORE = "AndroidKeyStore"
        private const val HMAC_ALIAS = "permafrost.probe.hmac"
        private const val AES_ALIAS = "permafrost.probe.aes"
        private val ALIASES = listOf(HMAC_ALIAS, AES_ALIAS)

        /** Fixed public test input; not a secret. */
        private val TEST_INPUT = "Permafrost StrongBox probe, public test input v1".toByteArray(Charsets.US_ASCII)
        private val AES_INPUT = ByteArray(64) { it.toByte() }

        fun fmt(ms: Double): String = String.format(Locale.ROOT, "%.1f", ms)

        private fun chain(t: Throwable): List<Throwable> = generateSequence(t) { c -> c.cause?.takeIf { it !== c } }.take(8).toList()

        /** The exception chain on one line: class names, messages (whitespace collapsed, remote stack traces cut). */
        fun describe(t: Throwable): String = chain(t).joinToString(" <- caused by ") { c ->
            val extra = if (c is android.security.KeyStoreException)
                " [numericErrorCode=${c.numericErrorCode}, requiresUserAuthentication=${c.requiresUserAuthentication()}]"
            else ""
            "${c.javaClass.name}: ${compact(c.message)}$extra"
        }

        private fun compact(message: String?): String {
            if (message == null) return "null"
            val m = message.substringBefore("Remote stack trace:").replace(Regex("\\s+"), " ").trim()
            return if (m.length <= 400) m else m.take(400) + "..."
        }

        private fun reason(t: Throwable): String =
            if (chain(t).any { it is UserNotAuthenticatedException ||
                    (it is android.security.KeyStoreException && it.requiresUserAuthentication()) })
                "user not authenticated"
            else "other reason: ${t.javaClass.name}"

        private fun levelName(level: Int) = when (level) {
            KeyProperties.SECURITY_LEVEL_STRONGBOX -> "STRONGBOX"
            KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT -> "TRUSTED_ENVIRONMENT"
            KeyProperties.SECURITY_LEVEL_SOFTWARE -> "SOFTWARE"
            KeyProperties.SECURITY_LEVEL_UNKNOWN_SECURE -> "UNKNOWN_SECURE"
            KeyProperties.SECURITY_LEVEL_UNKNOWN -> "UNKNOWN"
            else -> "other ($level)"
        }

        private fun authTypeNames(type: Int): String {
            val names = buildList {
                if (type and KeyProperties.AUTH_DEVICE_CREDENTIAL != 0) add("DEVICE_CREDENTIAL")
                if (type and KeyProperties.AUTH_BIOMETRIC_STRONG != 0) add("BIOMETRIC_STRONG")
            }
            return "${if (names.isEmpty()) "none" else names.joinToString("|")} ($type)"
        }

        private fun resultTypeName(type: Int) = when (type) {
            BiometricPrompt.AUTHENTICATION_RESULT_TYPE_DEVICE_CREDENTIAL -> "DEVICE_CREDENTIAL"
            BiometricPrompt.AUTHENTICATION_RESULT_TYPE_BIOMETRIC -> "BIOMETRIC"
            else -> "other ($type)"
        }

        private fun canAuthenticateName(r: Int) = when (r) {
            BiometricManager.BIOMETRIC_SUCCESS -> "BIOMETRIC_SUCCESS"
            BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE -> "BIOMETRIC_ERROR_HW_UNAVAILABLE"
            BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> "BIOMETRIC_ERROR_NONE_ENROLLED"
            BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE -> "BIOMETRIC_ERROR_NO_HARDWARE"
            BiometricManager.BIOMETRIC_ERROR_SECURITY_UPDATE_REQUIRED -> "BIOMETRIC_ERROR_SECURITY_UPDATE_REQUIRED"
            else -> "other"
        }

        private fun promptErrorName(code: Int) = when (code) {
            BiometricPrompt.BIOMETRIC_ERROR_HW_UNAVAILABLE -> "HW_UNAVAILABLE"
            BiometricPrompt.BIOMETRIC_ERROR_UNABLE_TO_PROCESS -> "UNABLE_TO_PROCESS"
            BiometricPrompt.BIOMETRIC_ERROR_TIMEOUT -> "TIMEOUT"
            BiometricPrompt.BIOMETRIC_ERROR_NO_SPACE -> "NO_SPACE"
            BiometricPrompt.BIOMETRIC_ERROR_CANCELED -> "CANCELED"
            BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT -> "LOCKOUT"
            BiometricPrompt.BIOMETRIC_ERROR_VENDOR -> "VENDOR"
            BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT_PERMANENT -> "LOCKOUT_PERMANENT"
            BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED -> "USER_CANCELED"
            BiometricPrompt.BIOMETRIC_ERROR_NO_BIOMETRICS -> "NO_BIOMETRICS"
            BiometricPrompt.BIOMETRIC_ERROR_HW_NOT_PRESENT -> "HW_NOT_PRESENT"
            BiometricPrompt.BIOMETRIC_ERROR_NO_DEVICE_CREDENTIAL -> "NO_DEVICE_CREDENTIAL"
            BiometricPrompt.BIOMETRIC_ERROR_SECURITY_UPDATE_REQUIRED -> "SECURITY_UPDATE_REQUIRED"
            else -> "other"
        }
    }
}

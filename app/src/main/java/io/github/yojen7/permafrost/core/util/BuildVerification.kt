package io.github.yojen7.permafrost.core.util

import android.content.Context
import android.content.pm.PackageManager
import io.github.yojen7.permafrost.BuildConfig
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.Locale

/**
 * What the About screen shows to verify the installed build: what it was built from, and what is
 * installed. No UI here, so any screen can show it.
 *
 * The source commit, its date and the state of the source tree are passed in by the build script
 * as Gradle properties (`app/build.gradle.kts`), "unknown" when it passes none; the commit date,
 * not the clock, so that two builds of one commit stay the same. The signing certificate and the
 * APK are read at run time, from the package manager and from the installed file.
 */
class BuildVerification(private val context: Context) {

    /** One line of the About screen: what it is, and its value. */
    data class Fact(val label: String, val value: String)

    /** What the build was made from and with, fixed when it was built. */
    fun buildFacts(): List<Fact> = listOf(
        Fact("Version", "${BuildConfig.VERSION_NAME} (version code ${BuildConfig.VERSION_CODE})"),
        Fact("Build type", BuildConfig.BUILD_TYPE),
        Fact("Source commit", BuildConfig.SOURCE_COMMIT),
        Fact("Commit date", BuildConfig.SOURCE_COMMIT_DATE),
        Fact("Source tree", BuildConfig.SOURCE_TREE),
        // Absorbed, renamed and pruned copies, so named by where they came from, not as dependencies;
        // libsecp256k1, which signs, by its own commit
        Fact("Bitcoin code", "from bitcoin-kmp ${BuildConfig.BITCOIN_KMP_VERSION}"),
        Fact("secp256k1 wrapper", "from secp256k1-kmp ${BuildConfig.SECP256K1_KMP_VERSION}"),
        Fact("libsecp256k1", LIBSECP256K1_COMMIT),
    )

    /**
     * The SHA-256 of each certificate the installed APK is signed with, as `apksigner verify
     * --print-certs` prints it: the current signers, not the past ones of a rotated key.
     */
    fun signingCertificateSha256(): List<String> {
        val info = context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
        )
        val signers = info.signingInfo?.apkContentsSigners ?: return emptyList()
        return signers.map { sha256Hex(it.toByteArray().inputStream()) }
    }

    /**
     * The SHA-256 of the installed APK file, as `sha256sum` prints it. Reads the whole file: call
     * it off the main thread.
     */
    fun apkSha256(): String = File(context.applicationInfo.sourceDir).inputStream().use { sha256Hex(it) }

    companion object {
        /** The libsecp256k1 commit signer/src/secp256k1 builds, unmodified (its CMakeLists.txt). */
        const val LIBSECP256K1_COMMIT = "a0e2e23a71bf2aaae910f81cb2bd8aa0ae49d544"

        /** The SHA-256 of what [input] holds, in lowercase hex. */
        fun sha256Hex(input: InputStream): String {
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
            return digest.digest().joinToString("") { String.format(Locale.US, "%02x", it) }
        }
    }
}

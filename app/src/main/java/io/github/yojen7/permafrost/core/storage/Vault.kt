package io.github.yojen7.permafrost.core.storage

import io.github.yojen7.permafrost.core.crypto.KeyDerivation
import io.github.yojen7.permafrost.core.run.Dispatch
import io.github.yojen7.permafrost.core.run.VaultGate
import io.github.yojen7.permafrost.core.run.withContext
import io.github.yojen7.permafrost.data.model.WalletMetadata
import java.security.MessageDigest
import java.security.SecureRandom
import kotlin.coroutines.cancellation.CancellationException

/** What a wipe destroys besides the key and the vault file: every other file of the app. */
fun interface AppData {
    fun wipe()

    /** Records the current public input settings after a replacement vault is written. */
    fun recordInputEnvironment() {}
}

/** Why the vault is unavailable on this device. */
enum class UnsupportedReason { NO_STRONGBOX, NO_SCREEN_LOCK, KEY_REFUSED, DAMAGED_VAULT, CLEANUP_FAILED }

/**
 * The app's one vault file and the one device key behind it, process-wide (it owns the file lock).
 *
 * A password opens a slot like this, the same work whichever slot opens, or none:
 * ```
 * pre       = PBKDF2-HMAC-SHA256(password, salt, iterations)        the file's one salt
 * stretched = device key operation on pre                           one credential prompt
 * slot key  = HKDF(stretched)                                       tried on all three slots
 * ```
 * The file contains no password verifier. Each unlock guess requires a device-credential prompt
 * and a credential-bound key operation. Once open, [VaultSession.checkPassword] compares a tag
 * in memory. These session checks neither use the device key nor spend unlock attempts.
 *
 * Up to three vaults, set only at first setup: the main one, a decoy and a duress password. When one
 * password opens several slots, the duress slot wins, then the decoy, then the main one. One counter
 * in the file counts wrong passwords since the last main unlock; the [MAX_FAILURES]th wipes.
 *
 * Passwords come as `CharArray`s, never as `String`s. Every function here that is given one zeroes it
 * before it returns, whatever the outcome, and as soon as its PBKDF2 has read it: the caller hands
 * over a copy and doesn't use it again.
 *
 * A wipe deletes the device key first: from then on no slot can be opened by anyone, from this file
 * or any copy of it.
 *
 * @param standInWallet the wallet a duress unlock writes into its replacement vault
 */
class Vault(
    private val store: VaultStore,
    private val deviceKey: DeviceKey,
    prompt: CredentialPrompt,
    private val appData: AppData,
    private val standInWallet: () -> StoredWallet?,
    private val iterations: Int = PBKDF2_ITERATIONS,
    private val pbkdf2: (CharArray, ByteArray, Int) -> ByteArray = KeyDerivation::pbkdf2,
    private val openSlot: (ByteArray, ByteArray, ByteArray) -> ByteArray? = VaultCrypto::open,
    private val random: SecureRandom = SecureRandom(),
    deriveSlotKey: (ByteArray) -> ByteArray = VaultCrypto::slotKey,
    deriveCheckTag: (ByteArray) -> ByteArray = VaultCrypto::checkTag,
) {
    companion object {
        /** PBKDF2-HMAC-SHA256 iterations for a new vault (OWASP's figure). */
        const val PBKDF2_ITERATIONS = 600_000

        /** Wrong app passwords since the last main unlock at which everything is wiped. */
        const val MAX_FAILURES = 10

        /** What a refused new password says, in every session alike. */
        const val PASSWORD_UNAVAILABLE = "This password is unavailable — choose a different one"

        /** Shown for an unpaired surrogate or NUL before touching the vault. */
        const val PASSWORD_UNENCODABLE = "The password contains a character the app can't use"
    }

    sealed interface Status {
        data class Unsupported(val reason: UnsupportedReason) : Status
        /** No vault: first-time setup. */
        data object Fresh : Status
        /** A vault and its key: unlock. */
        data object Ready : Status
        /** A vault whose key is gone: it can never be opened again. */
        data object KeyLost : Status
    }

    sealed interface SetupResult {
        data class Done(val session: VaultSession) : SetupResult
        /** The vault was written, but the app was locked meanwhile: no session; unlock next. */
        data object Interrupted : SetupResult
        /** A vault is there already: nothing changed. Where the app goes next is the [status]'s. */
        data object Exists : SetupResult
        data object Cancelled : SetupResult
        data object LockedOut : SetupResult
        data class Unsupported(val reason: UnsupportedReason) : SetupResult
        data object Failed : SetupResult
    }

    sealed interface UnlockResult {
        /** A session opened. It has no role: which vault it is can't be asked. */
        data class Opened(val session: VaultSession) : UnlockResult
        data object Wrong : UnlockResult
        /** The last allowed wrong password: everything was wiped. */
        data object Wiped : UnlockResult
        /** The prompt was cancelled, by the user or by the app leaving the foreground: nothing tried. */
        data object Cancelled : UnlockResult
        /**
         * The prompt could not be shown, or the system reported an error (FAILED): nothing counted,
         * nothing opened, as for a cancel, but the user is told.
         */
        data object PromptFailed : UnlockResult
        /** The system refuses device credentials for now: nothing counted. */
        data object LockedOut : UnlockResult
        /** The app was locked meanwhile: nothing opened. */
        data object Interrupted : UnlockResult
        /**
         * There is no vault any more (a duress unlock wiped it, and the app was locked meanwhile, say):
         * nothing tried. Where the app goes next is the [status]'s.
         */
        data object NoVault : UnlockResult
        /** The device key is gone or was invalidated for good: no vault on this device opens again. */
        data object KeyLost : UnlockResult
        /** The device key or the file could not be used, for now: nothing counted; try again. */
        data object Failed : UnlockResult
    }

    /** The open session and the lock generation. */
    val sessions = Sessions()

    // Every read and write of the file, and every session's close
    private val commits = VaultCommits(store, deviceKey)
    private val fileLock = commits.lock
    internal var observeSecret: ((String, ByteArray) -> Unit)? = null
    private fun secret(kind: String, bytes: ByteArray) = bytes.also { observeSecret?.invoke(kind, it) }
    private val auth = VaultAuthentication(deviceKey, prompt, pbkdf2, deriveSlotKey, deriveCheckTag) { kind, bytes ->
        observeSecret?.invoke(kind, bytes)
    }

    // Setup, unlock and password changes, one at a time
    private val gate = VaultGate()

    // ============================================================================================
    // Status
    // ============================================================================================

    /** Where the app stands, at launch and after every session. */
    @Volatile private var previousStatus: Status = Status.Fresh

    fun status(): Status = computeStatus().also { previousStatus = it }

    private fun computeStatus(): Status {
        if (store.wipePending()) {
            if (!gate.tryLock()) return previousStatus
            try {
                if (store.wipePending() && !wipe()) return Status.Unsupported(UnsupportedReason.CLEANUP_FAILED)
            } finally {
                gate.unlock()
            }
        }
        if (synchronized(fileLock) { store.exists() }) return existingStatus()
        // No vault. A key, or any other file, is left over from a setup or wipe cut short, or was
        // written by a session that had no file (a duress session kept in memory, for a vault set up
        // before F-139 or a replacement that could not be written): it goes before setup.
        // Holding the gate meanwhile, so no setup can start and make its key in between; while a
        // setup, an unlock or a change holds it, nothing goes
        if (gate.tryLock()) {
            try {
                // A setup could have completed and locked since the first file check.
                if (synchronized(fileLock) { store.exists() }) return existingStatus()
                if (sessions.current() == null) {
                    if (!clearKey() || storageAttempt { appData.wipe() }.isFailure)
                        return Status.Unsupported(UnsupportedReason.CLEANUP_FAILED)
                }
            } finally {
                gate.unlock()
            }
        }
        return deviceKey.unavailable()?.let { Status.Unsupported(it.reason()) } ?: Status.Fresh
    }

    private fun existingStatus(): Status {
        // Only a successful read with a bad format or tag permits destructive recovery.
        return storageAttempt {
            commits.selectKey()
            if (deviceKey.state() != DeviceKey.State.PRESENT)
                return if (editedAlias()) Status.Unsupported(UnsupportedReason.DAMAGED_VAULT) else Status.KeyLost
            if (commits.read() == VaultCommits.Read.Damaged) Status.Unsupported(UnsupportedReason.DAMAGED_VAULT)
            else Status.Ready
        }.getOrDefault(Status.Ready)
    }

    /**
     * L-6: the key is chosen from a header byte read before the header's tag is checked. With no key
     * under the alias it names while another credential key is there, the tag decides: a header that
     * doesn't authenticate was edited (the alias bit flipped, the version set back to 1), and the
     * vault is damaged, not its key lost. A header that does is a key that is gone.
     */
    private fun editedAlias(): Boolean =
        deviceKey.otherKeyPresent() && commits.read() == VaultCommits.Read.Damaged

    /** Called only after the damaged-file confirmation. A recovered or newly opened vault stays. */
    internal suspend fun startOverDamaged(): Boolean = gate.withLock {
        sessions.current() == null && existingStatus() == Status.Unsupported(UnsupportedReason.DAMAGED_VAULT) && wipe()
    }

    // ============================================================================================
    // Setup
    // ============================================================================================

    /**
     * First setup: two new device keys, one credential prompt per password and one extra for the
     * prepared replacement when duress is set, then the file written
     * once, with each password's slot in a random position and the unused slots random. A failure or
     * a cancel at any step leaves no key and no file. On success the main vault's session opens,
     * unless the app was locked since [generation].
     *
     * The passwords must differ; [decoy] and [duress] are optional. Setup never replaces a vault: with
     * a vault file present it changes nothing and answers [SetupResult.Exists]. All three arrays are
     * zeroed, whatever the outcome.
     */
    suspend fun setUp(main: CharArray, decoy: CharArray?, duress: CharArray?, generation: Long): SetupResult = try {
        setUpLocked(main, decoy, duress, generation)
    } finally {
        main.fill('\u0000')
        decoy?.fill('\u0000')
        duress?.fill('\u0000')
    }

    private suspend fun setUpLocked(main: CharArray, decoy: CharArray?, duress: CharArray?, generation: Long): SetupResult = gate.withLock {
        val passwords = listOfNotNull(
            Role.MAIN to main,
            decoy?.let { Role.DECOY to it },
            duress?.let { Role.DURESS to it }
        )
        if (passwords.any { !KeyDerivation.isEncodable(it.second) }) return SetupResult.Failed
        for (i in passwords.indices) for (j in i + 1 until passwords.size) {
            if (passwords[i].second.contentEquals(passwords[j].second)) return SetupResult.Failed
        }
        // The setup screen with a vault behind it (a lost SetupInterrupted, a restored back stack)
        if (store.wipePending()) return SetupResult.Failed
        if (synchronized(fileLock) { store.exists() }) return SetupResult.Exists
        deviceKey.unavailable()?.let { return SetupResult.Unsupported(it.reason()) }

        if (storageAttempt { synchronized(fileLock) { store.delete() } }.isFailure) return SetupResult.Failed
        val keyAlias = deviceKey.aliases?.let { random.nextInt(2) }
        try {
            if (keyAlias == null) deviceKey.create() else deviceKey.aliases!!.createPair(keyAlias)
        } catch (e: KeyRefusedException) {
            storageAttempt { deviceKey.delete() }
            return SetupResult.Unsupported(UnsupportedReason.KEY_REFUSED)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            storageAttempt { deviceKey.delete() }
            return SetupResult.Failed
        }

        val salt = ByteArray(VaultFile.SALT_SIZE).also(random::nextBytes)
        val slotKeys = ArrayList<ByteArray>()
        var mainTag: ByteArray? = null
        var written = false
        var handedOver = false
        val replacementPassword = if (keyAlias != null) duress?.copyOf() else null
        var replacement: DuressMaterial? = null
        try {
            for ((i, entry) in passwords.withIndex()) {
                val total = passwords.size + if (replacementPassword == null) 0 else 1
                val subtitle = if (total > 1) "${i + 1} of $total" else null
                val derived = when (val c = auth.confirm(entry.second, salt, iterations, subtitle, includeTag = i == 0)) {
                    is Confirmation.Ok -> c
                    is Confirmation.No -> return when (c.answer) {
                        CredentialPrompt.Result.LOCKED_OUT -> SetupResult.LockedOut
                        CredentialPrompt.Result.FAILED -> SetupResult.Failed
                        else -> SetupResult.Cancelled
                    }
                    Confirmation.Lost, Confirmation.Broken -> return SetupResult.Failed
                }
                slotKeys += derived.key
                if (i == 0) mainTag = derived.tag
            }

            if (replacementPassword != null) {
                val secondSalt = randomBytes(VaultFile.SALT_SIZE)
                deviceKey.aliases!!.select(1 - keyAlias!!)
                val derived = try {
                    auth.confirm(replacementPassword, secondSalt, iterations, "${passwords.size + 1} of ${passwords.size + 1}")
                } finally {
                    deviceKey.aliases!!.select(keyAlias)
                }
                when (derived) {
                    is Confirmation.Ok -> replacement = DuressMaterial(secondSalt, derived.key, checkNotNull(derived.tag))
                    is Confirmation.No -> return when (derived.answer) {
                        CredentialPrompt.Result.LOCKED_OUT -> SetupResult.LockedOut
                        CredentialPrompt.Result.FAILED -> SetupResult.Failed
                        else -> SetupResult.Cancelled
                    }
                    else -> return SetupResult.Failed
                }
            }

            // Roles in random positions; every slot starts as random bytes
            val positions = (0 until VaultFile.SLOTS).shuffled(random)
            var file = VaultFile(iterations, salt, 0, List(VaultFile.SLOTS) { randomBytes(VaultFile.SLOT_SIZE) }, keyAlias)
            passwords.forEachIndexed { k, (role, _) ->
                val material = if (role == Role.DURESS) replacement?.encode()?.let { secret("replacement material", it) } else null
                val payload = try {
                    secret("setup payload", VaultCrypto.payload(role, material ?: ByteArray(0))!!)
                } finally {
                    material?.fill(0)
                }
                try {
                    file = file.withSlot(positions[k], VaultCrypto.seal(slotKeys[k], file.aad(positions[k]), payload))
                } finally {
                    payload.fill(0)
                }
            }
            if (commits.replace(file) == VaultStore.Commit.UNCHANGED) return SetupResult.Failed
            written = true

            val session = Open(positions[0], slotKeys[0], mainTag!!, Role.MAIN, ByteArray(0), salt, iterations)
            handedOver = true
            return if (sessions.open(session, generation)) SetupResult.Done(session) else SetupResult.Interrupted
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return SetupResult.Failed
        } finally {
            replacementPassword?.fill('\u0000')
            replacement?.close()
            slotKeys.forEachIndexed { k, key -> if (!(handedOver && k == 0)) key.fill(0) }
            if (!handedOver) mainTag?.fill(0)
            if (!written) {
                storageAttempt { synchronized(fileLock) { store.delete() } }
                storageAttempt { deviceKey.delete() }
            }
        }
    }

    // ============================================================================================
    // Unlock
    // ============================================================================================

    /**
     * Unlock with [password]: the credential prompt, then one device key operation and a trial of all
     * three slots. [generation] is [Sessions.generation] read when the user acted: if the app is locked
     * after that, no session opens (a duress match still wipes).
     *
     * The wrong-password counter goes up before the operation's result is used, and is put back for a
     * decoy unlock and zeroed for a main one. A cancelled prompt counts nothing. [password] is zeroed,
     * whatever the outcome.
     */
    suspend fun unlock(password: CharArray, generation: Long): UnlockResult = try {
        unlockLocked(password, generation)
    } finally {
        password.fill('\u0000')
    }

    private suspend fun unlockLocked(password: CharArray, generation: Long): UnlockResult = gate.withLock {
        if (!KeyDerivation.isEncodable(password)) return UnlockResult.Failed
        if (store.wipePending()) return wipeResult()
        if (!synchronized(fileLock) { store.exists() }) return UnlockResult.NoVault
        // A file that can't be read or parsed, or a key whose state can't be read, may pass: nothing
        // counted, and the user can try again. KeyLost is for a key that is gone
        val state = storageAttempt { commits.selectKey(); deviceKey.state() }.getOrElse { return UnlockResult.Failed }
        // An edited alias byte reads as a damaged vault, which the status then shows (L-6)
        if (state != DeviceKey.State.PRESENT)
            return if (storageAttempt { editedAlias() }.getOrDefault(true)) UnlockResult.Failed else UnlockResult.KeyLost
        val header = commits.current() ?: return UnlockResult.Failed
        // A crash after reserving the last guess must never buy another one.
        if (header.failures >= MAX_FAILURES) return wipeResult()

        val before = header.failures
        var reserved: VaultFile? = null
        val confirmation = try {
            auth.confirm(password, header.salt, header.iterations) {
                reserved = updateFailures(header, before + 1)
                reserved != null
            }
        } catch (e: CancellationException) {
            reserved?.let { updateFailures(it, before) }
            throw e
        }
        val derived = when (val c = confirmation) {
            is Confirmation.Ok -> c
            is Confirmation.No -> return when (c.answer) {
                CredentialPrompt.Result.LOCKED_OUT -> UnlockResult.LockedOut
                CredentialPrompt.Result.FAILED -> UnlockResult.PromptFailed
                else -> UnlockResult.Cancelled
            }
            Confirmation.Lost -> return UnlockResult.KeyLost
            Confirmation.Broken -> {
                reserved?.let { updateFailures(it, before) }
                return UnlockResult.Failed
            }
        }
        val file = checkNotNull(reserved)
        val slotKey = derived.key
        val checkTag = checkNotNull(derived.tag)
        val bodies = arrayOfNulls<ByteArray>(VaultFile.SLOTS)
        var slotHandedOver = false
        var tagHandedOver = false
        try {
            val roles = arrayOfNulls<Role>(VaultFile.SLOTS)
            try {
                for (i in 0 until VaultFile.SLOTS) {
                    val payload = openSlot(slotKey, file.aad(i), file.slot(i))?.let { secret("opened payload", it) } ?: continue
                    try {
                        VaultCrypto.parsePayload(payload)?.let { (role, body) ->
                            roles[i] = role
                            bodies[i] = secret("opened body", body)
                        }
                    } finally {
                        payload.fill(0)
                    }
                }
            } catch (e: Exception) {
                // Only a bad tag is a miss. Undo the reservation on provider failure.
                updateFailures(file, before)
                if (e is CancellationException) throw e
                return UnlockResult.Failed
            }
            fun slotOf(role: Role) = roles.indexOf(role).takeIf { it >= 0 }
            val duress = slotOf(Role.DURESS)
            val decoy = slotOf(Role.DECOY)
            val main = slotOf(Role.MAIN)

            return when {
                duress != null -> {
                    val material = DuressMaterial.parse(bodies[duress]!!)?.also {
                        secret("prepared slot key", it.key)
                        secret("prepared check tag", it.tag)
                    }
                    try {
                        val keep = file.keyAlias?.takeIf { material != null && deviceKey.aliases != null }?.let { 1 - it }
                        if (!wipe(keep)) return UnlockResult.Failed
                        val afterWipe = sessions.generation()
                        // Legacy vaults have no prepared replacement. Keep their original fallback.
                        if (keep == null && afterWipe != generation + 1) return UnlockResult.Interrupted
                        val stored = storageAttempt { standInWallet() }.getOrNull()
                        val body = try {
                            secret("stand-in body", VaultCrypto.body(stored))
                        } finally {
                            stored?.entropy?.fill(0)
                        }
                        var bodyHandedOver = false
                        try {
                            val session = if (keep != null) replacement(body, material!!, file.iterations, keep) else null
                            val opened = session ?: Open(-1, ByteArray(0), checkTag, Role.DURESS, body, file.salt, file.iterations)
                                .also { tagHandedOver = true }
                            bodyHandedOver = true
                            if (afterWipe == generation + 1 && sessions.open(opened, afterWipe))
                                UnlockResult.Opened(opened)
                            else {
                                opened.close()
                                UnlockResult.Interrupted
                            }
                        } finally {
                            if (!bodyHandedOver) body.fill(0)
                        }
                    } finally {
                        material?.close()
                    }
                }
                // A decoy unlock puts the count back, a main one clears it, and the session opens only
                // once that is durable. A failed reset opens nothing.
                decoy != null -> if (updateFailures(file, before) == null) UnlockResult.Failed else {
                    openSession(decoy, Role.DECOY, slotKey, checkTag, bodies[decoy]!!, file, generation).also {
                        slotHandedOver = true
                        tagHandedOver = true
                    }
                }
                main != null -> if (updateFailures(file, 0) == null) UnlockResult.Failed else {
                    openSession(main, Role.MAIN, slotKey, checkTag, bodies[main]!!, file, generation).also {
                        slotHandedOver = true
                        tagHandedOver = true
                    }
                }
                file.failures >= MAX_FAILURES -> wipeResult()
                else -> UnlockResult.Wrong
            }
        } finally {
            bodies.forEach { it?.fill(0) }
            if (!slotHandedOver) slotKey.fill(0)
            if (!tagHandedOver) checkTag.fill(0)
        }
    }

    /** No credential operation occurs here. Its key and check tag were prepared at setup. */
    private fun replacement(body: ByteArray, material: DuressMaterial, iterations: Int, alias: Int): Open? {
        // Every vault holds both credential aliases. The wipe kept this one and deleted the other: a
        // fresh key goes under that one, so the keystore lists what it lists after any setup. Making a
        // key needs no prompt. Should the secure element refuse, the replacement still opens: falling
        // back to the session in memory would show more
        storageAttempt { deviceKey.aliases!!.replaceSpare(1 - alias) }
        val position = random.nextInt(VaultFile.SLOTS)
        val file = VaultFile(iterations, material.salt, 0,
            List(VaultFile.SLOTS) { randomBytes(VaultFile.SLOT_SIZE) }, alias)
        val payload = secret("replacement payload", VaultCrypto.payload(Role.MAIN, body)!!)
        val result = try {
            commits.seal(file, position, material.key, payload)
        } finally {
            payload.fill(0)
        }
        if (result == VaultStore.Commit.DURABLE) {
            storageAttempt { appData.recordInputEnvironment() }
            return Open(position, secret("replacement slot key", material.key.copyOf()),
                secret("replacement check tag", material.tag.copyOf()), Role.MAIN, body, material.salt, iterations)
        }

        // A renamed but unsynced file must not survive alongside an in-memory fallback. Each step
        // is tried even when one before it failed (L-2): a marker that can't be made or synced
        // still lets the keys and the file go. The marker stays unless every step worked, so a
        // restart finishes the cleanup before using any file.
        val marked = storageAttempt { store.beginWipe() }.isSuccess
        val keysGone = storageAttempt { deviceKey.delete() }.isSuccess
        val deleted = storageAttempt { synchronized(fileLock) { store.delete() } }.isSuccess
        if (marked && keysGone && deleted) storageAttempt { store.finishWipe() }
        return null
    }

    private fun openSession(
        index: Int, role: Role, slotKey: ByteArray, checkTag: ByteArray, body: ByteArray, file: VaultFile, generation: Long
    ): UnlockResult {
        val session = Open(index, slotKey, checkTag, role, body.copyOf(), file.salt, file.iterations)
        return if (sessions.open(session, generation)) UnlockResult.Opened(session) else UnlockResult.Interrupted
    }

    // ============================================================================================
    // Wipe
    // ============================================================================================

    /**
     * Destroys everything, each step tried even when one before it failed: the device key first,
     * then the session, then the vault file and every other file of the app.
     */
    internal fun wipe(keepAlias: Int? = null): Boolean {
        // Keep the marker through app-data cleanup so a restart retries even a partial wipe.
        var cancelled: CancellationException? = null
        fun step(block: () -> Unit): Boolean = try {
            storageAttempt(block).isSuccess
        } catch (e: CancellationException) {
            cancelled = e
            false
        }
        val marked = step { store.beginWipe() }
        val keyGone = step {
            if (keepAlias == null) {
                deviceKey.delete()
                check(deviceKey.state() == DeviceKey.State.ABSENT)
            } else {
                deviceKey.aliases!!.preserve(keepAlias)
                check(deviceKey.state() == DeviceKey.State.PRESENT)
            }
        }
        val closed = step { sessions.close() }
        val deleted = step { synchronized(fileLock) { store.delete() } }
        val cleared = step { appData.wipe() }
        cancelled?.let { throw it }
        if (!marked || !keyGone || !closed || !deleted || !cleared) return false
        return storageAttempt { store.finishWipe() }.isSuccess
    }

    private fun clearKey(): Boolean = storageAttempt {
        if (deviceKey.aliases != null || deviceKey.state() != DeviceKey.State.ABSENT) deviceKey.delete()
        deviceKey.state() == DeviceKey.State.ABSENT
    }.getOrDefault(false)

    /**
     * "Start over" on the lost-key screen: a [wipe], but only when a fresh look still finds the key
     * lost. That is the [status] saying KeyLost (a vault file and no key), or, with the status at Ready,
     * a key that refuses to start an operation as lost: the Keystore key keeps its alias when it is
     * invalidated, so only an operation finds out. The operation is aborted at once, before any prompt.
     * A key that starts one, or an error that may pass, wipes nothing: a vault that would open is
     * never wiped from there.
     *
     * @return whether it wiped
     */
    suspend fun startOver(): Boolean = gate.withLock {
        if (store.wipePending()) return wipe()
        val lost = when (status()) {
            Status.KeyLost -> true
            Status.Ready -> try {
                deviceKey.begin().abort()
                false
            } catch (e: KeyLostException) {
                true
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                false
            }
            else -> false
        }
        lost && wipe()
    }

    // ============================================================================================
    // Shared steps
    // ============================================================================================

    private fun wipeResult() = if (wipe()) UnlockResult.Wiped else UnlockResult.Failed

    /** Session writes take fileLock but can run during a prompt or key operation. Keep their slots. */
    private fun updateFailures(expected: VaultFile, count: Int): VaultFile? = synchronized(fileLock) {
        val current = commits.current() ?: return null
        commits.reserve(current, expected, count)
    }

    private fun randomBytes(size: Int) = ByteArray(size).also(random::nextBytes)

    private fun DeviceKey.Unavailable.reason() = when (this) {
        DeviceKey.Unavailable.NO_STRONGBOX -> UnsupportedReason.NO_STRONGBOX
        DeviceKey.Unavailable.NO_SCREEN_LOCK -> UnsupportedReason.NO_SCREEN_LOCK
    }

    // ============================================================================================
    // The session
    // ============================================================================================

    /**
     * An open vault. [index] is its slot, or -1 for a duress session kept in memory (a vault set up
     * before F-139, or a replacement that could not be written), which has no file behind it and
     * keeps everything in RAM; a replacement that was written is an ordinary main session. [role]
     * stays in here: [VaultSession] has no way to it.
     */
    private inner class Open(
        private val index: Int,
        private var slotKey: ByteArray,
        private var checkTag: ByteArray,
        private val role: Role,
        private var body: ByteArray,
        private val salt: ByteArray,
        private val iterations: Int,
    ) : VaultSession {
        init { secret("session body", body) }
        @Volatile
        private var open = true
        private var meta: WalletMetadata? = VaultCrypto.metadata(body)
        private var entropyLength: Int? = if (meta == null) null else VaultCrypto.entropySize(body)

        override val isOpen: Boolean get() = open

        override fun metadata(): WalletMetadata? = synchronized(fileLock) { if (open) meta else null }

        override fun entropy(): ByteArray? = synchronized(fileLock) {
            val size = entropyLength
            if (open && size != null) body.copyOfRange(2, 2 + size) else null
        }

        override fun hasWallet(): Boolean = synchronized(fileLock) { open && body.isNotEmpty() }

        override fun saveWallet(wallet: StoredWallet): Boolean = synchronized(fileLock) {
            open && body.isEmpty() && persist(VaultCrypto.body(wallet))
        }

        override fun updateMetadata(metadata: WalletMetadata): Boolean = synchronized(fileLock) {
            val current = meta
            if (!open || current == null || current.id != metadata.id) return false
            val entropy = entropy() ?: return false
            try {
                persist(VaultCrypto.body(StoredWallet(entropy, metadata)))
            } finally {
                entropy.fill(0)
            }
        }

        override fun deleteWallet(): Boolean = synchronized(fileLock) { open && persist(ByteArray(0)) }

        /** Seals [next] into this session's slot and keeps it. Holding fileLock. False changes nothing. */
        private fun persist(next: ByteArray): Boolean {
            secret("pending body", next)
            val file = if (index < 0) null else commits.current()
            val payload = file?.let { VaultCrypto.payload(role, next)?.let { secret("write payload", it) } }
            if (file == null || payload == null) {
                next.fill(0)
                return false
            }
            try {
                if (commits.seal(file, index, slotKey, payload) == VaultStore.Commit.UNCHANGED) {
                    next.fill(0)
                    return false
                }
            } finally {
                payload.fill(0)
            }
            body.fill(0)
            body = next
            meta = VaultCrypto.metadata(next)
            entropyLength = if (meta == null) null else VaultCrypto.entropySize(next)
            return true
        }

        override fun checkPassword(password: CharArray): Boolean {
            try {
                if (!KeyDerivation.isEncodable(password)) return false
                val tag = synchronized(fileLock) { if (!open) return false else secret("password tag copy", checkTag.copyOf()) }
                val pre = try {
                    secret("password pre", pbkdf2(password, salt, iterations))
                } catch (e: IllegalArgumentException) {
                    tag.fill(0)
                    return false
                }
                password.fill('\u0000')
                val typed = secret("password check", VaultCrypto.checkTag(pre))
                pre.fill(0)
                val same = MessageDigest.isEqual(typed, tag)
                typed.fill(0)
                tag.fill(0)
                return same && open
            } finally {
                password.fill('\u0000')
            }
        }

        override suspend fun changePassword(old: CharArray, new: CharArray): ChangeResult = try {
            changePasswordLocked(old, new)
        } finally {
            old.fill('\u0000')
            new.fill('\u0000')
        }

        private suspend fun changePasswordLocked(old: CharArray, new: CharArray): ChangeResult = gate.withLock {
            if (!KeyDerivation.isEncodable(new)) return ChangeResult.Failed
            if (!withContext(Dispatch.background) { checkPassword(old) }) return ChangeResult.WrongPassword
            if (index < 0) return ChangeResult.Failed
            val derived = when (val c = auth.confirm(new, salt, iterations)) {
                is Confirmation.Ok -> c
                is Confirmation.No -> return when (c.answer) {
                    CredentialPrompt.Result.LOCKED_OUT -> ChangeResult.LockedOut
                    CredentialPrompt.Result.FAILED -> ChangeResult.Failed
                    else -> ChangeResult.Cancelled
                }
                Confirmation.Lost, Confirmation.Broken -> return ChangeResult.Failed
            }
            val newKey = derived.key
            val newTag = checkNotNull(derived.tag)
            var kept = false
            try {
                synchronized(fileLock) {
                    if (!open) return ChangeResult.Failed
                    val file = commits.current() ?: return ChangeResult.Failed
                    // The main vault only: a new password that opens another slot is another
                    // vault's, refused so the owner can't lock a vault away or arm a wipe by
                    // accident. A decoy session tests nothing against other slots: its outcome
                    // must not depend on them.
                    if (role == Role.MAIN) {
                        for (i in 0 until VaultFile.SLOTS) {
                            if (i == index) continue
                            val other = try {
                                openSlot(newKey, file.aad(i), file.slot(i))
                            } catch (e: Exception) {
                                if (e is CancellationException) throw e
                                return ChangeResult.Failed
                            } ?: continue
                            other.fill(0)
                            return ChangeResult.Unavailable
                        }
                    }
                    val payload = VaultCrypto.payload(role, body)?.let { secret("change payload", it) } ?: return ChangeResult.Failed
                    try {
                        if (commits.seal(file, index, newKey, payload) == VaultStore.Commit.UNCHANGED) {
                            return ChangeResult.Failed
                        }
                    } finally {
                        payload.fill(0)
                    }
                    slotKey.fill(0)
                    checkTag.fill(0)
                    slotKey = newKey
                    checkTag = newTag
                    kept = true
                }
                ChangeResult.Changed
            } finally {
                if (!kept) {
                    newKey.fill(0)
                    newTag.fill(0)
                }
            }
        }

        override fun close() = synchronized(fileLock) {
            open = false
            slotKey.fill(0)
            checkTag.fill(0)
            body.fill(0)
            body = ByteArray(0)
            meta = null
            entropyLength = null
        }
    }
}

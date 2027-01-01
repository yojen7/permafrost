package io.github.yojen7.permafrost.core.storage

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
}

/** [VAULT_UNCHECKED]: a lookup of the vault file failed, so it is neither seen nor known absent; nothing was erased. */
enum class UnsupportedReason { NO_STRONGBOX, NO_SCREEN_LOCK, KEY_REFUSED, DAMAGED_VAULT, CLEANUP_FAILED, VAULT_UNCHECKED }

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
 * in the file counts wrong passwords since the last main or duress unlock; the [MAX_FAILURES]th
 * wipes. A duress unlock destroys the other slots ([Duress]).
 *
 * Passwords come as `CharArray`s, never as `String`s. Every function here that is given one zeroes it
 * before it returns, whatever the outcome, and as soon as its PBKDF2 has read it: the caller hands
 * over a copy and doesn't use it again.
 *
 * A wipe deletes the device key first: from then on no slot can be opened by anyone, from this file
 * or any copy of it.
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
    private val deriveCheckTag: (ByteArray) -> ByteArray = VaultCrypto::checkTag,
) {
    companion object {
        /** PBKDF2-HMAC-SHA256 iterations for a new vault (OWASP's figure). */
        const val PBKDF2_ITERATIONS = 600_000

        /** Wrong app passwords since the last main or duress unlock at which everything is wiped. */
        const val MAX_FAILURES = 10

        /** How often the count is written after a password that opened a slot, before giving up. */
        private const val COUNT_WRITES = 3

        const val PASSWORD_CHARACTERS = "Use only printable ASCII for the password (letters A to Z and a to z, digits, punctuation and spaces)."
        const val PASSWORD_UNAVAILABLE = "This password can't be used. Choose another."
    }

    sealed interface Status {
        data class Unsupported(val reason: UnsupportedReason) : Status
        data object Fresh : Status
        data object Ready : Status
        /** A vault whose key is gone: it can never be opened again. */
        data object KeyLost : Status
    }

    sealed interface SetupResult {
        data class Done(val session: VaultSession) : SetupResult
        /** The vault was written, but the app was locked meanwhile: no session; unlock next. */
        data object Interrupted : SetupResult
        /** Setup must never overwrite an existing vault. */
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
        /** A prompt error counts nothing, but unlike cancellation it must be shown. */
        data object PromptFailed : UnlockResult
        /** The system refuses device credentials for now: nothing counted. */
        data object LockedOut : UnlockResult
        /** The app was locked meanwhile, or no vault is left (a wipe): nothing opened. Recheck [status]. */
        data object Interrupted : UnlockResult
        /** The device key is gone or was invalidated for good: no vault on this device opens again. */
        data object KeyLost : UnlockResult
        /** The device key or the file could not be used, for now: no password checked; try again. */
        data object Failed : UnlockResult
        /**
         * The count couldn't be put right and stays at the last allowed guess, though the password
         * opened a slot or was never checked: nothing opened, and the next unlock wipes.
         */
        data object NextUnlockWipes : UnlockResult
    }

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

    /** A wipe in progress and an interrupted wipe both require cleanup until the marker clears. */
    fun status(): Status {
        if (store.wipePending()) return Status.Unsupported(UnsupportedReason.CLEANUP_FAILED)
        if (synchronized(fileLock) { store.exists() }) return existingStatus()
        // Setup replaces the file: only one known to be absent leads there
        if (!synchronized(fileLock) { store.absent() }) return Status.Unsupported(UnsupportedReason.VAULT_UNCHECKED)
        return deviceKey.unavailable()?.let { Status.Unsupported(it.reason()) } ?: Status.Fresh
    }

    // A missing file alone cannot prove the key is orphaned while a session is open.
    // Hold the gate so cleanup cannot delete a new setup's key.
    suspend fun recover(): Status {
        val clean = gate.withLock {
            when {
                store.wipePending() -> wipe()
                sessions.current() != null || synchronized(fileLock) { store.exists() } -> true
                // A deleted key can't come back: a file lookup that fails keeps it, and says so
                !synchronized(fileLock) { store.absent() } -> return Status.Unsupported(UnsupportedReason.VAULT_UNCHECKED)
                else -> wipe()
            }
        }
        return if (clean) status() else Status.Unsupported(UnsupportedReason.CLEANUP_FAILED)
    }

    private fun existingStatus(): Status {
        // Only a successful read with a bad format or tag permits destructive recovery.
        return storageAttempt {
            if (deviceKey.state() != DeviceKey.State.PRESENT) return Status.KeyLost
            if (commits.read() == VaultCommits.Read.Damaged) Status.Unsupported(UnsupportedReason.DAMAGED_VAULT)
            else Status.Ready
        }.getOrDefault(Status.Ready)
    }

    /** Called only after the damaged-file confirmation. A recovered or newly opened vault stays; a wipe begun goes on. */
    internal suspend fun startOverDamaged(): Boolean = gate.withLock {
        sessions.current() == null &&
            (store.wipePending() || existingStatus() == Status.Unsupported(UnsupportedReason.DAMAGED_VAULT)) && wipe()
    }

    /** Setup never replaces a vault. A lock since [generation] prevents opening even after a successful write. */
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
        if (passwords.any { !KeyDerivation.printable(it.second) }) return SetupResult.Failed
        for (i in passwords.indices) for (j in i + 1 until passwords.size) {
            if (passwords[i].second.contentEquals(passwords[j].second)) return SetupResult.Failed
        }
        // The setup screen with a vault behind it (a lost SetupInterrupted, a restored back stack)
        if (store.wipePending()) return SetupResult.Failed
        if (synchronized(fileLock) { store.exists() }) return SetupResult.Exists
        if (!synchronized(fileLock) { store.absent() }) return SetupResult.Unsupported(UnsupportedReason.VAULT_UNCHECKED)
        deviceKey.unavailable()?.let { return SetupResult.Unsupported(it.reason()) }

        // No vault is left, but this syncs the directory: an old wipe's marker that came back after a
        // power cut would erase the new vault
        if (storageAttempt { synchronized(fileLock) { store.delete() } }.isFailure) return SetupResult.Failed
        try {
            deviceKey.create()
        } catch (e: KeyRefusedException) {
            storageAttempt { deviceKey.delete() }
            return SetupResult.Unsupported(UnsupportedReason.KEY_REFUSED)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            storageAttempt { deviceKey.delete() }
            return SetupResult.Failed
        }

        val salt = randomBytes(VaultFile.SALT_SIZE)
        val slotKeys = ArrayList<ByteArray>()
        var mainTag: ByteArray? = null
        var written = false
        var handedOver = false
        var standIn: ByteArray? = null
        try {
            // Before any prompt: without a stand-in there is no setup, and nothing is written
            if (duress != null) standIn = secret("stand-in body", Duress.standInBody(standInWallet) ?: return SetupResult.Failed)
            for ((i, entry) in passwords.withIndex()) {
                val subtitle = if (passwords.size > 1) "Password ${i + 1} of ${passwords.size}" else null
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

            val positions = (0 until VaultFile.SLOTS).shuffled(random)
            var file = VaultFile(iterations, salt, 0, List(VaultFile.SLOTS) { randomBytes(VaultFile.SLOT_SIZE) })
            passwords.forEachIndexed { k, (role, _) ->
                val payload = secret("setup payload", VaultCrypto.payload(role, if (role == Role.DURESS) standIn!! else ByteArray(0))!!)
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
            standIn?.fill(0)
            slotKeys.forEachIndexed { k, key -> if (!(handedOver && k == 0)) key.fill(0) }
            if (!handedOver) mainTag?.fill(0)
            if (!written) {
                storageAttempt { synchronized(fileLock) { store.delete() } }
                storageAttempt { deviceKey.delete() }
            }
        }
    }

    /**
     * Unlock with [password]: the credential prompt, then one device key operation and a trial of all
     * three slots. [generation] is [Sessions.generation] read when the user acted: if the app is locked
     * after that, no session opens (a duress match still destroys the other slots).
     *
     * The wrong-password counter goes up before the operation's result is used, and is put back for a
     * decoy unlock and zeroed for a main or duress one. A cancelled prompt counts nothing. [password]
     * is zeroed, whatever the outcome.
     */
    suspend fun unlock(password: CharArray, generation: Long): UnlockResult = try {
        unlockLocked(password, generation)
    } finally {
        password.fill('\u0000')
    }

    private suspend fun unlockLocked(password: CharArray, generation: Long): UnlockResult = gate.withLock {
        // No vault has another password: such a guess would be counted, and could never open one
        if (!KeyDerivation.printable(password)) return UnlockResult.Failed
        if (store.wipePending()) return wipeResult()
        if (!synchronized(fileLock) { store.exists() }) return UnlockResult.Interrupted
        // Transient read errors must neither count a guess nor route to key loss.
        val state = storageAttempt { deviceKey.state() }.getOrElse { return UnlockResult.Failed }
        if (state != DeviceKey.State.PRESENT) return UnlockResult.KeyLost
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
            reserved?.let { putBack(it, before) }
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
            Confirmation.Broken -> return reserved?.let { unchecked(it, before) } ?: UnlockResult.Failed
        }
        val file = checkNotNull(reserved)
        val slotKey = derived.key
        val checkTag = checkNotNull(derived.tag)
        val bodies = arrayOfNulls<ByteArray>(VaultFile.SLOTS)
        var handedOver = false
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
                val result = unchecked(file, before)
                if (e is CancellationException) throw e
                return result
            }
            fun slotOf(role: Role) = roles.indexOf(role).takeIf { it >= 0 }
            val slot = slotOf(Role.DURESS) ?: slotOf(Role.DECOY) ?: slotOf(Role.MAIN)
                ?: return if (file.failures >= MAX_FAILURES) wipeResult() else UnlockResult.Wrong
            val role = roles[slot]!!
            // Duress requires durable sibling destruction. A visible rename suffices for main and decoy counts.
            // A concurrent lock blocks opening but leaves the write in place. A failed write is tried
            // again while the password is known to be right: a count left at the last allowed guess
            // wipes at the next unlock, before any password is checked.
            val written = (1..COUNT_WRITES).any {
                when (role) {
                    Role.DURESS -> destroySiblings(file, slot)
                    Role.DECOY -> updateFailures(file, before) != null
                    Role.MAIN -> updateFailures(file, 0) != null
                }
            }
            if (!written) return countLeft(file)
            return openSession(slot, role, slotKey, checkTag, bodies[slot]!!, file, generation).also { handedOver = true }
        } finally {
            bodies.forEach { it?.fill(0) }
            if (!handedOver) {
                slotKey.fill(0)
                checkTag.fill(0)
            }
        }
    }

    /** Puts back the count that [reserved] took for a password that was never checked. */
    private fun unchecked(reserved: VaultFile, before: Int): UnlockResult =
        if (putBack(reserved, before)) UnlockResult.Failed else countLeft(reserved)

    private fun putBack(reserved: VaultFile, before: Int): Boolean =
        (1..COUNT_WRITES).any { updateFailures(reserved, before) != null }

    private fun countLeft(file: VaultFile): UnlockResult =
        if ((commits.current() ?: file).failures >= MAX_FAILURES) UnlockResult.NextUnlockWipes else UnlockResult.Failed

    private fun openSession(
        index: Int, role: Role, slotKey: ByteArray, checkTag: ByteArray, body: ByteArray, file: VaultFile, generation: Long
    ): UnlockResult {
        val session = Open(index, slotKey, checkTag, role, body.copyOf(), file.salt, file.iterations)
        return if (sessions.open(session, generation)) UnlockResult.Opened(session) else UnlockResult.Interrupted
    }

    /** A failed step must not prevent the remaining cleanup attempts. */
    internal fun wipe(): Boolean {
        // Keep the marker through app-data cleanup so a restart retries even a partial wipe.
        var cancelled: CancellationException? = null
        fun step(block: () -> Unit): Boolean = try {
            storageAttempt(block).isSuccess
        } catch (e: CancellationException) {
            cancelled = e
            false
        }
        step { store.beginWipe() }
        val keyGone = step {
            deviceKey.delete()
            check(deviceKey.state() == DeviceKey.State.ABSENT)
        }
        val closed = step { sessions.close() }
        step { synchronized(fileLock) { store.delete() } }
        val cleared = step { appData.wipe() }
        cancelled?.let { throw it }
        // Done once the files are gone, though a directory sync after a step failed
        if (!keyGone || !closed || !cleared || !synchronized(fileLock) { store.gone() }) return false
        storageAttempt { store.finishWipe() }
        return !store.wipePending()
    }

    // Recheck before erasing. An invalidated key can retain its alias, so probe it without a prompt.
    // A working key or a transient failure must leave the vault intact.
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

    private fun wipeResult() = if (wipe()) UnlockResult.Wiped else UnlockResult.Failed

    /** Session writes take fileLock but can run during a prompt or key operation. Keep their slots. */
    private fun updateFailures(expected: VaultFile, count: Int): VaultFile? = synchronized(fileLock) {
        val current = commits.current() ?: return null
        commits.reserve(current, expected, count)
    }

    // A power cut after rename alone could restore the other slots after showing the duress session.
    // So a try whose sync failed is made again, on the file it left: the count in that one is zero.
    private fun destroySiblings(expected: VaultFile, slot: Int): Boolean = synchronized(fileLock) {
        val current = commits.current()?.takeIf { it.sameHeader(expected) || it.sameHeader(expected.withFailures(0)) } ?: return false
        commits.replace(Duress.destroySiblings(current, slot, random)) == VaultStore.Commit.DURABLE
    }

    private fun randomBytes(size: Int) = ByteArray(size).also(random::nextBytes)

    private fun DeviceKey.Unavailable.reason() = when (this) {
        DeviceKey.Unavailable.NO_STRONGBOX -> UnsupportedReason.NO_STRONGBOX
        DeviceKey.Unavailable.NO_SCREEN_LOCK -> UnsupportedReason.NO_SCREEN_LOCK
    }

    /** An open vault, in slot [index]. [role] stays in here: [VaultSession] has no way to it. */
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
            val file = commits.current()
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
            var tag: ByteArray? = null
            var pre: ByteArray? = null
            var typed: ByteArray? = null
            try {
                if (!KeyDerivation.printable(password)) return false
                tag = synchronized(fileLock) { if (!open) return false else secret("password tag copy", checkTag.copyOf()) }
                pre = try {
                    secret("password pre", pbkdf2(password, salt, iterations))
                } catch (e: IllegalArgumentException) {
                    return false
                }
                typed = secret("password check", deriveCheckTag(pre))
                return MessageDigest.isEqual(typed, tag) && open
            } finally {
                password.fill('\u0000')
                tag?.fill(0)
                pre?.fill(0)
                typed?.fill(0)
            }
        }

        override suspend fun changePassword(old: CharArray, new: CharArray): ChangeResult = try {
            changePasswordLocked(old, new)
        } finally {
            old.fill('\u0000')
            new.fill('\u0000')
        }

        private suspend fun changePasswordLocked(old: CharArray, new: CharArray): ChangeResult = gate.withLock {
            if (!KeyDerivation.printable(new)) return ChangeResult.Failed
            if (!withContext(Dispatch.background) { checkPassword(old) }) return ChangeResult.WrongPassword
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

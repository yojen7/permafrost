package com.gorunjinian.metrovault.core.storage

/**
 * Process-wide state of a duress session: the fake session the app opens
 * after a duress unlock (duress password or duress fingerprint) has destroyed
 * all real data. See [SecureStorage.enterDuressSession].
 *
 * While [isActive], [SecureStorage] reads and writes the two vault "files"
 * through [mainPrefs] and [decoyPrefs] instead of the encrypted files on
 * disk, so the throwaway wallet shown to the attacker, and anything they
 * create, exists only in RAM. [end] drops all of it; it runs whenever the
 * session is cleared (backgrounding, lock, another wipe), after which the
 * app has no main password and the next screen is first-time setup.
 *
 * In-session password prompts (change password, ...) verify against the
 * record [SecureStorage] placed in [decoyPrefs] at start: the duress
 * password's own verifier. A duress session is only ever entered by typing
 * that password, so the record exists; without one, no prompt accepts
 * anything.
 */
object DuressSession {

    @Volatile
    var isActive: Boolean = false
        private set

    /** RAM stand-ins for the main and decoy vault files. */
    val mainPrefs = InMemorySharedPreferences()
    val decoyPrefs = InMemorySharedPreferences()

    /** Starts a fresh session with empty stores; the caller stores the verifier into [decoyPrefs]. */
    fun start() {
        mainPrefs.wipe()
        decoyPrefs.wipe()
        isActive = true
    }

    /** Ends the session and drops everything it held. Safe to call when inactive. */
    fun end() {
        isActive = false
        mainPrefs.wipe()
        decoyPrefs.wipe()
    }
}

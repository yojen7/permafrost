package io.github.yojen7.permafrost.core.storage

import android.hardware.biometrics.BiometricPrompt

/**
 * The system's device-credential prompt (PIN, pattern or password, never a fingerprint), bound to one
 * [DeviceKey.Operation]. [SystemCredentialPrompt] is the app's; unit tests answer as told.
 */
fun interface CredentialPrompt {

    /**
     * Shows the prompt for [crypto] and waits for its end.
     * @param subtitle a line under the fixed title, or none
     */
    suspend fun confirm(crypto: BiometricPrompt.CryptoObject?, subtitle: String?): Result

    enum class Result {
        /** The credential was confirmed; the operation may finish. */
        CONFIRMED,

        /** Cancelled by the user, or by the app leaving the foreground. */
        CANCELLED,

        /** The system refuses credentials for now after too many wrong ones. */
        LOCKED_OUT,

        /** Anything else: the prompt could not be shown, or the system reported an error. */
        FAILED
    }
}

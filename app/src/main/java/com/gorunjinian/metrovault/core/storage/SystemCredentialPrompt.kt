package com.gorunjinian.metrovault.core.storage

import android.annotation.SuppressLint
import android.app.Activity
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/**
 * The platform's device-credential prompt (`android.hardware.biometrics.BiometricPrompt` with
 * DEVICE_CREDENTIAL only, which needs the USE_BIOMETRIC permission), shown over the resumed activity.
 *
 * The prompt is a system window: it does not pause the activity. The activity's [detach] in onPause
 * cancels a prompt still showing, so leaving the app (Home, rotation, a permission dialog) ends it
 * with CANCELLED, as does the system when the app leaves the foreground.
 */
// Holds the resumed activity only between its onResume and onPause
@SuppressLint("StaticFieldLeak")
object SystemCredentialPrompt : CredentialPrompt {
    private const val TITLE = "Confirm your screen lock"

    // Main thread only
    private var activity: Activity? = null
    // Ends the prompt showing, if any: cancels it and answers CANCELLED
    private var endShowing: (() -> Unit)? = null

    /** From the activity's onResume. */
    fun attach(activity: Activity) {
        this.activity = activity
    }

    /**
     * From the activity's onPause: cancels a prompt that is showing, and answers CANCELLED for it at
     * once rather than waiting for the system to report the cancel.
     */
    fun detach(activity: Activity) {
        endShowing?.invoke()
        endShowing = null
        if (this.activity === activity) this.activity = null
    }

    override suspend fun confirm(crypto: BiometricPrompt.CryptoObject?, subtitle: String?): CredentialPrompt.Result =
        withContext(Dispatchers.Main) {
            val host = activity ?: return@withContext CredentialPrompt.Result.CANCELLED
            suspendCancellableCoroutine { cont ->
                val signal = CancellationSignal()
                var ended = false
                fun end(result: CredentialPrompt.Result) {
                    if (ended) return
                    ended = true
                    endShowing = null
                    if (cont.isActive) cont.resume(result)
                }
                endShowing = {
                    signal.cancel()
                    end(CredentialPrompt.Result.CANCELLED)
                }
                cont.invokeOnCancellation { signal.cancel() }
                val callback = object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) =
                        end(CredentialPrompt.Result.CONFIRMED)

                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) = end(
                        when (errorCode) {
                            BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED,
                            BiometricPrompt.BIOMETRIC_ERROR_CANCELED,
                            BiometricPrompt.BIOMETRIC_ERROR_TIMEOUT -> CredentialPrompt.Result.CANCELLED
                            BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT,
                            BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT_PERMANENT -> CredentialPrompt.Result.LOCKED_OUT
                            else -> CredentialPrompt.Result.FAILED
                        }
                    )
                }
                try {
                    // Device credential only, so no negative button may be set
                    val builder = BiometricPrompt.Builder(host)
                        .setTitle(TITLE)
                        .setAllowedAuthenticators(BiometricManager.Authenticators.DEVICE_CREDENTIAL)
                    if (subtitle != null) builder.setSubtitle(subtitle)
                    val prompt = builder.build()
                    if (crypto != null) {
                        prompt.authenticate(crypto, signal, host.mainExecutor, callback)
                    } else {
                        prompt.authenticate(signal, host.mainExecutor, callback)
                    }
                } catch (e: Exception) {
                    end(CredentialPrompt.Result.FAILED)
                }
            }
        }
}

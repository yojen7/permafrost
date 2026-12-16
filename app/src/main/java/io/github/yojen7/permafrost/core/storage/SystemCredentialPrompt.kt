package io.github.yojen7.permafrost.core.storage

import android.annotation.SuppressLint
import android.app.Activity
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import io.github.yojen7.permafrost.core.run.Dispatch
import io.github.yojen7.permafrost.core.run.Dispatcher
import io.github.yojen7.permafrost.core.run.suspendCancellable
import io.github.yojen7.permafrost.core.run.withContext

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
    private class Showing(val host: Activity, val cancel: () -> Unit)
    private var endShowing: Showing? = null

    /** Whether a prompt's cancel closure is currently registered (for tests). */
    internal val hasShowing: Boolean get() = endShowing != null

    /** From the activity's onResume. */
    fun attach(activity: Activity) {
        this.activity = activity
    }

    /**
     * From the activity's onPause: cancels a prompt that is showing, and answers CANCELLED for it at
     * once rather than waiting for the system to report the cancel.
     */
    fun detach(activity: Activity) {
        if (this.activity === activity) this.activity = null
        endShowing?.takeIf { it.host === activity }?.cancel?.invoke()
    }

    override suspend fun confirm(crypto: BiometricPrompt.CryptoObject?, subtitle: String?): CredentialPrompt.Result =
        confirmWith(Dispatch.main) { host, end ->
            val signal = CancellationSignal()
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
            signal::cancel
        }

    internal suspend fun confirmWith(
        dispatcher: Dispatcher,
        show: (host: Activity, end: (CredentialPrompt.Result) -> Unit) -> () -> Unit,
    ): CredentialPrompt.Result = withContext(dispatcher) {
        val host = activity ?: return@withContext CredentialPrompt.Result.CANCELLED
        suspendCancellable { cont ->
            var ended = false
            var cancelSignal: (() -> Unit)? = null
            lateinit var mine: Showing
            fun end(result: CredentialPrompt.Result) {
                if (ended) return
                ended = true
                if (endShowing === mine) endShowing = null
                if (cont.isActive) cont.resume(result)
            }
            mine = Showing(host) {
                cancelSignal?.invoke()
                end(CredentialPrompt.Result.CANCELLED)
            }
            if (!cont.isActive) return@suspendCancellable
            endShowing = mine
            cont.invokeOnCancellation {
                if (endShowing === mine) endShowing = null
                cancelSignal?.invoke()
            }
            if (!cont.isActive) return@suspendCancellable
            try {
                val cancel = show(host, ::end)
                cancelSignal = cancel
                if (!cont.isActive && !ended) cancel()
            } catch (e: Exception) {
                end(CredentialPrompt.Result.FAILED)
            }
        }
    }
}

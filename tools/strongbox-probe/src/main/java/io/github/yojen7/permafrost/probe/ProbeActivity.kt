package io.github.yojen7.permafrost.probe

import android.app.Activity
import android.graphics.Typeface
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * The probe's one screen: two Run buttons and a plain-text report. It also shows the system
 * device-credential prompt for the probe and logs the activity's lifecycle during a run, so the
 * report shows whether the prompt pauses the activity (design section 8, fact 9).
 */
class ProbeActivity : Activity(), ProbeHost {

    private lateinit var reportView: TextView
    private lateinit var scrollView: ScrollView
    private lateinit var buttons: List<Button>
    private val mainHandler = Handler(Looper.getMainLooper())

    // Main thread only.
    private var running = false
    // A new prompt is shown only while the activity is resumed (not on its way to the background).
    // Written on the main thread, read by the probe thread too.
    @Volatile
    private var resumed = false
    private var activeSignal: CancellationSignal? = null
    private var pausesWhileShowing = 0
    private var stopsWhileShowing = 0
    private var cancelledInOnStop = false

    @Volatile
    private var tapNanos = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = dp(12)
        val runStrongBox = button("Run probe") { start(strongBox = true) }
        val runTee = button("Run in TEE mode") { start(strongBox = false) }
        buttons = listOf(runStrongBox, runTee)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(runStrongBox, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(runTee, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        }
        reportView = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextIsSelectable(true)
            text = INTRO
        }
        scrollView = ScrollView(this).apply { addView(reportView) }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(scrollView, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            setOnApplyWindowInsetsListener { v, insets ->
                val i = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                v.setPadding(pad + i.left, pad + i.top, pad + i.right, pad + i.bottom)
                WindowInsets.CONSUMED
            }
        }
        setContentView(root)
    }

    override fun onStart() {
        super.onStart()
        lifecycleEvent("onStart")
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        lifecycleEvent("onResume")
    }

    override fun onPause() {
        super.onPause()
        resumed = false
        if (activeSignal != null) pausesWhileShowing++
        lifecycleEvent("onPause")
    }

    override fun onStop() {
        super.onStop()
        val signal = activeSignal
        if (signal != null) {
            stopsWhileShowing++
            cancelledInOnStop = true
            lifecycleEvent("onStop: cancelling the prompt")
            signal.cancel()
        } else {
            lifecycleEvent("onStop")
        }
    }

    override fun onDestroy() {
        activeSignal?.cancel()
        lifecycleEvent("onDestroy")
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        lifecycleEvent(if (hasFocus) "window focus gained" else "window focus lost")
    }

    private fun lifecycleEvent(event: String) {
        if (!running) return
        log("    ~ t+${Probe.fmt(sinceTap())} ms $event${if (activeSignal != null) " (prompt showing)" else ""}")
    }

    private fun start(strongBox: Boolean) {
        if (running) return
        running = true
        buttons.forEach { it.isEnabled = false }
        reportView.text = ""
        tapNanos = SystemClock.elapsedRealtimeNanos()
        val probe = Probe(applicationContext, this, strongBox)
        Thread({
            try {
                probe.run()
            } finally {
                mainHandler.post {
                    running = false
                    buttons.forEach { it.isEnabled = true }
                }
            }
        }, "strongbox-probe").start()
    }

    // ---- ProbeHost --------------------------------------------------------------------------

    override fun log(line: String) {
        Log.i(TAG, line)
        // Always posted, so lines from both threads keep their order.
        mainHandler.post {
            reportView.append(line)
            reportView.append("\n")
            scrollView.post { scrollView.fullScroll(View.FOCUS_DOWN) }
        }
    }

    override fun sinceTap(): Double = (SystemClock.elapsedRealtimeNanos() - tapNanos) / 1e6

    override fun prompt(subtitle: String, crypto: BiometricPrompt.CryptoObject): PromptOutcome {
        val outcome = LinkedBlockingQueue<PromptOutcome>()
        val signal = CancellationSignal()
        // After an earlier prompt the activity may still be coming back to the front.
        val waitUntil = SystemClock.elapsedRealtime() + RESUME_WAIT_MS
        while (!resumed && SystemClock.elapsedRealtime() < waitUntil) Thread.sleep(50)
        mainHandler.post { show(subtitle, crypto, signal, outcome) }
        outcome.poll(PROMPT_TIMEOUT_MINUTES, TimeUnit.MINUTES)?.let { return it }
        mainHandler.post { signal.cancel() }
        val late = outcome.poll(10, TimeUnit.SECONDS)
        val now = sinceTap()
        return PromptOutcome(
            PromptOutcome.Kind.TIMED_OUT, now, now,
            message = "no answer in $PROMPT_TIMEOUT_MINUTES minutes, cancelled" +
                (late?.let { " (then ${it.kind} ${it.errorCode} ${it.message})" } ?: ""),
        )
    }

    private fun show(
        subtitle: String,
        crypto: BiometricPrompt.CryptoObject,
        signal: CancellationSignal,
        outcome: LinkedBlockingQueue<PromptOutcome>,
    ) {
        val shownAt = sinceTap()
        if (!resumed) {
            outcome.offer(PromptOutcome(PromptOutcome.Kind.SKIPPED, shownAt, shownAt, message = "the app is not in the foreground"))
            return
        }
        activeSignal = signal
        pausesWhileShowing = 0
        stopsWhileShowing = 0
        cancelledInOnStop = false

        fun end(kind: PromptOutcome.Kind, authType: Int = 0, code: Int = 0, message: String = "", error: Throwable? = null) {
            if (activeSignal !== signal) return // a late callback of an earlier prompt
            activeSignal = null
            outcome.offer(PromptOutcome(kind, shownAt, sinceTap(), authType, code, message, error,
                pausesWhileShowing, stopsWhileShowing, cancelledInOnStop))
        }

        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) =
                end(PromptOutcome.Kind.SUCCEEDED, authType = result.authenticationType)

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) =
                end(PromptOutcome.Kind.ERROR, code = errorCode, message = errString?.toString() ?: "")

            override fun onAuthenticationFailed() = log("    prompt: an attempt was rejected")

            override fun onAuthenticationHelp(helpCode: Int, helpString: CharSequence?) =
                log("    prompt: help $helpCode $helpString")
        }
        try {
            // Device credential only, so no negative button may be set.
            val prompt = BiometricPrompt.Builder(this)
                .setTitle("Confirm your screen lock")
                .setSubtitle(subtitle)
                .setAllowedAuthenticators(BiometricManager.Authenticators.DEVICE_CREDENTIAL)
                .build()
            log("    prompt shown at t+${Probe.fmt(shownAt)} ms")
            prompt.authenticate(crypto, signal, mainExecutor, callback)
        } catch (t: Throwable) {
            end(PromptOutcome.Kind.THREW, error = t)
        }
    }

    // ---- views ------------------------------------------------------------------------------

    private fun button(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        setOnClickListener { onClick() }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    companion object {
        private const val TAG = "PermafrostProbe"
        private const val PROMPT_TIMEOUT_MINUTES = 5L
        private const val RESUME_WAIT_MS = 3000L

        // Paragraphs without hard line breaks, so the text wraps to the screen.
        private val INTRO = listOf(
            "Permafrost StrongBox probe 0.0.1",
            "Checks whether this device's StrongBox can hold an HMAC-SHA256 key that needs the screen " +
                "lock (PIN or password) for every single use, and whether an AES-256-GCM key with the " +
                "same rule works as a fallback.",
            "Run probe: keys in StrongBox. This is the mode that counts.\n" +
                "Run in TEE mode: the same steps with keys in the TEE, not StrongBox.",
            "A run creates two throwaway keys, uses them on fixed public test bytes and deletes them. " +
                "It asks for the screen lock three times. The probe stores nothing and shows no key " +
                "material. A screen lock must be set.",
        ).joinToString("\n\n")
    }
}

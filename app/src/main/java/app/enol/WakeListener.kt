package app.enol

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/** Lets the wake listener step aside while Enol itself records or speaks. Main thread only. */
object MicArbiter {
    private val holders = mutableSetOf<Any>()
    private var watcher: ((Boolean) -> Unit)? = null
    val busy: Boolean get() = holders.isNotEmpty()

    fun set(owner: Any, holding: Boolean) {
        val before = busy
        if (holding) holders.add(owner) else holders.remove(owner)
        if (before != busy) watcher?.invoke(busy)
    }

    fun watch(listener: ((Boolean) -> Unit)?) {
        watcher = listener
    }
}

private val wakePhrase = Regex("(?:enol|enoll|inol|inall|anol|اينول|انول)(?:come|kam|كم|كام|تعال)")

/** True for "Enol come" and close mishearings, in English or Arabic script. */
fun isWakePhrase(heard: String) = wakePhrase.containsMatchIn(AppMatcher.normalize(heard))

/**
 * Restarts short recognition sessions until it hears the wake phrase. Android has no free
 * hot-word API, so this costs battery and some phones beep on each session. Main thread only.
 */
class WakeListener(
    private val context: Context,
    private val onWake: () -> Unit,
    private val onProblem: (Reply) -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var enabled = false
    private var screenOn = true
    private var onDevice = Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
    private val next = Runnable { cycle() }

    /** Some recognizers go silent without any callback; start over if that happens. */
    private val watchdog = Runnable { again(0) }

    fun start() {
        if (enabled) return
        enabled = true
        MicArbiter.watch { busy -> if (busy) release() else again(800) }
        again(0)
    }

    fun stop() {
        enabled = false
        MicArbiter.watch(null)
        release()
    }

    fun screen(on: Boolean) {
        screenOn = on
        if (on) again(500) else release()
    }

    private fun release() {
        main.removeCallbacks(next)
        main.removeCallbacks(watchdog)
        recognizer?.destroy()
        recognizer = null
    }

    private fun again(delay: Long) {
        release()
        if (enabled && screenOn && !MicArbiter.busy) main.postDelayed(next, delay)
    }

    private fun cycle() {
        if (!enabled || !screenOn || MicArbiter.busy) return
        val r = when {
            onDevice && Build.VERSION.SDK_INT >= 31 -> SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            SpeechRecognizer.isRecognitionAvailable(context) -> SpeechRecognizer.createSpeechRecognizer(context)
            else -> {
                onProblem(Reply("No speech service: the wake phrase is off.", "لا توجد خدمة صوت، تم إيقاف النداء."))
                stop()
                return
            }
        }
        recognizer = r
        r.setRecognitionListener(Session(r))
        r.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-US")
            .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5))
        main.postDelayed(watchdog, 20_000)
    }

    private inner class Session(private val owner: SpeechRecognizer) : RecognitionListener {
        private fun check(results: Bundle?): Boolean {
            if (owner !== recognizer) return false
            val heard = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
            if (heard.none(::isWakePhrase)) return false
            release()
            onWake()
            // If nothing took the microphone, resume waiting.
            if (!MicArbiter.busy) again(4000)
            return true
        }

        override fun onPartialResults(partialResults: Bundle?) {
            check(partialResults)
        }

        override fun onResults(results: Bundle?) {
            if (owner === recognizer && !check(results)) again(400)
        }

        override fun onError(error: Int) {
            if (owner !== recognizer) return
            when (error) {
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                    onProblem(Reply("Microphone permission is missing: the wake phrase is off.",
                        "صلاحية المايك ناقصة، تم إيقاف النداء."))
                    stop()
                }
                // Language not supported / unavailable on the on-device engine.
                12, 13 -> if (onDevice) {
                    onDevice = false
                    again(500)
                } else {
                    onProblem(Reply("English speech isn't available: the wake phrase is off.",
                        "التعرف على الإنجليزية غير متاح، تم إيقاف النداء."))
                    stop()
                }
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> again(400)
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> again(3000)
                else -> again(15_000) // network, server or rate limit: back off
            }
        }

        override fun onReadyForSpeech(params: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onEvent(eventType: Int, params: Bundle?) {}
    }
}

package app.enol

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.widget.Toast

enum class VoiceState { IDLE, LISTENING, THINKING, SPEAKING }

/** Main-thread only. Recognizes Arabic or English; commands in both are understood. */
class VoiceEngine(
    private val context: Context,
    private val onState: (VoiceState) -> Unit,
    private val onAnswer: (Answer) -> Unit = {},
) {
    private val config = Config(context)
    private val assistant = Assistant(context)
    private val main = Handler(Looper.getMainLooper())
    private var current = VoiceState.IDLE
    private val speaker = Speaker(context,
        onStart = { if (current == VoiceState.IDLE) move(VoiceState.SPEAKING) },
        onDone = { if (current == VoiceState.SPEAKING) move(VoiceState.IDLE) },
        onProblem = { Toast.makeText(context, it, Toast.LENGTH_LONG).show() })
    private var recognizer: SpeechRecognizer? = null

    val arabic: Boolean get() = config.voiceArabic

    private fun move(next: VoiceState) {
        current = next
        MicArbiter.set(this, next != VoiceState.IDLE)
        if (next != VoiceState.LISTENING) ChatStore.level = 0f
        onState(next)
    }

    /** Mic button: start listening, or stop if already listening. */
    fun toggle() {
        if (current == VoiceState.LISTENING) stop() else listen()
    }

    fun listen() {
        speaker.stop()
        start(useGoogle = true, retries = 2)
    }

    fun stop() {
        main.removeCallbacksAndMessages(null)
        recognizer?.destroy()
        recognizer = null
        speaker.stop()
        move(VoiceState.IDLE)
    }

    private fun googleService() = context.packageManager
        .queryIntentServices(Intent(RecognitionService.SERVICE_INTERFACE), 0)
        .firstOrNull { it.serviceInfo.packageName == "com.google.android.googlequicksearchbox" }
        ?.serviceInfo

    private fun start(useGoogle: Boolean, retries: Int) {
        // A fresh recognizer per attempt avoids "busy" and stale-callback errors.
        recognizer?.destroy()
        recognizer = null
        val google = if (useGoogle) googleService() else null
        val r = when {
            google != null -> SpeechRecognizer.createSpeechRecognizer(context,
                ComponentName(google.packageName, google.name))
            SpeechRecognizer.isRecognitionAvailable(context) ->
                SpeechRecognizer.createSpeechRecognizer(context)
            else -> null
        }
        if (r == null) {
            fail(Reply("No speech service. Install or update the Google app, or type your command.",
                "لا توجد خدمة تعرّف على الكلام. ثبّت أو حدّث تطبيق Google، أو اكتب الأمر."))
            return
        }
        recognizer = r
        val tag = if (arabic) "ar-JO" else "en-US"
        r.setRecognitionListener(Listener(r, google != null, retries))
        move(VoiceState.LISTENING)
        r.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, tag)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, tag)
            .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
            .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, false)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            // Hints only: some recognizers ignore them.
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L)
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1200L)
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 3000L))
    }

    private fun execute(heard: List<String>) {
        // Prefer the guess that is a clear command over a free-form sentence.
        val text = heard.firstOrNull {
            val c = CommandParser.parse(it)
            c != Command.Unknown && c != Command.Greeting && c !is Command.OpenApp
        } ?: heard.firstOrNull { CommandParser.parse(it) is Command.OpenApp } ?: heard.first()
        assistant.submit(text) {
            speak(it)
            onAnswer(it)
        }
    }

    private fun fail(reply: Reply, offerSwitch: Boolean = false) {
        move(VoiceState.IDLE)
        val text = reply.text(config.uiArabic)
        ChatStore.enol(text, isError = true, offerSwitch = offerSwitch)
        onAnswer(Answer(text, isError = true))
    }

    private fun speak(answer: Answer) {
        if (!answer.isError && current != VoiceState.LISTENING) speaker.speak(answer.text)
    }

    private inner class Listener(
        private val owner: SpeechRecognizer,
        private val usingGoogle: Boolean,
        private val retries: Int,
    ) : RecognitionListener {
        private var partial: List<String> = emptyList()
        private var done = false

        private fun strings(b: Bundle?): List<String> =
            b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty().filter { it.isNotBlank() }

        private fun live() = !done && owner === recognizer

        /** True once per session, and never for a replaced recognizer. */
        private fun finish(): Boolean {
            if (!live()) return false
            done = true
            return true
        }

        override fun onPartialResults(partialResults: Bundle?) {
            strings(partialResults).takeIf { it.isNotEmpty() }?.let { partial = it }
        }

        override fun onResults(results: Bundle?) {
            if (!finish()) return
            move(VoiceState.IDLE)
            val heard = strings(results).ifEmpty { partial }
            if (heard.isEmpty()) noMatch() else execute(heard)
        }

        override fun onError(error: Int) {
            if (!finish()) return
            val noSpeech = error == SpeechRecognizer.ERROR_NO_MATCH ||
                error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
            when {
                noSpeech && partial.any { CommandParser.parse(it) != Command.Unknown } -> {
                    move(VoiceState.IDLE)
                    execute(partial)
                }
                // Listen once more before complaining.
                noSpeech && retries > 0 -> again(useGoogle = usingGoogle)
                noSpeech -> noMatch()
                // Some phones reject the Google component: fall back to the default recognizer.
                usingGoogle && retries > 0 && error in listOf(5, 9, 11) -> again(useGoogle = false)
                error in listOf(8, 10) && retries > 0 -> again(useGoogle = usingGoogle)
                else -> fail(describe(error))
            }
        }

        private fun again(useGoogle: Boolean) {
            main.postDelayed({ if (owner === recognizer) start(useGoogle, retries - 1) }, 350)
        }

        private fun noMatch() = fail(
            if (arabic) Reply("I didn't catch that (error 7). I'm listening in Arabic.",
                "ما سمعت كلام واضح (خطأ 7). أنا بسمع بالعربية، قرّب المايك وجرّب مرة ثانية.")
            else Reply("I didn't catch that (error 7). I'm listening in English.",
                "ما سمعت كلام واضح (خطأ 7). أنا بسمع بالإنجليزية، قرّب المايك وجرّب مرة ثانية."),
            offerSwitch = true)

        override fun onRmsChanged(rmsdB: Float) {
            if (live()) ChatStore.level = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
        }
        override fun onEndOfSpeech() { if (live()) move(VoiceState.THINKING) }
        override fun onReadyForSpeech(params: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEvent(eventType: Int, params: Bundle?) {}
    }

    // Numbers are SpeechRecognizer.ERROR_* values (some were added after API 30).
    private fun describe(error: Int): Reply = when (error) {
        1, 2 -> Reply("Speech network problem (error $error).", "مشكلة إنترنت بخدمة الصوت (خطأ $error).")
        3 -> Reply("Microphone is busy or unavailable (error 3).", "المايك مشغول أو غير متاح (خطأ 3).")
        4, 11 -> Reply("Speech server error (error $error).", "خطأ في خادم الصوت (خطأ $error).")
        8, 10 -> Reply("Speech service is busy (error $error). Wait a second.",
            "خدمة الصوت مشغولة (خطأ $error). انتظر ثانية.")
        9 -> Reply("Microphone permission missing (error 9). Allow it for Enol and the Google app.",
            "صلاحية المايك ناقصة (خطأ 9). فعّلها لـ Enol ولتطبيق Google.")
        12, 13 -> Reply("This language isn't available (error $error). Add it in Google voice settings.",
            "هذه اللغة غير متاحة (خطأ $error). أضفها من إعدادات صوت Google.")
        else -> Reply("Voice error $error. Try again or type.", "خطأ صوتي $error. جرّب مرة ثانية أو اكتب.")
    }

    fun release() {
        main.removeCallbacksAndMessages(null)
        recognizer?.destroy()
        recognizer = null
        speaker.release()
        MicArbiter.set(this, false)
    }
}

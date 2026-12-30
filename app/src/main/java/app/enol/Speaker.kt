package app.enol

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.concurrent.thread

/** ElevenLabs when a key is set, otherwise (or on any failure) the phone's own voice. Main thread only. */
class Speaker(
    private val context: Context,
    private val onStart: () -> Unit,
    private val onDone: () -> Unit,
    private val onProblem: (String) -> Unit,
) {
    private val config = Config(context)
    private val main = Handler(Looper.getMainLooper())
    private var ttsReady = false
    private val tts = TextToSpeech(context) { ttsReady = it == TextToSpeech.SUCCESS }
    private var player: MediaPlayer? = null
    private var file: File? = null
    private var turn = 0 // a newer request or stop() makes older downloads irrelevant

    init {
        // TTS callbacks arrive on a background thread.
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                main.post { onStart() }
            }
            override fun onDone(utteranceId: String?) = quiet()
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) = quiet()
            override fun onStop(utteranceId: String?, interrupted: Boolean) = quiet()
            private fun quiet() {
                main.post { onDone() }
            }
        })
    }

    fun speak(raw: String) {
        stop()
        val text = speakable(raw)
        if (text.isEmpty()) return
        val key = config.elevenKey
        if (!config.cloudVoice || key.isBlank()) {
            speakLocally(text)
            return
        }
        val mine = turn
        val voice = config.elevenVoice
        onStart() // claim the audio state while the download runs
        thread {
            val result = runCatching { download(text, key, voice) }
            main.post {
                if (mine != turn) {
                    result.getOrNull()?.delete()
                    return@post
                }
                result.fold({ play(it, text) }) { fail(it, text) }
            }
        }
    }

    private fun download(text: String, key: String, voice: String): File {
        val url = "https://api.elevenlabs.io/v1/text-to-speech/${Uri.encode(voice)}?output_format=mp3_44100_128"
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 10_000
            c.readTimeout = 30_000
            c.instanceFollowRedirects = false // never forward the key elsewhere
            c.requestMethod = "POST"
            c.doOutput = true
            c.setRequestProperty("xi-api-key", key)
            c.setRequestProperty("Content-Type", "application/json")
            val body = JSONObject().put("text", text).put("model_id", "eleven_flash_v2_5")
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = c.responseCode
            if (code !in 200..299) throw IOException("HTTP $code")
            val out = File.createTempFile("voice", ".mp3", context.cacheDir)
            try {
                c.inputStream.use { input -> out.outputStream().use { input.copyTo(it) } }
            } catch (e: IOException) {
                out.delete()
                throw e
            }
            return out
        } finally {
            c.disconnect()
        }
    }

    private fun play(audio: File, text: String) {
        file = audio
        val media = MediaPlayer()
        player = media
        try {
            media.setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            media.setDataSource(audio.path)
            media.setOnPreparedListener { it.start() }
            media.setOnCompletionListener {
                discard()
                onDone()
            }
            media.setOnErrorListener { _, what, _ ->
                fail(IOException("player $what"), text)
                true
            }
            media.prepareAsync()
        } catch (e: IOException) {
            fail(e, text)
        }
    }

    private fun fail(error: Throwable, text: String) {
        discard()
        val reason = error.message ?: error.javaClass.simpleName
        onProblem(if (config.uiArabic) "صوت ElevenLabs فشل ($reason)، استخدمت صوت الهاتف."
            else "ElevenLabs voice failed ($reason). Using the phone voice.")
        speakLocally(text)
    }

    private fun speakLocally(text: String) {
        val locale = Locale.forLanguageTag(if (hasArabic(text)) "ar" else "en-US")
        if (ttsReady && tts.setLanguage(locale) >= TextToSpeech.LANG_AVAILABLE)
            tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "enol")
        else onDone()
    }

    private fun discard() {
        player?.release()
        player = null
        file?.delete()
        file = null
    }

    fun stop() {
        turn++
        discard()
        tts.stop()
        onDone()
    }

    fun release() {
        stop()
        tts.shutdown()
    }
}

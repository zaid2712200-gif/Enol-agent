package app.enol

import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

data class ChatMessage(
    val id: Long,
    val text: String,
    val fromUser: Boolean,
    val isError: Boolean = false,
    val offerSwitch: Boolean = false,
    val fromAi: Boolean = false,
    /** What the AI sees for this message (device actions are stored as CMD lines). */
    val history: String = text,
    val time: Long = System.currentTimeMillis(),
    val retryable: Boolean = false,
    /** A problem worth showing under a successful reply, such as a provider fallback. */
    val note: String? = null,
)

/** In-memory chat shared by the app screen and the floating window. Main thread only. */
object ChatStore {
    val messages = mutableStateListOf<ChatMessage>()
    var busy by mutableIntStateOf(0) // AI requests in flight
    var retrying by mutableStateOf(false) // server busy, trying again
    var level by mutableFloatStateOf(0f) // microphone loudness, 0..1
    private var nextId = 0L

    var mood by mutableStateOf<Mood?>(null) // the character's short-lived reaction
        private set
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val calm = Runnable { mood = null }

    fun feel(reaction: Mood?) {
        main.removeCallbacks(calm)
        mood = reaction
        if (reaction != null) main.postDelayed(calm, 6000)
    }

    fun user(text: String) = add(ChatMessage(nextId++, text, fromUser = true))

    fun enol(
        text: String, isError: Boolean = false, offerSwitch: Boolean = false,
        fromAi: Boolean = false, history: String = text,
        retryable: Boolean = false, note: String? = null,
    ) {
        // Never stack the same error twice in a row.
        val last = messages.lastOrNull()
        if (isError && last != null && last.isError && last.text == text) return
        add(ChatMessage(nextId++, text, false, isError, offerSwitch, fromAi, history, retryable = retryable, note = note))
    }

    private fun add(message: ChatMessage) {
        messages.add(message)
        if (messages.size > 200) messages.removeAt(0)
    }
}

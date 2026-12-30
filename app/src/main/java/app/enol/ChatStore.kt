package app.enol

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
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
    private var preferences: android.content.SharedPreferences? = null

    var mood by mutableStateOf<Mood?>(null) // the character's short-lived reaction
        private set
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val calm = Runnable { mood = null }

    fun initialize(context: Context) {
        if (preferences != null) return
        preferences = context.applicationContext.getSharedPreferences("enol_chat_history", Context.MODE_PRIVATE)
        val raw = preferences?.getString("messages", null) ?: return
        runCatching {
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                val item = array.getJSONObject(i)
                messages.add(ChatMessage(
                    id = item.optLong("id", i.toLong()), text = item.optString("text"),
                    fromUser = item.optBoolean("fromUser"), isError = item.optBoolean("isError"),
                    offerSwitch = item.optBoolean("offerSwitch"), fromAi = item.optBoolean("fromAi"),
                    history = item.optString("history", item.optString("text")),
                    time = item.optLong("time", System.currentTimeMillis()),
                    retryable = item.optBoolean("retryable"),
                    note = if (item.isNull("note")) null else item.optString("note")
                ))
            }
            nextId = (messages.maxOfOrNull { it.id } ?: -1L) + 1L
        }.onFailure {
            messages.clear()
            preferences?.edit()?.remove("messages")?.apply()
        }
    }

    fun clear() {
        messages.clear()
        persist()
    }

    fun removeLast() {
        if (messages.isNotEmpty()) {
            messages.removeAt(messages.lastIndex)
            persist()
        }
    }

    private fun persist() {
        val array = JSONArray()
        messages.forEach { m ->
            array.put(JSONObject().apply {
                put("id", m.id); put("text", m.text); put("fromUser", m.fromUser)
                put("isError", m.isError); put("offerSwitch", m.offerSwitch)
                put("fromAi", m.fromAi); put("history", m.history); put("time", m.time)
                put("retryable", m.retryable); put("note", m.note)
            })
        }
        preferences?.edit()?.putString("messages", array.toString())?.apply()
    }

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
        persist()
    }
}

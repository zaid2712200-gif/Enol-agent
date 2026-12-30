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
    val history: String = text,
    val time: Long = System.currentTimeMillis(),
    val retryable: Boolean = false,
    val note: String? = null,
)

data class ChatConversation(
    val id: Long,
    val title: String,
    val updatedAt: Long,
    val messages: List<ChatMessage>,
)

/** Main-thread chat state shared by the app screen and the floating window. */
object ChatStore {
    val messages = mutableStateListOf<ChatMessage>()
    val conversations = mutableStateListOf<ChatConversation>()
    var currentConversationId by mutableStateOf(0L)
        private set
    var busy by mutableIntStateOf(0)
    var retrying by mutableStateOf(false)
    var level by mutableFloatStateOf(0f)
    private var nextId = 0L
    private var nextConversationId = 1L
    private var preferences: android.content.SharedPreferences? = null

    var mood by mutableStateOf<Mood?>(null)
        private set
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val calm = Runnable { mood = null }

    fun initialize(context: Context) {
        if (preferences != null) return
        preferences = context.applicationContext.getSharedPreferences("enol_chat_history", Context.MODE_PRIVATE)
        val raw = preferences?.getString("conversations", null)
        if (!raw.isNullOrBlank()) {
            runCatching {
                val root = JSONObject(raw)
                currentConversationId = root.optLong("current", 0L)
                val array = root.getJSONArray("items")
                for (i in 0 until array.length()) {
                    val item = array.getJSONObject(i)
                    val parsed = readMessages(item.optJSONArray("messages") ?: JSONArray())
                    conversations.add(ChatConversation(
                        item.optLong("id"), item.optString("title", "New chat"),
                        item.optLong("updatedAt"), parsed
                    ))
                    nextId = maxOf(nextId, (parsed.maxOfOrNull { it.id } ?: -1L) + 1L)
                }
                nextConversationId = (conversations.maxOfOrNull { it.id } ?: 0L) + 1L
                val selected = conversations.firstOrNull { it.id == currentConversationId }
                    ?: conversations.firstOrNull()
                if (selected != null) {
                    currentConversationId = selected.id
                    messages.addAll(selected.messages)
                }
            }.onFailure {
                conversations.clear()
                messages.clear()
                preferences?.edit()?.remove("conversations")?.apply()
            }
        } else {
            // Migrate the single-chat format created by earlier ENOL builds.
            val legacy = preferences?.getString("messages", null)
            if (!legacy.isNullOrBlank()) {
                runCatching {
                    messages.addAll(readMessages(JSONArray(legacy)))
                    currentConversationId = nextConversationId++
                    snapshotCurrent()
                    persist()
                    preferences?.edit()?.remove("messages")?.apply()
                }
            }
        }
    }

    private fun readMessages(array: JSONArray): List<ChatMessage> =
        (0 until array.length()).map { i ->
            val item = array.getJSONObject(i)
            ChatMessage(
                id = item.optLong("id", i.toLong()), text = item.optString("text"),
                fromUser = item.optBoolean("fromUser"), isError = item.optBoolean("isError"),
                offerSwitch = item.optBoolean("offerSwitch"), fromAi = item.optBoolean("fromAi"),
                history = item.optString("history", item.optString("text")),
                time = item.optLong("time", System.currentTimeMillis()),
                retryable = item.optBoolean("retryable"),
                note = if (item.isNull("note")) null else item.optString("note")
            )
        }

    private fun encodeMessages(list: List<ChatMessage>) = JSONArray().apply {
        list.forEach { m ->
            put(JSONObject().apply {
                put("id", m.id); put("text", m.text); put("fromUser", m.fromUser)
                put("isError", m.isError); put("offerSwitch", m.offerSwitch)
                put("fromAi", m.fromAi); put("history", m.history); put("time", m.time)
                put("retryable", m.retryable); put("note", m.note)
            })
        }
    }

    private fun snapshotCurrent() {
        if (currentConversationId == 0L && messages.isEmpty()) return
        val existing = conversations.indexOfFirst { it.id == currentConversationId }
        val firstUser = messages.firstOrNull { it.fromUser }?.text.orEmpty()
        val title = firstUser.replace("\\n", " ").take(36).ifBlank { "New chat" }
        val item = ChatConversation(currentConversationId, title,
            messages.lastOrNull()?.time ?: System.currentTimeMillis(), messages.toList())
        if (existing >= 0) conversations[existing] = item else conversations.add(0, item)
        conversations.sortByDescending { it.updatedAt }
        while (conversations.size > 50) conversations.removeAt(conversations.lastIndex)
    }

    fun persist() {
        snapshotCurrent()
        val root = JSONObject().put("current", currentConversationId).put("items", JSONArray().apply {
            conversations.forEach { c ->
                put(JSONObject().put("id", c.id).put("title", c.title)
                    .put("updatedAt", c.updatedAt).put("messages", encodeMessages(c.messages)))
            }
        })
        preferences?.edit()?.putString("conversations", root.toString())?.apply()
    }

    fun newConversation() {
        if (busy > 0) return
        snapshotCurrent()
        messages.clear()
        currentConversationId = nextConversationId++
        persist()
    }

    fun selectConversation(id: Long) {
        if (busy > 0 || id == currentConversationId) return
        snapshotCurrent()
        val selected = conversations.firstOrNull { it.id == id } ?: return
        messages.clear()
        messages.addAll(selected.messages)
        currentConversationId = id
        persist()
    }

    fun deleteConversation(id: Long) {
        if (busy > 0) return
        conversations.removeAll { it.id == id }
        if (id == currentConversationId) {
            messages.clear()
            currentConversationId = 0L
            if (conversations.isNotEmpty()) {
                val next = conversations.first()
                currentConversationId = next.id
                messages.addAll(next.messages)
            } else currentConversationId = nextConversationId++
        }
        persist()
    }

    fun clear() {
        messages.clear()
        if (currentConversationId == 0L) currentConversationId = nextConversationId++
        persist()
    }

    fun removeLast() {
        if (messages.isNotEmpty()) {
            messages.removeAt(messages.lastIndex)
            persist()
        }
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

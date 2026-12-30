package app.enol

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import kotlin.concurrent.thread

data class Answer(val text: String, val isError: Boolean = false, val acted: Boolean = false,
    val retryable: Boolean = false, val note: String? = null)

fun hasArabic(text: String) = text.any { it in '\u0600'..'\u06FF' }

private val emoji = Regex("[\\p{So}\\x{1F3FB}-\\x{1F3FF}\\x{FE0F}\\x{200D}]")

/** Removes emoji so they are not read aloud. */
fun stripEmoji(text: String) = text.replace(emoji, "")

/** One entry point for typed and spoken input: device commands first, then AI. Main thread only. */
class Assistant(context: Context) {
    private val context = context.applicationContext
    private val router = IntentRouter(this.context)
    private val config = Config(this.context)
    private val main = Handler(Looper.getMainLooper())
    private var lastInput = ""
    private var lastAt = 0L

    fun submit(input: String, onAnswer: (Answer) -> Unit = {}) {
        val text = input.trim()
        if (text.isEmpty()) return
        // A double tap must not run the same command twice.
        val now = SystemClock.elapsedRealtime()
        if (text == lastInput && now - lastAt < 1500) return
        lastInput = text
        lastAt = now

        ChatStore.user(text)
        ChatStore.feel(null)
        val arabic = hasArabic(text)
        Agent.task(text)?.let { task ->
            finish(Answer(Agent.start(context, task), acted = true), onAnswer)
            return
        }
        val command = CommandParser.parse(text)
        var outcome = router.run(command)
        if (outcome == null && command == Command.Unknown) outcome = router.openApp(text, exact = true)

        if (command == Command.Greeting) ChatStore.feel(Mood.COME)

        when {
            outcome != null -> finish(Answer(outcome.reply.text(arabic), acted = outcome.acted), onAnswer,
                history = canonical(command, text)?.let { "CMD: $it" })
            AiSettings.from(config).usable -> askAi(arabic, onAnswer)
            else -> finish(Answer(fallback(command, arabic)), onAnswer)
        }
    }

    /** Asks the AI again for its last reply. */
    fun regenerate(onAnswer: (Answer) -> Unit = {}) {
        if (ChatStore.busy > 0) return
        val last = ChatStore.messages.lastOrNull() ?: return
        if (last.fromUser || !(last.fromAi || last.retryable)) return
        val question = ChatStore.messages.lastOrNull { it.fromUser } ?: return
        ChatStore.messages.removeAt(ChatStore.messages.lastIndex)
        askAi(hasArabic(question.text), onAnswer)
    }

    private fun canonical(command: Command, text: String): String? = when (command) {
        Command.WhatsApp -> "open whatsapp"
        Command.YouTube -> "open youtube"
        is Command.SearchYouTube -> "search youtube for ${command.query}"
        is Command.Maps -> if (command.query.isEmpty()) "open maps" else "navigate to ${command.query}"
        is Command.Call -> "call ${command.target}"
        is Command.OpenApp -> "open ${command.name}"
        Command.Unknown -> "open $text" // a bare app name
        else -> null
    }

    private fun fallback(command: Command, arabic: Boolean): String = when (command) {
        is Command.OpenApp -> Reply("I couldn't find an app called \"${command.name}\".",
            "ما لقيت تطبيق اسمه \"${command.name}\". اكتب اسمه مثل ما هو تحت أيقونته.")
        Command.Greeting -> Reply("Hi! What should I open?", "أهلين! شو أفتح لك؟")
        else -> Reply("The API key is missing. Add it in Settings so I can answer questions.",
            "المفتاح ناقص. أضفه من الإعدادات عشان أقدر أجاوب على الأسئلة.")
    }.text(arabic)

    private fun finish(answer: Answer, onAnswer: (Answer) -> Unit, history: String? = null, fromAi: Boolean = false) {
        ChatStore.enol(answer.text, isError = answer.isError, fromAi = fromAi, history = history ?: answer.text,
            retryable = answer.retryable, note = answer.note)
        if (answer.isError) ChatStore.feel(Mood.SAD)
        onAnswer(answer)
    }

    private fun turns(): List<Turn> {
        val out = mutableListOf<Turn>()
        ChatStore.messages.filterNot { it.isError }.takeLast(12).forEach {
            if (out.isEmpty() && !it.fromUser) return@forEach
            val previous = out.lastOrNull()
            if (previous != null && previous.fromUser == it.fromUser)
                out[out.lastIndex] = Turn(it.fromUser, previous.text + "\n" + it.history)
            else out.add(Turn(it.fromUser, it.history))
        }
        return out
    }

    private fun askAi(arabic: Boolean, onAnswer: (Answer) -> Unit) {
        val settings = AiSettings.from(config)
        val system = systemPrompt(config.detailed)
        val history = turns()
        ChatStore.busy++
        thread {
            val result = runCatching { AiClient.complete(settings, system, history) {
                main.post { ChatStore.retrying = true }
            } }
            main.post {
                ChatStore.busy--
                ChatStore.retrying = false
                result.fold(
                    { reply ->
                        val note = reply.failed?.let {
                            explainAi(it, arabic) + if (arabic) "\nرد Gemini بدلًا عنه." else "\nGemini answered instead."
                        }
                        interpret(reply.text, arabic, note, onAnswer)
                    },
                    { finish(Answer(explainAi(it, arabic), isError = true, retryable = true), onAnswer) })
            }
        }
    }

    /** Runs "CMD:" lines. When an action runs, only the device's own confirmation is shown. */
    private fun interpret(raw: String, arabic: Boolean, note: String?, onAnswer: (Answer) -> Unit) {
        val tagged = readMood(raw)
        ChatStore.feel(tagged.mood)
        val lines = tagged.text.replace("**", "").lines()
        val commands = lines.map { it.trim() }.filter { it.startsWith("CMD:") }
            .map { it.removePrefix("CMD:").trim() }.distinct().take(3)
        val said = lines.filterNot { it.trim().startsWith("CMD:") }.joinToString("\n").trim()
        val outcomes = commands.mapNotNull { router.run(CommandParser.parse(it)) }
        when {
            outcomes.isNotEmpty() -> finish(
                Answer(outcomes.map { it.reply.text(arabic) }.distinct().joinToString("\n"),
                    acted = outcomes.any { it.acted }, retryable = note != null, note = note),
                onAnswer, history = commands.joinToString("\n") { "CMD: $it" })
            commands.isNotEmpty() -> finish(Answer(said.ifEmpty {
                Reply("I couldn't do that on this phone.", "ما قدرت أنفّذها على هذا الهاتف.").text(arabic)
            }, retryable = note != null, note = note), onAnswer, fromAi = true)
            else -> finish(Answer(said.ifEmpty { "…" }, retryable = note != null, note = note), onAnswer, fromAi = true)
        }
    }

    private fun systemPrompt(detailed: Boolean): String {
        val depth = if (detailed)
            "Explain in depth by default: give the direct answer first, then why, a concrete example and any " +
                "caveat that matters. Be short only for small talk or when the user asks for brevity."
        else "Keep replies brief."
        return "$SYSTEM\n$depth"
    }

    private companion object {
        const val SYSTEM = """You are Enol, a friendly assistant inside an Android app. Reply in the user's language and dialect (Arabic or English), in plain text without markdown or emoji.
If the latest user message asks for a phone action, output only the command line, with no other words, in exactly one of these forms:
CMD: open <app name>
CMD: search youtube for <query>
CMD: navigate to <place>
CMD: call <phone number>
CMD: save <text>
CMD: copy
Never say an action was done unless you output its CMD line. You cannot do anything else on the phone (no sending messages, alarms or settings changes); say so honestly.
End every reply that is not a command with one tag showing your tone: [mood:idle], [mood:laugh], [mood:sad], [mood:angry] or [mood:come]."""
    }
}

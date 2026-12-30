package app.enol

/** Faces of the floating character. */
enum class Mood { IDLE, COME, LAUGH, SAD, ANGRY, LISTENING, SPEAKING, THINKING }

// Also catches a tag the model left unclosed. "]" stays escaped: Android's regex engine is strict.
private val moodTag = Regex("\\[\\s*mood\\s*[:：=]\\s*([A-Za-z_]*)\\s*\\]?", RegexOption.IGNORE_CASE)

data class Tagged(val text: String, val mood: Mood?)

/** Removes every [mood:...] tag and reports the last one the app knows. */
fun readMood(raw: String): Tagged {
    val mood = moodTag.findAll(raw)
        .mapNotNull { tag -> Mood.entries.firstOrNull { it.name.equals(tag.groupValues[1], ignoreCase = true) } }
        .lastOrNull()
    val text = raw.replace(moodTag, "").replace(Regex("[ \\t]{2,}"), " ")
        .lines().joinToString("\n") { it.trim() }.trim()
    return Tagged(text, mood)
}

private const val SPOKEN_LIMIT = 800

/** What the voice should read: no tags, emoji or direction marks, cut at a sentence end. */
fun speakable(text: String): String {
    val clean = stripEmoji(readMood(text).text).replace(Regex("[\\u2066-\\u2069*#`]"), "").trim()
    if (clean.length <= SPOKEN_LIMIT) return clean
    val head = clean.take(SPOKEN_LIMIT)
    val end = head.indexOfLast { it in ".!?؟\n" }
    return if (end > SPOKEN_LIMIT / 3) head.take(end + 1) else head.substringBeforeLast(' ')
}

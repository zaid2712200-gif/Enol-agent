package app.enol

/** Pure Kotlin (no Android imports). Arabic and English are always matched together. */
sealed class Command {
    data object WhatsApp : Command()
    data object YouTube : Command()
    data class SearchYouTube(val query: String) : Command()
    data class Maps(val query: String) : Command()
    data class Call(val target: String) : Command()
    data class OpenApp(val name: String) : Command()
    data class Save(val text: String) : Command()
    data object Copy : Command()
    data object Help : Command()
    data object Greeting : Command()
    data object Unknown : Command()
}

object CommandParser {
    // Greetings, polite words and the assistant's name (including common mishearings).
    private val filler = Regex(
        "^(?:السلام عليكم|صباح الخير|مساء الخير|مرحبا|مرحبتين|هلا|هلو|[اأ]هلا|طيب|طب|[اأ]وكي?|" +
            "لو سمحتي?|من فضلك|ممكن|بدي [اإ]ياك|بدي ياك|بدي|[اأ]ريدك|[اأ]ريد|يا ريت|ياريت|رجاء|" +
            "[اأ]نك|[اأ]ن|يا|[اإأ]ينول|[اإ]يلون|[اأ]نول|enol|eon|hello|hey|hi|okay|ok|please|" +
            "can you|could you|i want you to|i want to)(?:[\\s,،]+|$)",
        RegexOption.IGNORE_CASE)
    private val trailing = Regex(
        "(?:[\\s,،]+(?:لو سمحتي?|من فضلك|بليز|please|يا [اإأ]ينول|enol))+$", RegexOption.IGNORE_CASE)

    private const val OPEN =
        "(?:open|launch|start|run|go to|اوبن|أوبن|[تاأإ]?(?:فتح|شغل)(?:ي|و)?(?:لي)?(?: لي)?|روح (?:على|ع))"
    private const val APP = "(?:(?:تطبيق|برنامج|لعبة|the) )?"
    private const val WHATSAPP =
        "(?:what'?s ?app|(?:ال)?وات(?:س|ز) ?[اأآ]?(?:ب|پ)?|(?:ال)?واتساب)"
    private const val YOUTUBE = "(?:you ?tube|(?:ال)?يوتيوب|(?:ال)?يوتوب)"
    private const val MAPS =
        "(?:(?:google )?maps?|(?:ال)?خرا[ئي]ط|(?:ال)?خريط[ةه]|(?:جوجل|قوقل|غوغل) مابس?)(?: (?:جوجل|قوقل|غوغل))?"
    private const val SEARCH = "(?:[تاأإ]?بحث(?:لي)?|دور(?:لي)?)"

    private fun match(pattern: String, text: String) =
        Regex("^(?:$pattern)$", RegexOption.IGNORE_CASE).find(text)

    private fun clean(input: String): String {
        var t = input
            .replace(Regex("[\\u064B-\\u0652\\u0640\\u200E\\u200F\\u2066-\\u2069]"), "") // tashkeel, marks
            .replace(Regex("\\s+"), " ")
            .trim().trimEnd('.', '?', '؟', '!', '،', ',').trim()
        while (true) {
            val next = t.replaceFirst(filler, "")
            if (next == t) break
            t = next
        }
        return t.replace(trailing, "")
    }

    fun parse(input: String): Command {
        val t = clean(input)
        if (t.isEmpty()) return if (input.isBlank()) Command.Unknown else Command.Greeting
        if (match("help|مساعد[ةه]|الأوامر|الاوامر|شو بتعرف(?: تعمل)?", t) != null) return Command.Help

        // YouTube search comes before "open YouTube".
        match("(?:search (?:on )?$YOUTUBE (?:for|about)|$YOUTUBE search|(?:$OPEN )?$YOUTUBE (?:and search for|و ?$SEARCH (?:عن|على))) (.+)", t)
            ?.let { return Command.SearchYouTube(it.groupValues[1]) }
        match("search (?:for )?(.+) (?:on|in) $YOUTUBE", t)
            ?.let { return Command.SearchYouTube(it.groupValues[1]) }
        match("$SEARCH (?:(?:في|على) |ب ?)(?:ال)?يوتيوب (?:عن|على) (.+)", t)
            ?.let { return Command.SearchYouTube(it.groupValues[1]) }
        match("$SEARCH (?:عن|على) (.+) (?:(?:في|على) |ب ?)(?:ال)?يوتيوب", t)
            ?.let { return Command.SearchYouTube(it.groupValues[1]) }

        if (match("(?:$OPEN )?$APP$WHATSAPP(?: app)?", t) != null) return Command.WhatsApp
        if (match("(?:$OPEN )?$APP$YOUTUBE(?: app)?", t) != null) return Command.YouTube

        match("(?:navigate to|take me to|directions to|(?:خذني|وديني) (?:[إا]لى|على|ع)) (.+)", t)
            ?.let { return Command.Maps(it.groupValues[1]) }
        if (match("(?:$OPEN )?$APP$MAPS(?: app)?", t) != null) return Command.Maps("")

        match("(?:call|dial|رن(?:لي)? على|[تاأإ]تصل(?:ي)?(?: (?:على|مع|في))?)(?: ?ب(?=[ ]?[+0-9٠-٩])|(?= |$)) *(.*)", t)
            ?.let { return Command.Call(it.groupValues[1].trim()) }

        match("(?:save(?: prompt)?|[اأإ]حفظ(?: (?:الأمر|الامر|البرومبت|النص))?) (.+)", t)
            ?.let { return Command.Save(it.groupValues[1]) }
        if (match("copy(?: last)?(?: prompt)?|[اأإ]نسخ(?: (?:الأمر|الامر|البرومبت|النص))?", t) != null)
            return Command.Copy

        match("$OPEN $APP(.+?)(?: app)?", t)?.let { return Command.OpenApp(it.groupValues[1]) }
        return Command.Unknown
    }

    /** Keeps ASCII digits from any digit script, plus a leading '+'. */
    fun phoneNumber(raw: String): String =
        raw.mapNotNull { if (it == '+') "+" else it.digitToIntOrNull()?.toString() }.joinToString("")
}

/** Matches a spoken or typed app name against installed app labels. */
object AppMatcher {
    // Arabic spoken names -> names an app label may use.
    private val aliases = mapOf(
        "ديسكورد" to "discord", "دسكورد" to "discord", "تيكتوك" to "tiktok", "انستغرام" to "instagram",
        "انستقرام" to "instagram", "انستجرام" to "instagram", "انستا" to "instagram",
        "سنابشات" to "snapchat", "سناب" to "snapchat", "تلجرام" to "telegram", "تيليجرام" to "telegram",
        "تليغرام" to "telegram", "تلغرام" to "telegram", "فيسبوك" to "facebook", "فيس" to "facebook",
        "ماسنجر" to "messenger", "تويتر" to "x", "كروم" to "chrome", "جيميل" to "gmail",
        "سبوتيفاي" to "spotify", "نتفلكس" to "netflix", "نتفليكس" to "netflix", "شاهد" to "shahid",
        "ببجي" to "pubgmobile", "روبلوكس" to "roblox", "كاميرا" to "camera", "اعدادات" to "settings",
        "حاسبه" to "calculator", "ساعه" to "clock", "استوديو" to "gallery", "صور" to "photos",
        "متجر" to "playstore", "سوقبلاي" to "playstore", "بلايستور" to "playstore",
        "تشاتجيبيتي" to "chatgpt", "شاتجيبيتي" to "chatgpt", "كلود" to "claude", "جيميني" to "gemini")

    fun normalize(s: String): String = s.lowercase()
        .replace(Regex("[أإآ]"), "ا").replace('ة', 'ه').replace('ى', 'ي')
        .filter { it.isLetterOrDigit() }

    fun candidates(query: String): List<String> {
        val q = normalize(query)
        val bare = if (q.startsWith("ال") && q.length > 4) q.drop(2) else q
        return listOfNotNull(q, bare, aliases[q], aliases[bare]).filter { it.isNotEmpty() }.distinct()
    }

    /** Index of the best label, or -1. With [exact] only full-name matches count. */
    fun best(query: String, labels: List<String>, exact: Boolean = false): Int {
        val wanted = candidates(query)
        val names = labels.map { label ->
            val n = normalize(label)
            if (n.startsWith("ال") && n.length > 4) listOf(n, n.drop(2)) else listOf(n)
        }
        fun find(test: (String, String) -> Boolean) =
            names.indexOfFirst { forms -> forms.any { n -> wanted.any { test(n, it) } } }
        val full = find { n, q -> n == q }
        if (full >= 0 || exact) return full
        val start = find { n, q -> q.length >= 3 && n.startsWith(q) }
        return if (start >= 0) start else find { n, q -> q.length >= 4 && n.contains(q) }
    }
}

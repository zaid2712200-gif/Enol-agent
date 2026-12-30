package app.enol

import androidx.compose.material3.SwitchDefaults
import androidx.compose.ui.graphics.Color
import android.os.Handler
import android.os.Looper
import android.util.Patterns
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.concurrent.thread

data class PermissionItem(val label: String, val done: Boolean, val open: () -> Unit)

private data class Status(val text: String, val ok: Boolean?)

@Composable
fun SettingsPanel(
    config: Config,
    arabic: Boolean,
    voiceArabic: Boolean,
    onUiLanguage: (Boolean) -> Unit,
    onVoiceLanguage: (Boolean) -> Unit,
    permissions: List<PermissionItem>,
    onBubbleChanged: () -> Unit,
    onToggleBubble: () -> Unit,
    onShare: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.verticalScroll(rememberScrollState()).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        EmailCard(config, arabic)
        ChatHistoryCard(arabic)
        AiCard(config, arabic)
        VoiceCard(config, arabic)
        BubbleCard(config, arabic, onBubbleChanged, onToggleBubble)
        LookCard(config, arabic)

        Card(if (arabic) "اللغة" else "Language") {
            Label(if (arabic) "لغة الواجهة" else "App language")
            Choice(listOf("العربية" to arabic, "English" to !arabic)) { onUiLanguage(it == 0) }
            Label(if (arabic) "لغة المايك (اللي بتحكي فيها)" else "Microphone language")
            Choice(listOf("العربية" to voiceArabic, "English" to !voiceArabic)) { onVoiceLanguage(it == 0) }
        }

        Card(if (arabic) "الصلاحيات" else "Permissions") {
            permissions.forEach { item ->
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                    .clickable(onClick = item.open).padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(item.label, Modifier.weight(1f), fontSize = 14.sp)
                    if (item.done) GlyphIcon(Glyph.CHECK, Modifier.size(14.dp), Good, "OK")
                    else Text(if (arabic) "فعّل" else "Allow", color = Sky, fontSize = 15.sp)
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill(if (arabic) "مشاركة التطبيق" else "Share app", glyph = Glyph.SHARE, onClick = onShare)
            Pill(if (arabic) "مسح المحادثة" else "Clear chat") { ChatStore.clear() }
        }
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), fontSize = 14.sp)
        Switch(checked = checked, onCheckedChange = onChange, colors = SwitchDefaults.colors(
            checkedThumbColor = Color.White, checkedTrackColor = Blue,
            uncheckedThumbColor = Soft, uncheckedTrackColor = Raised, uncheckedBorderColor = Hair))
    }
}

@Composable
private fun EmailCard(config: Config, arabic: Boolean) {
    fun t(ar: String, en: String) = if (arabic) ar else en
    var draft by remember { mutableStateOf(Look.email) }
    val valid = draft.isEmpty() || Patterns.EMAIL_ADDRESS.matcher(draft).matches()
    Card(t("البريد الإلكتروني", "Email")) {
        Field(draft, { draft = it.trim() }, "name@example.com", Modifier.fillMaxWidth(),
            secret = !Look.showEmail && draft == Look.email && draft.isNotEmpty(), singleLine = true)
        if (!valid) Text(t("صيغة البريد غير صحيحة", "That doesn't look like an email"), color = Bad, fontSize = 12.sp)
        if (draft != Look.email && valid) Pill(t("حفظ", "Save"), active = true, glyph = Glyph.CHECK) {
            config.email = draft
            Look.email = draft
        }
        else if (draft.isNotEmpty() && draft == Look.email) Text(t("محفوظ على هذا الهاتف", "Saved on this phone"),
            color = Good, fontSize = 12.sp)
        SwitchRow(t("إظهار البريد", "Show email"), Look.showEmail) { config.showEmail = it; Look.showEmail = it }
    }
}

@Composable
private fun VoiceCard(config: Config, arabic: Boolean) {
    fun t(ar: String, en: String) = if (arabic) ar else en
    val context = LocalContext.current
    var key by remember { mutableStateOf(config.storedElevenKey) }
    var voice by remember { mutableStateOf(config.elevenVoice) }
    var cloud by remember { mutableStateOf(config.cloudVoice) }
    var problem by remember { mutableStateOf<String?>(null) }
    val speaker = remember { Speaker(context, onStart = {}, onDone = {}, onProblem = { problem = it }) }
    DisposableEffect(speaker) { onDispose { speaker.release() } }
    Card(t("الصوت", "Voice")) {
        SwitchRow(t("صوت ElevenLabs", "ElevenLabs voice"), cloud) { cloud = it; config.cloudVoice = it }
        if (cloud) {
            Field(key, { key = config.cleanKey(it); config.storedElevenKey = key; problem = null },
                if (config.elevenKey.isNotBlank() && key.isBlank()) t("مفتاح مدمج بالنسخة", "Built-in key in use")
                else t("مفتاح ElevenLabs", "ElevenLabs key"),
                Modifier.fillMaxWidth(), secret = true, singleLine = true)
            Label("Voice ID")
            Field(voice, { voice = it.trim(); config.elevenVoice = voice }, "voice id",
                Modifier.fillMaxWidth(), singleLine = true)
        }
        Pill(t("جرّب الصوت", "Test voice"), active = true) {
            problem = null
            speaker.speak(t("أهلًا، أنا إينول.", "Hi, I am Enol."))
        }
        problem?.let { Text(it, color = Bad, fontSize = 13.sp) }
        Text(t("بدون مفتاح، أو عند أي خطأ، يُستخدم صوت الهاتف. النص المنطوق يُرسل لـ ElevenLabs.",
            "Without a key, or on any error, the phone voice is used. Spoken text is sent to ElevenLabs."),
            color = Soft, fontSize = 12.sp)
    }
}

@Composable
private fun BubbleCard(config: Config, arabic: Boolean, onChanged: () -> Unit, onToggle: () -> Unit) {
    fun t(ar: String, en: String) = if (arabic) ar else en
    var enabled by remember { mutableStateOf(config.bubbleEnabled) }
    var wake by remember { mutableStateOf(config.wakeWord) }
    // The notification's Stop button can turn the wake phrase off behind our back.
    LifecycleResumeEffect(Unit) {
        wake = config.wakeWord
        onPauseOrDispose { }
    }
    Card(t("الشخصية العائمة", "Floating character")) {
        SwitchRow(t("تفعيل الشخصية (إيقافها يوفّر البطارية)", "Enable (turn off to save battery)"), enabled) {
            enabled = it
            config.bubbleEnabled = it
            if (!it) wake = false
            onChanged()
        }
        if (enabled) {
            Pill(if (OverlayService.running) t("أخفِ الفقاعة", "Hide bubble") else t("أظهر الفقاعة", "Show bubble"),
                active = OverlayService.running) {
                onToggle()
                wake = config.wakeWord
            }
            SwitchRow(t("النداء بـ \"Enol come\"", "Wake with \"Enol come\""), wake) {
                config.wakeWord = it
                onChanged()
                wake = config.wakeWord
            }
            Text(t("مطفأ افتراضيًا. عند تشغيله يبقى المايك فاتحًا مع إشعار ظاهر والشاشة شغالة، " +
                "ويستهلك بطارية، وبعض الهواتف تصدر صوتًا مع كل جلسة استماع.",
                "Off by default. When on, the mic stays open while the screen is on, with a visible notification. " +
                    "It uses battery and some phones beep on each listening session."), color = Soft, fontSize = 12.sp)
        }
    }
}

@Composable
private fun AiCard(config: Config, arabic: Boolean) {
    fun t(ar: String, en: String) = if (arabic) ar else en
    var provider by remember { mutableStateOf(config.provider) }
    var key by remember { mutableStateOf(config.storedKey(config.provider)) }
    var model by remember { mutableStateOf(config.model()) }
    var base by remember { mutableStateOf(config.baseUrl) }
    var backup by remember { mutableStateOf(config.fallback()) }
    var show by remember { mutableStateOf(false) }
    var custom by remember { mutableStateOf(false) }
    var loaded by remember { mutableStateOf(emptyList<String>()) }
    var status by remember { mutableStateOf<Status?>(null) }
    var working by remember { mutableStateOf(false) }

    // Everything is saved as it changes, so there is no Save button to forget.
    fun store() = config.save(provider, key, model)

    fun <T> background(task: (AiSettings) -> T, done: (T) -> String) {
        if (working) return
        store()
        working = true
        status = Status(t("عم بفحص…", "Checking…"), null)
        // No Gemini fallback here: the test must report this provider's own error.
        val settings = AiSettings(provider, config.key(provider), model.trim(), base.trim(), backup)
        thread {
            val result = runCatching { task(settings) }
            Handler(Looper.getMainLooper()).post {
                working = false
                status = result.fold({ Status(done(it), true) }, { Status(explainAi(it, arabic), false) })
            }
        }
    }

    Card(t("العقل الذكي", "AI Brain")) {
        Choice(Provider.entries.map { it.label to (it == provider) }) {
            provider = Provider.entries[it]
            config.provider = provider
            key = config.storedKey(provider)
            model = config.model(provider)
            backup = config.fallback(provider)
            loaded = emptyList()
            status = null
        }

        Label(t("مفتاح API", "API key"))
        Field(key, { key = config.cleanKey(it); store(); status = null },
            if (key.isBlank() && config.hasBuiltInKey(provider)) t("مفتاح مدمج بالنسخة", "Built-in key in use")
            else t("الصق المفتاح هنا", "Paste your key"), Modifier.fillMaxWidth(), secret = !show, singleLine = true)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill(if (show) t("إخفاء", "Hide") else t("إظهار", "Show")) { show = !show }
            Pill(t("حذف", "Delete")) { key = ""; store(); status = null }
        }

        if (provider == Provider.OPENAI) {
            Label(t("رابط الخدمة", "Base URL"))
            Field(base, { base = it; config.baseUrl = it }, "https://…/v1", Modifier.fillMaxWidth(), singleLine = true)
        }

        Label(t("الموديل", "Model"))
        val options = (loaded.ifEmpty { provider.models } + model).filter { it.isNotBlank() }.distinct()
        Column(Modifier.fillMaxWidth().animateContentSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            options.take(30).forEach { name ->
                Row(Modifier.fillMaxWidth().glass(16.dp, Raised)
                    .clickable { model = name; store(); status = null }
                    .padding(14.dp, 11.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("\u2066$name\u2069", Modifier.weight(1f), fontSize = 14.sp,
                        color = if (name == model) Ink else Soft)
                    if (name == model) GlyphIcon(Glyph.CHECK, Modifier.size(14.dp), Sky, "Selected")
                }
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill(t("جلب الموديلات", "Load models")) {
                background({ AiClient.models(it) }) { list ->
                    // Keep chat models at the top of long lists.
                    loaded = list.sortedByDescending { it.contains("flash") || it.contains("claude") || it.startsWith("gpt") }
                    t("لقيت ${list.size} موديل", "Found ${list.size} models")
                }
            }
            Pill(t("اسم يدوي", "Custom name")) { custom = !custom }
        }
        if (custom) Field(model, { model = it; store() }, "model-id", Modifier.fillMaxWidth(), singleLine = true)

        Label(t("موديل احتياطي لما الخادم يكون مشغول 503 (اختياري)",
            "Fallback model when the server is busy, 503 (optional)"))
        val spares = (options.take(30) + backup).filter { it.isNotBlank() && it != model }.distinct()
        fun pick(name: String) {
            backup = name
            config.saveFallback(provider, name)
        }
        Choice(listOf(t("بدون", "None") to backup.isBlank()) + spares.map { "\u2066$it\u2069" to (it == backup) }) {
            pick(if (it == 0) "" else spares[it - 1])
        }

        Pill(t("اختبار الاتصال", "Test connection"), active = true) {
            background({ AiClient.complete(it, "Answer with one word.", listOf(Turn(true, "Say OK"))) }) {
                t("الاتصال شغال", "Connection works")
            }
        }
        status?.let {
            Text(it.text, fontSize = 13.sp, color = if (it.ok == null) Soft else if (it.ok == true) Good else Bad)
        }
        if (provider != Provider.GEMINI) Text(
            if (config.key(Provider.GEMINI).isNotBlank()) t("Gemini جاهز كاحتياطي.", "Gemini is ready as fallback.")
            else t("أضف مفتاح Gemini ليصير احتياطيًا.", "Add a Gemini key to use it as fallback."),
            color = Soft, fontSize = 12.sp)
        var detailed by remember { mutableStateOf(config.detailed) }
        SwitchRow(t("شرح معمّق", "In-depth explanations"), detailed) { detailed = it; config.detailed = it }
        Text(t("المفتاح يبقى على هاتفك. رسائل الدردشة تُرسل للمزود اللي تختاره.",
            "The key stays on this phone. Chat messages go to the provider you pick."), color = Soft, fontSize = 12.sp)
    }
}

@Composable
private fun ChatHistoryCard(arabic: Boolean) {
    fun t(ar: String, en: String) = if (arabic) ar else en
    var refresh by remember { mutableIntStateOf(0) }
    Card(t("المحادثات", "Chats")) {
        Pill(t("محادثة جديدة +", "+ New chat"), active = true) {
            ChatStore.newConversation()
            refresh++
        }
        val chats = remember(refresh) { ChatStore.conversations.toList() }
        if (chats.isEmpty()) {
            Text(t("ما في محادثات محفوظة لسه.", "No saved conversations yet."), color = Soft, fontSize = 13.sp)
        } else {
            chats.forEach { chat ->
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                    .clickable { ChatStore.selectConversation(chat.id); refresh++ }
                    .padding(horizontal = 10.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(chat.title, fontSize = 14.sp,
                            color = if (chat.id == ChatStore.currentConversationId) Sky else Ink,
                            fontWeight = if (chat.id == ChatStore.currentConversationId) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1)
                        Text(chat.messages.size.toString() + " " + t("رسالة", "messages"), color = Soft, fontSize = 11.sp)
                    }
                    Text(t("حذف", "Delete"), color = Bad, fontSize = 12.sp,
                        modifier = Modifier.clickable { ChatStore.deleteConversation(chat.id); refresh++ }.padding(8.dp))
                }
            }
        }
    }
}
@Composable
private fun LookCard(config: Config, arabic: Boolean) {
    fun t(ar: String, en: String) = if (arabic) ar else en
    val moods = Mood.entries
    var preview by remember { mutableStateOf(Mood.IDLE) }
    Card(t("المظهر والحركة", "Appearance & Motion")) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Character(preview, Modifier.size(150.dp))
        }
        Choice(moods.map { it.name.lowercase().replaceFirstChar(Char::uppercase) to (it == preview) }) {
            preview = moods[it]
        }
        SwitchRow(t("الحركة (أوقفها لتوفير البطارية)", "Motion (off saves battery)"), Look.motion) {
            config.motion = it
            Look.motion = it
        }
        if (Look.saver) Text(t("توفير الطاقة مفعّل بالهاتف: الحركة متوقفة.", "Battery saver is on: motion is paused."),
            color = Soft, fontSize = 12.sp)
    }
}

@Composable
private fun Card(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().glass(24.dp).padding(16.dp).animateContentSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title, fontWeight = FontWeight.Bold, fontSize = 17.sp)
        content()
    }
}

@Composable
private fun Label(text: String) = Text(text, color = Soft, fontSize = 13.sp)

@Composable
private fun Choice(items: List<Pair<String, Boolean>>, onPick: (Int) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items.forEachIndexed { index, (label, active) -> Pill(label, active) { onPick(index) } }
    }
}

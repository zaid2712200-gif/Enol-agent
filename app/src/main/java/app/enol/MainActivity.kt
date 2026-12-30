package app.enol

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.ui.graphics.TransformOrigin
import android.Manifest.permission.POST_NOTIFICATIONS
import android.Manifest.permission.RECORD_AUDIO
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import android.media.AudioManager
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.VideoView
import androidx.lifecycle.compose.LifecycleResumeEffect

private enum class Page { CHAT, SETTINGS }

class MainActivity : ComponentActivity() {
    private var voiceState by mutableStateOf(VoiceState.IDLE)
    private lateinit var voice: VoiceEngine
    private lateinit var assistant: Assistant
    private lateinit var config: Config

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val bars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
        ChatStore.initialize(this)
        config = Config(this)
        Look.load(config)
        voice = VoiceEngine(this, onState = { voiceState = it })
        assistant = Assistant(this)
        val coldStart = savedInstanceState == null
        setContent {
            var intro by remember { mutableStateOf(coldStart && Look.motion) }
            if (intro) Intro { intro = false } else Screen()
        }
    }

    override fun onStop() {
        if (voiceState == VoiceState.LISTENING) voice.stop()
        super.onStop()
    }

    override fun onDestroy() {
        voice.release()
        super.onDestroy()
    }

    private fun micGranted() = checkSelfPermission(RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    @Composable
    private fun Screen() {
        var arabic by remember { mutableStateOf(config.uiArabic) }
        var voiceArabic by remember { mutableStateOf(config.voiceArabic) }
        var mic by remember { mutableStateOf(micGranted()) }
        var overlay by remember { mutableStateOf(Settings.canDrawOverlays(this)) }
        var page by rememberSaveable { mutableStateOf(Page.CHAT) }
        var listenAfterGrant by remember { mutableStateOf(false) }
        fun t(ar: String, en: String) = if (arabic) ar else en

        LifecycleResumeEffect(Unit) {
            Look.readBattery(this@MainActivity)
            mic = micGranted()
            overlay = Settings.canDrawOverlays(this@MainActivity)
            voiceArabic = config.voiceArabic // the bubble may have changed it
            onPauseOrDispose { }
        }
        val request = rememberLauncherForActivityResult(
            ActivityResultContracts.RequestMultiplePermissions()) {
            mic = micGranted()
            if (listenAfterGrant && mic) voice.listen()
            listenAfterGrant = false
        }
        fun askPermissions() = request.launch(
            if (Build.VERSION.SDK_INT >= 33) arrayOf(RECORD_AUDIO, POST_NOTIFICATIONS)
            else arrayOf(RECORD_AUDIO))
        fun appSettings() = startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:$packageName")))
        fun askOverlay() = startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:$packageName")))
        fun setVoice(value: Boolean) {
            config.voiceArabic = value
            voiceArabic = value
        }
        fun tapMic() {
            if (mic) voice.toggle() else { listenAfterGrant = true; askPermissions() }
        }
        fun toggleBubble() {
            val service = Intent(this, OverlayService::class.java)
            when {
                OverlayService.running -> { config.wakeWord = false; stopService(service) }
                // Started from a visible Activity, as a microphone service requires.
                config.bubbleEnabled && mic && overlay -> startForegroundService(service)
                !mic -> askPermissions()
                !overlay -> askOverlay()
            }
        }
        /** Applies the bubble and wake switches to the service right away. */
        fun applyBubble() {
            val service = Intent(this, OverlayService::class.java)
            when {
                !config.bubbleEnabled -> { config.wakeWord = false; stopService(service) }
                config.wakeWord && !(mic && overlay) -> {
                    config.wakeWord = false
                    if (!mic) askPermissions() else askOverlay()
                }
                config.wakeWord || OverlayService.running -> startForegroundService(service)
            }
        }
        val state = if (voiceState == VoiceState.IDLE && ChatStore.busy > 0) VoiceState.THINKING else voiceState

        EnolTheme(arabic) {
            BackHandler(enabled = page == Page.SETTINGS) { page = Page.CHAT }
            AnimatedContent(targetState = page, label = "screen",
                modifier = Modifier.fillMaxSize().background(Night).safeDrawingPadding(),
                transitionSpec = {
                    if (!Look.animate) EnterTransition.None togetherWith ExitTransition.None
                    else {
                        // Deeper pages come in from the end side, which is the left in Arabic.
                        val side = (if (targetState > initialState) 1 else -1) * (if (arabic) -1 else 1)
                        (slideInHorizontally(tween(320, easing = FastOutSlowInEasing)) { side * it / 3 } +
                            fadeIn(tween(260))) togetherWith
                            (slideOutHorizontally(tween(320, easing = FastOutSlowInEasing)) { -side * it / 3 } +
                                fadeOut(tween(180)))
                    }
                }) { shown ->
                Column(Modifier.fillMaxSize()) {
                    when (shown) {
                        Page.CHAT -> {
                            ChatHeader(arabic) { page = Page.SETTINGS }
                            Chat(state, arabic, onMic = { tapMic() }, onSwitch = {
                                setVoice(!voiceArabic)
                                if (mic) voice.listen()
                            })
                        }
                        Page.SETTINGS -> {
                            Header(t("الإعدادات", "Settings")) { page = Page.CHAT }
                            SettingsPanel(config, arabic, voiceArabic,
                                onUiLanguage = { config.uiArabic = it; arabic = it },
                                onVoiceLanguage = { setVoice(it) },
                                permissions = listOf(
                                    PermissionItem(t("المايك والإشعارات", "Microphone & notifications"), mic) {
                                        if (mic) appSettings() else askPermissions()
                                    },
                                    PermissionItem(t("الظهور فوق التطبيقات", "Display over other apps"), overlay) { askOverlay() },
                                    PermissionItem(t("إعدادات التطبيق (البطارية / النوافذ المنبثقة)",
                                        "App settings (battery / pop-ups)"), false) { appSettings() }),
                                onBubbleChanged = { applyBubble() },
                                onToggleBubble = { toggleBubble() },
                                onShare = { shareApp(this@MainActivity, arabic) },
                                modifier = Modifier.weight(1f).fillMaxWidth())
                        }
                    }
                }
            }
        }
    }

    /** Name, orb and the settings button. */
    @Composable
    private fun ChatHeader(arabic: Boolean, onSettings: () -> Unit) {
        // Keep the home screen quiet: settings stays available but never competes with the orb.
        Box(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 14.dp)) {
            Box(Modifier.align(Alignment.CenterEnd)) {
                LineIcon(Glyph.GEAR, if (arabic) "الإعدادات" else "Settings", onSettings)
            }
        }
    }

    /** Back arrow, centered title and a divider. */
    @Composable
    private fun Header(title: String, onBack: () -> Unit) {
        Box(Modifier.fillMaxWidth().padding(8.dp, 8.dp)) {
            Box(Modifier.align(AbsoluteAlignment.CenterLeft)) {
                LineIcon(Glyph.BACK, "Back", onBack)
            }
            Text(title, Modifier.align(Alignment.Center), fontWeight = FontWeight.Bold, fontSize = 24.sp)
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Hair))
    }

    /** The name animation, once per launch; a tap skips it. */
    @Composable
    private fun Intro(onDone: () -> Unit) {
        AndroidView(
            factory = { context ->
                FrameLayout(context).apply {
                    setBackgroundColor(android.graphics.Color.BLACK)
                    val video = VideoView(context).apply {
                        setAudioFocusRequest(AudioManager.AUDIOFOCUS_NONE) // never pauses the user's music
                        setVideoURI(Uri.parse("android.resource://${context.packageName}/${R.raw.enol_intro}"))
                        setOnCompletionListener { onDone() }
                        setOnErrorListener { _, _, _ -> onDone(); true }
                        start()
                    }
                    addView(video, FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
                    setOnClickListener { onDone() }
                }
            },
            modifier = Modifier.fillMaxSize())
    }

    @Composable
    private fun Chat(state: VoiceState, arabic: Boolean, onMic: () -> Unit, onSwitch: () -> Unit) {
        var input by remember { mutableStateOf("") }
        fun t(ar: String, en: String) = if (arabic) ar else en
        fun send(text: String) = assistant.submit(text)

        Column(Modifier.fillMaxSize()) {
            val active = state != VoiceState.IDLE
            Box(Modifier.weight(1f).fillMaxWidth()) {
                Messages(arabic, Modifier.fillMaxSize(), onSwitch,
                    onRegenerate = { assistant.regenerate() }, onMic = onMic)
                // A new chat greets with the big orb; it hands over to the voice stage.
                androidx.compose.animation.AnimatedVisibility(
                    visible = ChatStore.messages.isEmpty() && !active,
                    modifier = Modifier.fillMaxSize(),
                    enter = if (Look.animate) fadeIn() + scaleIn(initialScale = .8f) else EnterTransition.None,
                    exit = if (Look.animate) fadeOut() + scaleOut(targetScale = .6f) else ExitTransition.None) {
                    Column(
                        Modifier.fillMaxSize().padding(horizontal = 22.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        HeroOrb(Modifier.size(250.dp))
                        Spacer(Modifier.height(26.dp))
                        Text(
                            t("أهلًا، أنا إينول", "Hello, I'm Enol"),
                            color = Soft, fontSize = 16.sp, fontWeight = FontWeight.Normal
                        )
                        Spacer(Modifier.height(14.dp))
                        Text(
                            t("كيف أقدر أساعدك اليوم؟", "How can I help you today?"),
                            color = Ink, fontSize = 29.sp, lineHeight = 37.sp,
                            fontWeight = FontWeight.SemiBold, textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
                    }
                }
            }

            AnimatedVisibility(visible = active,
                enter = if (Look.animate) fadeIn(tween(250)) +
                    expandVertically(spring(dampingRatio = .75f, stiffness = Spring.StiffnessMediumLow))
                else EnterTransition.None,
                exit = if (Look.animate) fadeOut(tween(200)) + shrinkVertically(tween(300))
                else ExitTransition.None) {
                VoiceStage(state, Modifier.fillMaxWidth().height(230.dp))
            }

            val direction = LocalLayoutDirection.current
            // One calm glass composer, with the voice action integrated into the pill.
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                Box(
                    Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 14.dp)
                        .height(66.dp)
                        .clip(RoundedCornerShape(36.dp))
                        .background(Brush.verticalGradient(listOf(Color(0xFF071A36), Color(0xFF0B3264), Color(0xFF164B8D))))
                        .border(1.dp, Color(0xFF6BB8FF).copy(alpha = .62f), RoundedCornerShape(36.dp))
                ) {
                    Field(
                        input, { input = it }, t("اسأل أي شيء...", "Ask anything..."),
                        Modifier.fillMaxSize().padding(end = 54.dp),
                        singleLine = true,
                        onSend = { if (input.isNotBlank()) { send(input); input = "" } },
                        trailing = {
                            AnimatedContent(targetState = input.isBlank(), label = "composer-action") { empty ->
                                if (empty) Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                                    Canvas(Modifier.size(26.dp).clickable(onClick = onMic)) {
                                        val bars = 7
                                        val step = size.width / bars
                                        for (i in 0 until bars) {
                                            val h = size.height * listOf(.35f,.65f,.9f,.55f,1f,.62f,.34f)[i]
                                            drawLine(Color.White, Offset(step * (i + .5f), (size.height-h)/2),
                                                Offset(step * (i + .5f), (size.height+h)/2), step * .13f, StrokeCap.Round)
                                        }
                                    }
                                } else Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                                    RoundButton("Send", size = 38.dp, draw = { sendIcon() }) { send(input); input = "" }
                                }
                            }
                        }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Messages(
    arabic: Boolean, modifier: Modifier,
    onSwitch: () -> Unit, onRegenerate: () -> Unit, onMic: () -> Unit,
) {
    val list = rememberLazyListState()
    val messages = ChatStore.messages
    val keyboard = WindowInsets.isImeVisible
    // Also re-run when the keyboard opens, so the last message stays above the input.
    LaunchedEffect(messages.lastOrNull()?.id, ChatStore.busy, keyboard) {
        if (messages.isNotEmpty()) {
            val target = messages.size - 1 + if (ChatStore.busy > 0) 1 else 0
            if (Look.animate) list.animateScrollToItem(target) else list.scrollToItem(target)
        }
    }
    // Keep the last message visible while the voice stage opens and shrinks the list.
    LaunchedEffect(list) {
        snapshotFlow { list.layoutInfo.viewportSize.height }.collect {
            val end = list.layoutInfo.totalItemsCount - 1
            if (end >= 0) list.scrollToItem(end)
        }
    }
    LazyColumn(modifier, list, contentPadding = PaddingValues(14.dp, 10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        items(messages, key = { it.id }) {
            MessageRow(it, arabic, last = it.id == messages.lastOrNull()?.id, onSwitch, onRegenerate, onMic)
        }
        if (ChatStore.busy > 0) item {
            Row(Modifier.fillMaxWidth(), Arrangement.Absolute.Left, Alignment.CenterVertically) {
                OrbStill(Modifier.size(32.dp))
                Spacer(Modifier.width(8.dp))
                TypingDots()
                if (ChatStore.retrying) {
                    Spacer(Modifier.width(8.dp))
                    Text(if (arabic) "بعيد المحاولة…" else "Retrying…", color = Soft, fontSize = 13.sp)
                }
            }
        }
    }
}

@Composable
private fun MessageRow(
    message: ChatMessage, arabic: Boolean, last: Boolean,
    onSwitch: () -> Unit, onRegenerate: () -> Unit, onMic: () -> Unit,
) {
    val context = LocalContext.current
    val mine = message.fromUser
    val shape = RoundedCornerShape(20.dp)
    val direction = LocalLayoutDirection.current
    // Only new messages slide in; scrolling back doesn't replay it.
    val appear = remember(message.id) {
        Animatable(if (Look.animate && System.currentTimeMillis() - message.time < 800) 0f else 1f)
    }
    LaunchedEffect(message.id) {
        appear.animateTo(1f, spring(dampingRatio = .7f, stiffness = Spring.StiffnessMediumLow))
    }
    // Sides are fixed: you on the right, Enol on the left.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
    Row(Modifier.fillMaxWidth().graphicsLayer {
        val v = appear.value
        alpha = v.coerceIn(0f, 1f)
        translationY = (1f - v) * 60f
        scaleX = .86f + .14f * v
        scaleY = .86f + .14f * v
        // Grow from the side the bubble sits on.
        transformOrigin = TransformOrigin(if (mine) 1f else 0f, 1f)
    }, if (mine) Arrangement.End else Arrangement.Start, Alignment.Top) {
        if (!mine) {
            OrbStill(Modifier.size(32.dp))
            Spacer(Modifier.width(10.dp))
        }
        CompositionLocalProvider(LocalLayoutDirection provides direction) {
        Column(Modifier.widthIn(max = 290.dp)) {
            SelectionContainer {
                // Your words sit in a blue bubble; Enol's are plain text.
                Text(ltrNumbers(message.text), fontSize = 17.sp, lineHeight = 26.sp,
                    style = TextStyle(textDirection = TextDirection.Content),
                    modifier = when {
                        mine -> Modifier.clip(shape).background(Blue).padding(16.dp, 11.dp)
                        message.isError -> Modifier.border(1.dp, Bad.copy(alpha = .55f), shape).padding(14.dp, 10.dp)
                        else -> Modifier.padding(vertical = 3.dp)
                    })
            }
            message.note?.let {
                Text(it, color = Bad, fontSize = 12.sp, modifier = Modifier.padding(6.dp, 4.dp))
            }
            if (!mine) {
                Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Action(Glyph.COPY, if (arabic) "نسخ" else "Copy") { copyText(context, message.text) }
                    if (last && message.fromAi) Action(Glyph.RETRY, if (arabic) "إعادة" else "Retry", onRegenerate)
                }
                if (last && message.retryable) {
                    Spacer(Modifier.height(6.dp))
                    Pill(if (arabic) "إعادة المحاولة" else "Retry", active = true, glyph = Glyph.RETRY,
                        onClick = onRegenerate)
                }
            }
            if (message.offerSwitch && last) {
                Spacer(Modifier.height(6.dp))
                Pill(if (arabic) "إعادة المحاولة" else "Try again", active = true, onClick = onMic)
                Spacer(Modifier.height(6.dp))
                Pill(if (arabic) "بدّل لغة المايك" else "Switch mic language", onClick = onSwitch)
            }
        }
        }
    }
    }
}

@Composable
private fun Action(glyph: Glyph, label: String, onClick: () -> Unit) {
    Row(Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(6.dp, 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        GlyphIcon(glyph, Modifier.size(12.dp), Soft)
        Spacer(Modifier.width(4.dp))
        Text(label, color = Soft, fontSize = 12.sp)
    }
}
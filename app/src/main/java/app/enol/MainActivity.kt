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
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.rememberDrawerState
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect

class MainActivity : ComponentActivity() {
    private var voiceState by mutableStateOf(VoiceState.IDLE)
    private lateinit var voice: VoiceEngine
    private lateinit var assistant: Assistant
    private lateinit var config: Config

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val bars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
        config = Config(this)
        Look.load(config)
        voice = VoiceEngine(this, onState = { voiceState = it })
        assistant = Assistant(this)
        setContent { Screen() }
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
        var settings by remember { mutableStateOf(false) }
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
                else -> settings = true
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
            BackHandler(enabled = settings) { settings = false }
            val drawer = rememberDrawerState(DrawerValue.Closed)
            val scope = rememberCoroutineScope()
            fun closeThen(action: () -> Unit) { scope.launch { drawer.close() }; action() }
            BackHandler(enabled = drawer.isOpen) { closeThen {} }
            val direction = LocalLayoutDirection.current
            // The drawer opens from the left, as in the reference design.
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            ModalNavigationDrawer(drawerState = drawer, drawerContent = {
                ModalDrawerSheet(Modifier.width(300.dp), drawerContainerColor = Night) {
                    Column(Modifier.fillMaxHeight().padding(20.dp)) {
                        Text("Enol", fontSize = 30.sp, color = Ink)
                        Spacer(Modifier.height(24.dp))
                        DrawerRow(Glyph.CHAT, t("المحادثة", "Chat")) { closeThen { settings = false } }
                        DrawerRow(Glyph.GEAR, t("الإعدادات", "Settings")) { closeThen { settings = true } }
                        DrawerRow(Glyph.SHARE, t("مشاركة التطبيق مع الأصدقاء", "Share app")) {
                            closeThen { shareApp(this@MainActivity, arabic) } }
                        Spacer(Modifier.weight(1f))
                        DrawerRow(Glyph.PLUS, t("محادثة جديدة", "New chat")) {
                            closeThen { ChatStore.messages.clear(); settings = false } }
                    }
                }
            }) {
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
            Column(Modifier.fillMaxSize()
                .background(Night)
                .safeDrawingPadding()) {

                // Menu stays on the left, next to the drawer.
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Row(Modifier.fillMaxWidth().padding(10.dp, 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    LineIcon(Glyph.MENU, "Menu") { scope.launch { drawer.open() } }
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Enol", fontWeight = FontWeight.Bold, fontSize = 20.sp)
                        val status = when {
                            state == VoiceState.THINKING && ChatStore.retrying ->
                                t("الخادم مشغول، بعيد المحاولة…", "Server busy, retrying…")
                            state == VoiceState.LISTENING -> t("أستمع إليك…", "Listening…")
                            state == VoiceState.THINKING -> t("أفكّر…", "Thinking…")
                            state == VoiceState.SPEAKING -> t("بحكي…", "Speaking…")
                            else -> t("جاهز", "Ready")
                        }
                        AnimatedContent(targetState = status, label = "status",
                            transitionSpec = {
                                if (!Look.animate) EnterTransition.None togetherWith ExitTransition.None
                                else (fadeIn(tween(200)) + slideInVertically { it }) togetherWith fadeOut(tween(120))
                            }) { shown ->
                            Text(shown, color = Sky, fontSize = 12.sp, maxLines = 1)
                        }
                    }
                    Pill(t("الفقاعة", "Bubble"), active = OverlayService.running) { toggleBubble() }
                    Spacer(Modifier.width(6.dp))
                    LineIcon(Glyph.GEAR, "Settings") { settings = !settings }
                }
                }

                if (Look.showEmail && Look.email.isNotBlank()) Text("\u2066${Look.email}\u2069", color = Soft,
                    fontSize = 12.sp, modifier = Modifier.align(Alignment.CenterHorizontally))

                AnimatedContent(targetState = settings, label = "screen",
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    transitionSpec = {
                        if (!Look.animate) EnterTransition.None togetherWith ExitTransition.None
                        else {
                            // Settings comes in from the end side, which is the left in Arabic.
                            val side = (if (targetState) 1 else -1) * (if (arabic) -1 else 1)
                            (slideInHorizontally(tween(320, easing = FastOutSlowInEasing)) { side * it / 3 } +
                                fadeIn(tween(260))) togetherWith
                                (slideOutHorizontally(tween(320, easing = FastOutSlowInEasing)) { -side * it / 3 } +
                                    fadeOut(tween(180)))
                        }
                    }) { showSettings ->
                    if (showSettings) {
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
                            onDone = { settings = false },
                            modifier = Modifier.fillMaxSize())
                    } else {
                        Chat(state, arabic, onMic = { tapMic() }, onSwitch = {
                            setVoice(!voiceArabic)
                            if (mic) voice.listen()
                        })
                    }
                }
            }
            }
            }
            }
        }
    }

    @Composable
    private fun Chat(state: VoiceState, arabic: Boolean, onMic: () -> Unit, onSwitch: () -> Unit) {
        var input by remember { mutableStateOf("") }
        fun t(ar: String, en: String) = if (arabic) ar else en
        fun send(text: String) = assistant.submit(text)

        Column(Modifier.fillMaxSize()) {
            Messages(state, arabic, Modifier.weight(1f).fillMaxWidth(), onSwitch,
                onRegenerate = { assistant.regenerate() }, onMic = onMic)

            AnimatedVisibility(visible = state == VoiceState.LISTENING,
                enter = if (Look.animate) fadeIn() + expandVertically() else EnterTransition.None,
                exit = if (Look.animate) fadeOut() + shrinkVertically() else ExitTransition.None) {
                VoiceWave(Modifier.padding(horizontal = 24.dp, vertical = 4.dp))
            }

            Row(Modifier.fillMaxWidth().padding(10.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                Field(input, { input = it }, t("اكتب أو اسأل…", "Type or ask…"), Modifier.weight(1f),
                    onSend = { send(input); input = "" })
                AnimatedContent(targetState = input.isBlank(), label = "button",
                    transitionSpec = {
                        if (!Look.animate) EnterTransition.None togetherWith ExitTransition.None
                        else (scaleIn() + fadeIn()) togetherWith (scaleOut() + fadeOut())
                    }) { empty ->
                    if (empty) MicButton(state == VoiceState.LISTENING, onMic)
                    else Box(Modifier.size(58.dp), contentAlignment = Alignment.Center) {
                        RoundButton("Send", draw = { sendIcon() }) { send(input); input = "" }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Messages(
    state: VoiceState, arabic: Boolean, modifier: Modifier,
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
    if (messages.isEmpty()) {
        // Scrolls and shrinks instead of squashing when the keyboard takes half the screen.
        Column(modifier.verticalScroll(rememberScrollState()).padding(24.dp),
            Arrangement.Center, Alignment.CenterHorizontally) {
            Emblem(state, Modifier.size(if (keyboard) 110.dp else 220.dp))
            Spacer(Modifier.height(16.dp))
            val morning = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY) < 12
            Text(if (arabic) (if (morning) "صباح الخير" else "مساء الخير") else (if (morning) "Good morning" else "Good evening"),
                fontSize = 24.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            Text(if (arabic) "افتح أي تطبيق، اسأل، أو تكلّم" else "Open any app, ask, or speak",
                color = Soft, textAlign = TextAlign.Center)
            Spacer(Modifier.height(16.dp))
            val context = LocalContext.current
            Pill(if (arabic) "مشاركة التطبيق" else "Share app", glyph = Glyph.SHARE) { shareApp(context, arabic) }
        }
        return
    }
    LazyColumn(modifier, list, contentPadding = PaddingValues(14.dp, 10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        items(messages, key = { it.id }) {
            MessageRow(it, arabic, last = it.id == messages.lastOrNull()?.id, onSwitch, onRegenerate, onMic)
        }
        if (ChatStore.busy > 0) item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Emblem(VoiceState.THINKING, Modifier.size(44.dp))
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
    val shape = if (mine) RoundedCornerShape(22.dp, 22.dp, 6.dp, 22.dp)
        else RoundedCornerShape(22.dp, 22.dp, 22.dp, 6.dp)
    // Only new messages slide in; scrolling back doesn't replay it.
    val appear = remember(message.id) {
        Animatable(if (Look.animate && System.currentTimeMillis() - message.time < 800) 0f else 1f)
    }
    LaunchedEffect(message.id) {
        appear.animateTo(1f, spring(dampingRatio = .7f, stiffness = Spring.StiffnessMediumLow))
    }
    Row(Modifier.fillMaxWidth().graphicsLayer {
        val v = appear.value
        alpha = v.coerceIn(0f, 1f)
        translationY = (1f - v) * 60f
        scaleX = .86f + .14f * v
        scaleY = .86f + .14f * v
        // Grow from the side the bubble sits on.
        transformOrigin = TransformOrigin(if (mine != arabic) 1f else 0f, 1f)
    }, if (mine) Arrangement.End else Arrangement.Start, Alignment.Bottom) {
        if (!mine) {
            // A still image keeps long chats smooth.
            Image(painterResource(R.drawable.enol_art), contentDescription = null, modifier = Modifier.size(30.dp))
            Spacer(Modifier.width(6.dp))
        }
        Column(Modifier.widthIn(max = 290.dp)) {
            SelectionContainer {
                Text(ltrNumbers(message.text), fontSize = 16.sp, lineHeight = 25.sp,
                    style = TextStyle(textDirection = TextDirection.Content),
                    modifier = Modifier.clip(shape)
                        .background(if (mine) Raised else Panel)
                        .then(when {
                            message.isError -> Modifier.border(1.dp, Bad.copy(alpha = .55f), shape)
                            mine -> Modifier.border(1.dp, NeonEdge, shape)
                            else -> Modifier.border(1.dp, Hair, shape)
                        })
                        .padding(16.dp, 11.dp))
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

@Composable
private fun Action(glyph: Glyph, label: String, onClick: () -> Unit) {
    Row(Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(6.dp, 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        GlyphIcon(glyph, Modifier.size(12.dp), Soft)
        Spacer(Modifier.width(4.dp))
        Text(label, color = Soft, fontSize = 12.sp)
    }
}

@Composable
private fun DrawerRow(glyph: Glyph, label: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        LineIcon(glyph)
        Spacer(Modifier.width(12.dp))
        Text(label, fontSize = 16.sp, color = Ink)
    }
}

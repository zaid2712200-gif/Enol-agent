package app.enol

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.Toast
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.ServiceCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

class OverlayService : LifecycleService(), SavedStateRegistryOwner {
    companion object {
        var running by mutableStateOf(false)
            private set
        private const val STOP = "app.enol.STOP"
    }

    private val saved = SavedStateRegistryController.create(this)
    override val savedStateRegistry get() = saved.savedStateRegistry

    private var view: ComposeView? = null
    private var expanded by mutableStateOf(false)
    private var state by mutableStateOf(VoiceState.IDLE)
    private var turned by mutableIntStateOf(0) // bumps on rotation so the bubble snaps again
    private lateinit var voice: VoiceEngine
    private lateinit var assistant: Assistant
    private lateinit var config: Config
    private lateinit var lp: WindowManager.LayoutParams
    private lateinit var wake: WakeListener
    private var bubbleX = 0
    private var bubbleY = 300
    private var bubbleInsets = 0
    private val main = Handler(Looper.getMainLooper())
    private val listenAfterCall = Runnable { voice.listen() }

    private val system = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                // Nothing to draw or hear while the screen is off.
                Intent.ACTION_SCREEN_OFF -> {
                    voice.stop()
                    wake.screen(false)
                    view?.visibility = View.GONE
                }
                Intent.ACTION_SCREEN_ON -> {
                    view?.visibility = View.VISIBLE
                    wake.screen(true)
                }
                PowerManager.ACTION_POWER_SAVE_MODE_CHANGED -> Look.readBattery(context)
            }
        }
    }

    override fun onCreate() {
        saved.performRestore(null)
        super.onCreate()
        config = Config(this)
        Look.load(config)
        Look.readBattery(this)
        assistant = Assistant(this)
        voice = VoiceEngine(this, onState = { state = it }) { answered(it) }
        wake = WakeListener(this, onWake = { summon() }) {
            // The listener gave up: the switch and the notification must stop claiming it listens.
            toast(it.text(config.uiArabic))
            config.wakeWord = false
            main.post { if (running) goForeground() }
        }
        registerReceiver(system, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
        })
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    private fun answered(answer: Answer) {
        // Get out of the way of the app that was just opened.
        if (expanded && answer.acted) showPanel(false)
        if (!expanded) toast(answer.text)
    }

    /** The wake phrase: the character hops, then listens. */
    private fun summon() {
        ChatStore.feel(Mood.COME)
        main.removeCallbacks(listenAfterCall)
        MicArbiter.set(listenAfterCall, true)
        main.postDelayed({ MicArbiter.set(listenAfterCall, false) }, 1500)
        main.postDelayed(listenAfterCall, 900)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == STOP) {
            close()
            return START_NOT_STICKY
        }
        if (!config.bubbleEnabled || !Settings.canDrawOverlays(this) ||
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            stopSelf()
            return START_NOT_STICKY
        }
        goForeground() // also refreshes the notification text after a settings change
        if (view == null) {
            showWindow()
            running = true
        }
        if (config.wakeWord) wake.start() else wake.stop()
        return START_NOT_STICKY // Android won't let a mic service restart from the background
    }

    /** An explicit stop by the user also turns the wake phrase off. */
    private fun close() {
        config.wakeWord = false
        stopSelf()
    }

    private fun goForeground() {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel("enol", "Enol", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 0,
            Intent(this, OverlayService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
        val open = PendingIntent.getActivity(this, 1,
            Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val note = Notification.Builder(this, "enol")
            .setSmallIcon(R.drawable.ic_stat_enol)
            .setContentTitle(if (config.wakeWord) "المايك شغّال: بستنى \"Enol come\"" else "Enol is ready · إينول جاهز")
            .setContentText(if (config.wakeWord) "Microphone on, waiting for \"Enol come\"" else null)
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Stop · إيقاف", stop).build())
            .build()
        ServiceCompat.startForeground(this, 1, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
    }

    private fun showWindow() {
        lp = WindowManager.LayoutParams(-2, -2,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.LEFT; x = bubbleX; y = bubbleY }
        bubbleInsets = lp.fitInsetsTypes

        val window = ComposeView(this)
        window.setViewTreeLifecycleOwner(this)
        window.setViewTreeSavedStateRegistryOwner(this)
        window.setContent {
            val busy = if (state == VoiceState.IDLE && ChatStore.busy > 0) VoiceState.THINKING else state
            val arabic = remember(expanded) { config.uiArabic }
            EnolTheme(arabic) {
                if (expanded) MiniChat(busy, arabic) else BubbleView(busy)
            }
        }
        getSystemService(WindowManager::class.java).addView(window, lp)
        view = window
    }

    private fun moveWindow() {
        view?.let { getSystemService(WindowManager::class.java).updateViewLayout(it, lp) }
    }

    /** The panel needs keyboard focus; the bubble must not steal it from other apps. */
    private fun showPanel(open: Boolean) {
        if (view == null || open == expanded) return
        if (open) {
            bubbleX = lp.x
            bubbleY = lp.y
            val metrics = resources.displayMetrics
            lp.width = minOf((380 * metrics.density).toInt(), (metrics.widthPixels * .96f).toInt())
            // Anchored to the bottom and resized by the system, so the keyboard never covers the input.
            lp.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            lp.x = 0
            lp.y = (8 * metrics.density).toInt()
            lp.fitInsetsTypes = WindowInsets.Type.systemBars() or WindowInsets.Type.ime()
            lp.flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
            lp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        } else {
            lp.width = WindowManager.LayoutParams.WRAP_CONTENT
            lp.gravity = Gravity.TOP or Gravity.LEFT
            lp.x = bubbleX
            lp.y = bubbleY
            lp.fitInsetsTypes = bubbleInsets
            lp.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        }
        expanded = open
        moveWindow()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        turned++
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Composable
    private fun BubbleView(current: VoiceState) {
        val scope = rememberCoroutineScope()
        val tilt = remember { Animatable(0f) }
        val drag = remember { DragTracker() }
        val density = resources.displayMetrics.density
        val span = (92 * density).toInt()

        /** Springs to the nearest side, carrying the throw's speed. */
        suspend fun snapToEdge(vx: Float, vy: Float) = coroutineScope {
            val metrics = resources.displayMetrics
            val maxX = (metrics.widthPixels - span).coerceAtLeast(0)
            val maxY = (metrics.heightPixels - span * 2).coerceAtLeast(0)
            val targetX = if (lp.x + span / 2 + vx * .12f < metrics.widthPixels / 2) 0 else maxX
            val targetY = (lp.y + vy * .08f).roundToInt().coerceIn(0, maxY)
            if (!Look.animate) {
                lp.x = targetX
                lp.y = targetY
                moveWindow()
                return@coroutineScope
            }
            val physics = spring<Float>(dampingRatio = .68f, stiffness = Spring.StiffnessLow)
            launch {
                Animatable(lp.x.toFloat()).animateTo(targetX.toFloat(), physics, vx) {
                    lp.x = value.roundToInt()
                    moveWindow()
                }
            }
            launch {
                Animatable(lp.y.toFloat()).animateTo(targetY.toFloat(), physics, vy) {
                    lp.y = value.roundToInt()
                    moveWindow()
                }
            }
        }
        LaunchedEffect(turned) { snapToEdge(0f, 0f) }

        fun touch(event: MotionEvent): Boolean {
            // Screen coordinates: the window moves under the finger, so local ones would jitter.
            val raw = MotionEvent.obtain(event).apply { offsetLocation(event.rawX - event.x, event.rawY - event.y) }
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    drag.settle?.cancel()
                    drag.begin(raw, lp.x, lp.y)
                    val hold = Runnable { drag.held = true; voice.listen() }
                    drag.hold = hold
                    main.postDelayed(hold, ViewConfiguration.getLongPressTimeout().toLong())
                }
                MotionEvent.ACTION_MOVE -> {
                    drag.velocity?.addMovement(raw)
                    val dx = raw.x - drag.downX
                    val dy = raw.y - drag.downY
                    if (!drag.moved && maxOf(abs(dx), abs(dy)) > ViewConfiguration.get(this).scaledTouchSlop) {
                        drag.moved = true
                        drag.hold?.let(main::removeCallbacks)
                    }
                    if (drag.moved) {
                        lp.x = (drag.startX + dx).roundToInt()
                        lp.y = (drag.startY + dy).roundToInt()
                        moveWindow()
                        drag.velocity?.computeCurrentVelocity(1000)
                        val lean = ((drag.velocity?.xVelocity ?: 0f) / 90f).coerceIn(-22f, 22f)
                        if (Look.animate) scope.launch { tilt.animateTo(lean, spring(stiffness = Spring.StiffnessMedium)) }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    drag.hold?.let(main::removeCallbacks)
                    drag.velocity?.addMovement(raw)
                    drag.velocity?.computeCurrentVelocity(1000)
                    val vx = drag.velocity?.xVelocity ?: 0f
                    val vy = drag.velocity?.yVelocity ?: 0f
                    drag.velocity?.recycle()
                    drag.velocity = null
                    if (drag.moved) {
                        drag.settle = scope.launch { snapToEdge(vx, vy) }
                        // Loose spring: a little wobble after the throw.
                        scope.launch { tilt.animateTo(0f, spring(dampingRatio = .3f, stiffness = Spring.StiffnessLow)) }
                    } else if (!drag.held && event.actionMasked == MotionEvent.ACTION_UP) showPanel(true)
                }
            }
            raw.recycle()
            return true
        }

        Box(Modifier.size(92.dp)) {
            Emblem(current, Modifier.size(80.dp).align(Alignment.BottomStart)
                .graphicsLayer { rotationZ = tilt.value }
                .pointerInteropFilter { touch(it) }, badge = true)
            Box(Modifier.align(Alignment.TopEnd).size(28.dp).clip(CircleShape).background(Panel)
                .clickable { close() }, contentAlignment = Alignment.Center) {
                GlyphIcon(Glyph.CLOSE, Modifier.size(12.dp), name = "Close Enol")
            }
        }
    }

    @Composable
    private fun MiniChat(current: VoiceState, arabic: Boolean) {
        var input by remember { mutableStateOf("") }
        val appear = remember { Animatable(if (Look.animate) 0f else 1f) }
        LaunchedEffect(Unit) { appear.animateTo(1f, spring(dampingRatio = .75f)) }
        fun send() {
            assistant.submit(input) { answered(it) }
            input = ""
        }
        Column(Modifier.fillMaxWidth().graphicsLayer {
            alpha = appear.value.coerceIn(0f, 1f)
            scaleX = .85f + .15f * appear.value
            scaleY = .85f + .15f * appear.value
        }.glass(28.dp, Night).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Emblem(current, Modifier.size(48.dp))
                Spacer(Modifier.width(8.dp))
                Text("Enol", Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 18.sp)
                LineIcon(Glyph.EXPAND, "Open app") {
                    showPanel(false)
                    startActivity(Intent(this@OverlayService, MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
                }
                LineIcon(Glyph.MINIMIZE, "Minimize") { showPanel(false) }
                LineIcon(Glyph.CLOSE, "Close Enol") { close() }
            }
            val latest = ChatStore.messages.lastOrNull { !it.fromUser }
            Column(Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 320.dp)
                .verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (current == VoiceState.THINKING) {
                    TypingDots()
                    if (ChatStore.retrying) Text(if (arabic) "بعيد المحاولة…" else "Retrying…",
                        color = Soft, fontSize = 13.sp)
                } else if (current == VoiceState.LISTENING) VoiceWave()
                else {
                    Text(ltrNumbers(latest?.text
                        ?: if (arabic) "اكتب أمرًا أو اضغط المايك" else "Type a command or tap the mic"),
                        Modifier.fillMaxWidth(), fontSize = 15.sp, lineHeight = 23.sp,
                        style = TextStyle(textDirection = TextDirection.Content))
                    latest?.note?.let { Text(it, color = Bad, fontSize = 12.sp) }
                }
            }
            if (latest != null && current != VoiceState.THINKING) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pill(if (arabic) "نسخ" else "Copy", glyph = Glyph.COPY) { copyText(this@OverlayService, latest.text) }
                    if ((latest.fromAi || latest.retryable) && latest.id == ChatStore.messages.lastOrNull()?.id)
                        Pill(if (arabic) "إعادة" else "Retry", active = latest.retryable, glyph = Glyph.RETRY) {
                            assistant.regenerate { answered(it) }
                        }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Field(input, { input = it }, if (arabic) "اكتب…" else "Type…", Modifier.weight(1f),
                    onSend = { send() })
                if (input.isBlank()) MicButton(current == VoiceState.LISTENING) { voice.toggle() }
                else RoundButton("Send", draw = { sendIcon() }) { send() }
            }
        }
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        MicArbiter.set(listenAfterCall, false)
        unregisterReceiver(system)
        wake.stop()
        view?.let { getSystemService(WindowManager::class.java).removeView(it) }
        view = null
        running = false
        voice.release()
        super.onDestroy()
    }
}

/** State of one finger gesture on the bubble. */
private class DragTracker {
    var downX = 0f
    var downY = 0f
    var startX = 0
    var startY = 0
    var moved = false
    var held = false
    var velocity: VelocityTracker? = null
    var hold: Runnable? = null
    var settle: Job? = null

    fun begin(event: MotionEvent, windowX: Int, windowY: Int) {
        downX = event.x
        downY = event.y
        startX = windowX
        startY = windowY
        moved = false
        held = false
        velocity?.recycle()
        velocity = VelocityTracker.obtain().apply { addMovement(event) }
    }
}

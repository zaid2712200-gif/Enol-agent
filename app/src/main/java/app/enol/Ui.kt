package app.enol

import androidx.compose.animation.core.LinearEasing
import kotlin.math.abs
import kotlin.math.sin
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

val Night = Color(0xFF000000) // pure AMOLED black
val Panel = Color(0xFF0F0F12)
val Raised = Color(0xFF16161B)
val Hair = Color(0xFF24242C)
val Blue = Color(0xFF1877FF)
val Sky = Color(0xFF4DA3FF)
val Soft = Color(0xFFA1A1AE)
val Ink = Color(0xFFF4F5FA)
val Good = Color(0xFF4ADE80)
val Bad = Color(0xFFFB7185)
val Edge = Blue.copy(alpha = .7f)

/** Flat charcoal card with a hairline border. */
fun Modifier.glass(radius: Dp = 22.dp, fill: Color = Panel): Modifier {
    val shape = RoundedCornerShape(radius)
    return clip(shape).background(fill).border(1.dp, Hair, shape)
}

@Composable
fun EnolTheme(arabic: Boolean, content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = darkColorScheme(
        primary = Sky, secondary = Blue, background = Night, surface = Panel,
        onPrimary = Night, onBackground = Ink, onSurface = Ink)) {
        CompositionLocalProvider(
            LocalLayoutDirection provides if (arabic) LayoutDirection.Rtl else LayoutDirection.Ltr,
            LocalContentColor provides Ink,
            content = content)
    }
}

private val numbers = Regex("\\+?[0-9٠-٩](?:[0-9٠-٩ \\-]*[0-9٠-٩])?")

/** Wraps numbers in left-to-right isolates so "+962 79..." never flips inside Arabic text. */
fun ltrNumbers(text: String) = numbers.replace(text) { "\u2066${it.value}\u2069" }

fun copyText(context: Context, text: String) {
    context.getSystemService(ClipboardManager::class.java)
        .setPrimaryClip(ClipData.newPlainText("Enol", text))
}

@Composable
fun Pill(label: String, active: Boolean = false, glyph: Glyph? = null, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    Row(Modifier
        .clip(shape)
        .background(if (active) Raised else Panel)
        .then(if (active) Modifier.border(1.dp, Edge, shape) else Modifier.border(1.dp, Hair, shape))
        .clickable(onClick = onClick)
        .padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (glyph != null) {
            GlyphIcon(glyph, Modifier.size(13.dp))
            Spacer(Modifier.width(6.dp))
        }
        Text(label, color = Ink, fontSize = 13.sp, maxLines = 1)
    }
}

@Composable
fun RoundButton(
    name: String, size: Dp = 48.dp, enabled: Boolean = true,
    draw: DrawScope.() -> Unit, onClick: () -> Unit,
) {
    Canvas(Modifier.size(size).alpha(if (enabled) 1f else .35f).clip(CircleShape)
        .background(Blue)
        .clickable(enabled = enabled, onClick = onClick)
        .semantics { contentDescription = name }, draw)
}

/** Microphone with expanding waves that follow the voice while listening. */
@Composable
fun MicButton(listening: Boolean, size: Dp = 56.dp, onClick: () -> Unit) {
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        if (listening && Look.animate) {
            val wave = rememberInfiniteTransition(label = "mic").animateFloat(
                0f, 1f, infiniteRepeatable(tween(1100)), label = "wave")
            Canvas(Modifier.fillMaxSize()) {
                for (i in 0..1) {
                    val grow = (wave.value + i * .5f) % 1f
                    drawCircle(Sky.copy(alpha = (1f - grow) * .6f),
                        this.size.minDimension * (.4f + .25f * grow + .15f * ChatStore.level))
                }
            }
        }
        RoundButton("Mic", size = size * .9f, draw = { if (listening) stopIcon() else micIcon() }, onClick = onClick)
    }
}

/** Three bouncing dots. */
@Composable
fun TypingDots() {
    val t = if (Look.animate) rememberInfiniteTransition(label = "dots").animateFloat(
        0f, 3f, infiniteRepeatable(tween(900), RepeatMode.Restart), label = "t")
    else remember { mutableFloatStateOf(0f) }
    Row(Modifier.glass(18.dp).padding(14.dp, 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (i in 0..2) {
            Box(Modifier.size(8.dp).graphicsLayer {
                val d = (t.value - i + 3f) % 3f
                val lift = if (d < 1f) 1f - kotlin.math.abs(d * 2f - 1f) else 0f
                translationY = -lift * 6.dp.toPx()
                alpha = .45f + .55f * lift
            }.clip(CircleShape).background(Sky))
        }
    }
}

@Composable
fun Field(
    value: String, onChange: (String) -> Unit, hint: String,
    modifier: Modifier = Modifier, secret: Boolean = false, singleLine: Boolean = false,
    onSend: (() -> Unit)? = null, leading: (@Composable () -> Unit)? = null, trailing: (@Composable () -> Unit)? = null,
) {
    // Numbers, keys and model names read left to right even in the Arabic layout.
    val latin = value.isNotEmpty() && value.all { it.code < 128 }
    TextField(
        value = value, onValueChange = onChange,
        modifier = modifier.border(1.dp, Blue.copy(alpha = .42f), RoundedCornerShape(28.dp)),
        leadingIcon = leading,
        trailingIcon = trailing,
        placeholder = { Text(hint, color = Soft, fontSize = 15.sp, maxLines = 1) },
        textStyle = TextStyle(textDirection = if (latin) TextDirection.Ltr else TextDirection.Content,
            fontSize = 16.sp),
        shape = RoundedCornerShape(28.dp),
        singleLine = singleLine || secret, maxLines = if (singleLine || secret) 1 else 4,
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(imeAction = if (onSend != null) ImeAction.Send else ImeAction.Done),
        keyboardActions = KeyboardActions(onSend = { onSend?.invoke() }),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = Color(0xFF0B294B), unfocusedContainerColor = Color(0xFF081A30),
            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
            cursorColor = Sky))
}

/** Bars that follow the microphone level while listening. */
@Composable
fun VoiceWave(modifier: Modifier = Modifier) {
    val phase = if (Look.animate) rememberInfiniteTransition(label = "wave").animateFloat(
        0f, 6.2831855f, infiniteRepeatable(tween(900, easing = LinearEasing)), label = "p")
    else remember { mutableFloatStateOf(0f) }
    Canvas(modifier.fillMaxWidth().height(30.dp)) {
        val bars = 25
        val step = size.width / bars
        val loud = if (Look.animate) ChatStore.level else 0f
        for (i in 0 until bars) {
            val wiggle = abs(sin(phase.value + i * .55f))
            val tall = size.height * (.1f + wiggle * (.15f + .75f * loud))
            val x = step * (i + .5f)
            drawLine(if (i % 2 == 0) Sky else Blue, Offset(x, center.y - tall / 2),
                Offset(x, center.y + tall / 2), step * .32f, StrokeCap.Round)
        }
    }
}

fun DrawScope.micIcon() {
    val w = size.width
    val line = Stroke(w * .055f, cap = StrokeCap.Round)
    drawRoundRect(Color.White, Offset(w * .4f, w * .23f), Size(w * .2f, w * .35f), CornerRadius(w * .1f))
    drawArc(Color.White, 0f, 180f, false, Offset(w * .32f, w * .32f), Size(w * .36f, w * .34f), style = line)
    drawLine(Color.White, Offset(w * .5f, w * .67f), Offset(w * .5f, w * .76f), w * .055f, StrokeCap.Round)
    drawLine(Color.White, Offset(w * .4f, w * .76f), Offset(w * .6f, w * .76f), w * .055f, StrokeCap.Round)
}

fun DrawScope.stopIcon() {
    val w = size.width
    drawRoundRect(Color.White, Offset(w * .35f, w * .35f), Size(w * .3f, w * .3f), CornerRadius(w * .06f))
}

fun DrawScope.sendIcon() {
    val w = size.width
    val arrow = Path().apply {
        moveTo(w * .5f, w * .24f); lineTo(w * .72f, w * .48f); lineTo(w * .56f, w * .48f)
        lineTo(w * .56f, w * .74f); lineTo(w * .44f, w * .74f); lineTo(w * .44f, w * .48f)
        lineTo(w * .28f, w * .48f); close()
    }
    drawPath(arrow, Color.White)
}

enum class Glyph { GEAR, KEYBOARD, BACK, SHARE, COPY, RETRY, CLOSE, MINIMIZE, EXPAND, CHECK }

/** Simple icons on a unit square. */
@Composable
fun GlyphIcon(glyph: Glyph, modifier: Modifier, color: Color = Ink, name: String = "") {
    Canvas(modifier.semantics { contentDescription = name }) {
        val w = size.width
        val pen = Stroke(w * .09f, cap = StrokeCap.Round)
        fun line(a: Float, b: Float, c: Float, d: Float) =
            drawLine(color, Offset(w * a, w * b), Offset(w * c, w * d), pen.width, StrokeCap.Round)
        fun ring(x: Float, y: Float, r: Float) = drawCircle(color, w * r, Offset(w * x, w * y), style = pen)
        when (glyph) {
            Glyph.GEAR -> {
                drawCircle(color, w * .25f, style = Stroke(w * .2f))
                for (i in 0 until 8) {
                    val angle = i * 0.7853982f
                    val out = Offset(kotlin.math.cos(angle), sin(angle))
                    drawLine(color, center + out * (w * .3f), center + out * (w * .46f), w * .18f)
                }
            }
            Glyph.KEYBOARD -> {
                drawRoundRect(color, Offset(0f, w * .2f), Size(w, w * .62f), CornerRadius(w * .1f),
                    style = Stroke(w * .08f))
                for (row in 0..1) for (key in 0..3)
                    drawCircle(color, w * .055f, Offset(w * (.2f + .2f * key), w * (.38f + .14f * row)))
                line(.3f, .68f, .7f, .68f)
            }
            Glyph.BACK -> { line(.65f, .15f, .3f, .5f); line(.3f, .5f, .65f, .85f) }
            Glyph.SHARE -> { ring(.8f, .15f, .13f); ring(.2f, .5f, .13f); ring(.8f, .85f, .13f)
                line(.32f, .43f, .68f, .22f); line(.32f, .57f, .68f, .78f) }
            Glyph.COPY -> {
                drawRoundRect(color, Offset(w * .32f, w * .32f), Size(w * .58f, w * .58f), CornerRadius(w * .1f), style = pen)
                line(.1f, .68f, .1f, .1f); line(.1f, .1f, .68f, .1f)
            }
            Glyph.RETRY -> {
                drawArc(color, -40f, 290f, false, Offset(w * .12f, w * .12f), Size(w * .76f, w * .76f), style = pen)
                line(.82f, .04f, .8f, .26f); line(.8f, .26f, .58f, .24f)
            }
            Glyph.CLOSE -> { line(.15f, .15f, .85f, .85f); line(.85f, .15f, .15f, .85f) }
            Glyph.MINIMIZE -> line(.15f, .5f, .85f, .5f)
            Glyph.EXPAND -> { line(.15f, .85f, .85f, .15f); line(.45f, .15f, .85f, .15f); line(.85f, .15f, .85f, .55f) }
            Glyph.CHECK -> { line(.1f, .55f, .38f, .8f); line(.38f, .8f, .9f, .22f) }
        }
    }
}

/** A glyph sized as a touch target. */
@Composable
fun LineIcon(glyph: Glyph, name: String = "", onClick: () -> Unit) {
    Box(Modifier.size(42.dp).clip(CircleShape).clickable(onClick = onClick), contentAlignment = Alignment.Center) { GlyphIcon(glyph, Modifier.size(20.dp), name = name) }
}

/** Shares the latest GitHub Release link, which the CI build writes into the app. */
fun shareApp(context: Context, arabic: Boolean) {
    val url = context.getString(R.string.share_url)
    if (url.isBlank()) {
        Toast.makeText(context, if (arabic) "ما في رابط إصدار: ابنِ التطبيق من GitHub Actions."
            else "No release link: build the app with GitHub Actions.", Toast.LENGTH_LONG).show()
        return
    }
    val send = Intent(Intent.ACTION_SEND).setType("text/plain")
        .putExtra(Intent.EXTRA_TEXT, (if (arabic) "جرّب مساعد Enol الذكي" else "Try the Enol assistant") + "\n" + url)
    context.startActivity(Intent.createChooser(send, if (arabic) "مشاركة Enol" else "Share Enol"))
}

/** The dark round buttons beside the microphone. */
@Composable
fun DarkButton(glyph: Glyph, name: String, onClick: () -> Unit) {
    Box(Modifier.size(56.dp).clip(CircleShape).background(Raised).clickable(onClick = onClick),
        contentAlignment = Alignment.Center) {
        GlyphIcon(glyph, Modifier.size(24.dp), Soft, name)
    }
}

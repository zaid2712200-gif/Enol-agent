package app.enol

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

private const val FULL = 6.2831855f
private val Violet = Color(0xFF7C5CFF)
private val Cyan = Color(0xFF35E0FF)

/**
 * The voice animation inside the chat: aurora waves, rising sparks and the liquid orb.
 * Listening follows the microphone, thinking sends comets around the orb, speaking pulses.
 */
@Composable
fun VoiceStage(state: VoiceState, modifier: Modifier = Modifier) {
    // Seconds since the stage appeared. Read only while drawing, so frames don't recompose.
    val clock = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Look.animate) {
        if (Look.animate) {
            val start = withFrameNanos { it }
            while (true) withFrameNanos { clock.floatValue = (it - start) / 1_000_000_000f }
        }
    }
    val level = animateFloatAsState(
        if (state == VoiceState.LISTENING) ChatStore.level else 0f, tween(120), label = "level")
    // One shockwave and a springy orb entrance each time listening starts.
    val burst = remember { Animatable(1f) }
    LaunchedEffect(state) {
        if (state == VoiceState.LISTENING && Look.animate) {
            burst.snapTo(0f)
            burst.animateTo(1f, tween(900, easing = FastOutSlowInEasing))
        }
    }

    fun energy(t: Float): Float = when (state) {
        VoiceState.LISTENING -> .25f + .75f * level.value
        VoiceState.SPEAKING -> .3f + .45f * abs(sin(t * 5.3f) * sin(t * 2.1f))
        VoiceState.THINKING -> .22f
        VoiceState.IDLE -> .1f
    }

    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val t = clock.floatValue
            val power = energy(t)
            val w = size.width
            val h = size.height

            // Aurora: layered waves flowing in opposite directions, added together so they glow.
            val colors = listOf(Violet, Blue, Sky, Cyan)
            colors.forEachIndexed { i, color ->
                val base = h * (.62f + .07f * i)
                val tall = h * (.05f + .2f * power) * (1f - i * .12f)
                val speed = (1.3f + i * .45f) * if (i % 2 == 0) 1f else -1f
                fun height(x: Float): Float {
                    val u = x / w
                    val envelope = sin(u * FULL / 2)
                    return base - tall * envelope * (sin(u * FULL * (1.1f + i * .35f) + t * speed * 2f) +
                        .45f * sin(u * FULL * 2.7f - t * speed * 3f + i))
                }
                val fill = Path().apply {
                    moveTo(0f, h)
                    for (step in 0..48) { val x = w * step / 48f; lineTo(x, height(x)) }
                    lineTo(w, h)
                    close()
                }
                drawPath(fill, Brush.verticalGradient(
                    listOf(color.copy(alpha = .34f), Color.Transparent), base - tall, h),
                    blendMode = BlendMode.Plus)
                val crest = Path().apply {
                    moveTo(0f, height(0f))
                    for (step in 1..48) { val x = w * step / 48f; lineTo(x, height(x)) }
                }
                drawPath(crest, Brush.horizontalGradient(
                    listOf(Color.Transparent, color.copy(alpha = .85f), Color.Transparent)),
                    style = Stroke(2.dp.toPx(), cap = StrokeCap.Round), blendMode = BlendMode.Plus)
            }

            // Sparks drifting upward, each on its own path.
            for (i in 0 until 34) {
                val seed = (i * .6180339f) % 1f
                val life = (t * (.12f + .16f * ((i * .3819f) % 1f)) + seed) % 1f
                val x = w * ((seed * 7.13f) % 1f) + sin(t * 1.4f + i) * 9.dp.toPx()
                val glow = sin(life * FULL / 2) * (.35f + .65f * power)
                drawCircle(if (i % 3 == 0) Cyan else Sky, (1f + (i % 3)).dp.toPx() * .8f,
                    Offset(x, h * (1f - life)), alpha = glow.coerceIn(0f, 1f), blendMode = BlendMode.Plus)
            }

            // Halo behind the orb.
            val radius = minOf(w, h) * (.48f + .16f * power)
            drawCircle(Brush.radialGradient(
                listOf(Blue.copy(alpha = .28f + .3f * power), Color.Transparent), center, radius), radius)

            val wave = burst.value
            if (wave < 1f) drawCircle(Cyan.copy(alpha = (1f - wave) * .8f),
                h * .2f + w * .5f * wave, style = Stroke((1f - wave) * 5.dp.toPx()))

            // Comets circling the orb while the answer is being prepared.
            if (state == VoiceState.THINKING) {
                for (i in 0..2) {
                    val r = h * (.36f + .045f * i)
                    val angle = (t * (150f + 45f * i) * if (i == 1) -1f else 1f) + i * 120f
                    val corner = Offset(center.x - r, center.y - r)
                    val color = listOf(Cyan, Violet, Sky)[i]
                    val direction = if (i == 1) 1f else -1f
                    for (tail in 0 until 10) {
                        drawArc(color.copy(alpha = (1f - tail / 10f) * .8f), angle + direction * tail * 8f,
                            8f * direction, false, corner, Size(r * 2, r * 2),
                            style = Stroke((4f - tail * .3f).dp.toPx()))
                    }
                    val head = Math.toRadians(angle.toDouble()).toFloat()
                    drawCircle(Color.White, 2.5f.dp.toPx(), center + Offset(cos(head), sin(head)) * r)
                }
            }
        }
        Emblem(state, Modifier.fillMaxHeight(.78f).aspectRatio(1f).graphicsLayer {
            val grow = if (Look.animate) .55f + .45f * minOf(1f, burst.value * 2f) else 1f
            val k = grow + .08f * level.value
            scaleX = k
            scaleY = k
            translationY = if (Look.animate) sin(clock.floatValue * 1.8f) * 4.dp.toPx() else 0f
        })
    }
}
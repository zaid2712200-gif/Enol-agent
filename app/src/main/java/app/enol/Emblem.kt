package app.enol

import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.widget.ImageView
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

private const val TURN = 6.2831855f

/** A looping 0..2π angle, or a resting value when motion is off. */
@Composable
private fun rememberPhase(running: Boolean, millis: Int): State<Float> {
    if (!running) return remember { mutableFloatStateOf(0.6f) }
    return key(millis) {
        rememberInfiniteTransition(label = "enol").animateFloat(
            0f, TURN, infiniteRepeatable(tween(millis, easing = LinearEasing)), label = "phase")
    }
}

/** The character for the current voice state, colored by its latest reaction. */
@Composable
fun Emblem(state: VoiceState, modifier: Modifier = Modifier, badge: Boolean = false) {
    val reaction = ChatStore.mood
    val mood = when (state) {
        VoiceState.LISTENING -> Mood.LISTENING
        VoiceState.THINKING -> Mood.THINKING
        VoiceState.SPEAKING -> reaction ?: Mood.SPEAKING
        VoiceState.IDLE -> reaction ?: Mood.IDLE
    }
    Character(mood, modifier, badge, talking = state == VoiceState.SPEAKING)
}

@Composable
fun Character(mood: Mood, modifier: Modifier = Modifier, badge: Boolean = false, talking: Boolean = mood == Mood.SPEAKING) {
    val period = when (mood) {
        Mood.IDLE -> 5000
        Mood.SAD -> 7000
        Mood.LISTENING -> 2400
        Mood.THINKING -> 1400
        Mood.SPEAKING -> 1800
        Mood.COME, Mood.LAUGH -> 2000
        Mood.ANGRY -> 1600
    }
    val phase = rememberPhase(Look.animate, period)
    // The glow colors blend from one mood to the next.
    val accent by animateColorAsState(when (mood) {
        Mood.COME -> Good
        Mood.LAUGH -> Color(0xFFFBBF24)
        Mood.SAD -> Color(0xFF5B6B8C)
        Mood.ANGRY -> Bad
        else -> Blue
    }, if (Look.animate) tween(450) else snap(), label = "accent")
    val listening = mood == Mood.LISTENING
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val s = size.minDimension
            val p = phase.value
            val loud = if (Look.animate && listening) ChatStore.level else 0f
            drawCircle(Brush.radialGradient(
                listOf(accent.copy(alpha = .3f + .1f * sin(p) + .3f * loud), Color.Transparent),
                center, s / 2), s / 2)
            if (badge) drawCircle(accent, s * .43f, style = Stroke(s * .02f))
            if (listening || talking) {
                for (i in 0..2) {
                    val grow = (p / TURN + i / 3f) % 1f
                    drawCircle(accent.copy(alpha = (1f - grow) * .5f),
                        s * (.39f + .11f * grow + .03f * loud), style = Stroke(s * .008f))
                }
            }
            if (mood == Mood.THINKING) {
                val box = Size(s * .9f, s * .9f)
                val corner = Offset(center.x - box.width / 2, center.y - box.height / 2)
                drawArc(Sky, p * 360f / TURN, 100f, false, corner, box, style = Stroke(s * .025f, cap = StrokeCap.Round))
            }
        }
        Orb(Modifier.fillMaxSize(.8f).graphicsLayer {
            val p = phase.value
            val live = Look.animate
            val k = 1f + when {
                !live -> 0f
                listening -> ChatStore.level * .14f
                talking -> abs(sin(p * 3)) * .08f
                else -> sin(p) * .02f
            }
            scaleX = k
            scaleY = k
            translationY = when {
                !live -> 0f
                mood == Mood.COME || mood == Mood.LAUGH -> -abs(sin(p * 4)) * size.height * .08f
                mood == Mood.SAD -> size.height * .05f
                else -> 0f
            }
            translationX = if (live && mood == Mood.ANGRY) sin(p * 18) * size.width * .03f else 0f
            alpha = if (mood == Mood.SAD) .6f else 1f
        })
        if (mood == Mood.ANGRY || mood == Mood.LAUGH) {
            Canvas(Modifier.fillMaxSize(.8f)) { drawCircle(accent.copy(alpha = .28f)) }
        }
    }
}

/** The liquid orb, looping while motion is allowed. */
@Composable
private fun Orb(modifier: Modifier) {
    val play = Look.animate
    AndroidView(
        factory = { context ->
            ImageView(context).apply {
                contentDescription = "Enol"
                setImageDrawable(ImageDecoder.decodeDrawable(
                    ImageDecoder.createSource(resources, R.drawable.enol_orb)))
            }
        },
        modifier = modifier,
        update = { view ->
            (view.drawable as? AnimatedImageDrawable)?.let {
                it.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE
                if (play) it.start() else it.stop()
            }
        })
}

/** A still orb for small avatars, which keeps long chats smooth. */
@Composable
fun OrbStill(modifier: Modifier) {
    Image(painterResource(R.drawable.enol_orb_still), contentDescription = null, modifier = modifier)
}


/** Premium luminous ribbon orb used on the redesigned home screen. */
@Composable
fun HeroOrb(modifier: Modifier = Modifier) {
    val phase = rememberPhase(Look.animate, 7200)
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val s = size.minDimension
            val c = center
            val r = s * .43f
            val p = phase.value
            // Soft blue atmosphere and a restrained floor reflection.
            drawCircle(Brush.radialGradient(
                listOf(Color(0xFF0759C9).copy(alpha = .32f), Color(0xFF073A82).copy(alpha = .12f), Color.Transparent),
                c, s * .62f), s * .62f)
            drawOval(Brush.horizontalGradient(listOf(Color.Transparent, Color(0xFF168BFF).copy(alpha = .42f), Color(0xFF7AD8FF).copy(alpha = .62f), Color.Transparent)),
                Offset(c.x - s * .34f, c.y + s * .48f), Size(s * .68f, s * .055f))
            // Deep glass core.
            drawCircle(Brush.radialGradient(
                listOf(Color(0xFF071A3D), Color(0xFF020817), Color(0xFF00030A)),
                Offset(c.x - r * .18f, c.y - r * .22f), r * 1.55f), r)
            // Flowing ribbon paths, gently shifting while idle.
            val drift = if (Look.animate) sin(p) * s * .012f else 0f
            val ribbon = Path().apply {
                moveTo(c.x - r * .92f, c.y - r * .02f)
                cubicTo(c.x - r * .48f, c.y - r * 1.10f, c.x + r * .40f, c.y - r * 1.12f, c.x + r * .92f, c.y - r * .12f + drift)
                cubicTo(c.x + r * 1.12f, c.y + r * .46f, c.x + r * .45f, c.y + r * .68f, c.x - r * .20f, c.y + r * .88f)
                cubicTo(c.x - r * .86f, c.y + r * .68f, c.x - r * .56f, c.y + r * .38f, c.x + r * .12f, c.y + r * .18f)
                cubicTo(c.x + r * .78f, c.y - r * .06f, c.x + r * .82f, c.y - r * .50f, c.x + r * .40f, c.y - r * .78f)
            }
            drawPath(ribbon, Brush.horizontalGradient(listOf(
                Color(0xFF126BFF).copy(alpha = .12f), Color(0xFF2E8BFF), Color(0xFF8CEBFF),
                Color(0xFFB9EFFF), Color(0xFF315BFF), Color(0xFF7C5CFF).copy(alpha = .72f)
            )), style = Stroke(s * .026f, cap = StrokeCap.Round), blendMode = BlendMode.Plus)
            drawPath(ribbon, Color(0xFF5BCBFF).copy(alpha = .28f),
                style = Stroke(s * .075f, cap = StrokeCap.Round), blendMode = BlendMode.Plus)
            val inner = Path().apply {
                moveTo(c.x - r * .86f, c.y - r * .28f)
                cubicTo(c.x - r * .20f, c.y - r * .76f, c.x + r * .38f, c.y - r * .72f, c.x + r * .78f, c.y - r * .08f)
                cubicTo(c.x + r * .95f, c.y + r * .36f, c.x + r * .30f, c.y + r * .52f, c.x - r * .35f, c.y + r * .78f)
            }
            drawPath(inner, Brush.horizontalGradient(listOf(Color(0xFF174BFF), Color(0xFF8AEAFF), Color(0xFF3678FF))),
                style = Stroke(s * .012f, cap = StrokeCap.Round), blendMode = BlendMode.Plus)
            // Fine rim highlights keep the sphere dimensional without visual clutter.
            drawCircle(Color(0xFF3C9CFF).copy(alpha = .72f), r,
                style = Stroke(s * .006f))
            drawArc(Color(0xFFB6F3FF).copy(alpha = .82f), 218f, 105f, false,
                Offset(c.x - r, c.y - r), Size(r * 2f, r * 2f),
                style = Stroke(s * .009f, cap = StrokeCap.Round), blendMode = BlendMode.Plus)
        }
    }
}

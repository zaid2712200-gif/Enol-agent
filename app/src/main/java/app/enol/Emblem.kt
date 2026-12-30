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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

private const val TURN = 6.2831855f

/** Resource id of an exported animation (res/drawable-nodpi/enol_<mood>.gif or .webp), or 0. */
fun artResource(context: android.content.Context, mood: Mood): Int =
    context.resources.getIdentifier("enol_${mood.name.lowercase()}", "drawable", context.packageName)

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
    val context = LocalContext.current
    val external = if (Look.external)
        artResource(context, mood).takeIf { it != 0 } ?: artResource(context, Mood.IDLE)
    else 0
    if (external != 0) ExternalArt(external, modifier) else LiveEmblem(mood, talking, modifier, badge)
}

/** Higgsfield or Canva export: animated GIF or WebP, cropped to a circle. */
@Composable
private fun ExternalArt(id: Int, modifier: Modifier) {
    val play = Look.animate
    Box(modifier) {
        AndroidView(
            factory = { ImageView(it).apply { scaleType = ImageView.ScaleType.CENTER_CROP } },
            modifier = Modifier.fillMaxSize().clip(CircleShape),
            update = { view ->
                if (view.tag != id) {
                    view.tag = id
                    view.setImageDrawable(runCatching {
                        ImageDecoder.decodeDrawable(ImageDecoder.createSource(view.resources, id))
                    }.getOrNull())
                }
                (view.drawable as? AnimatedImageDrawable)?.let {
                    it.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE
                    if (play) it.start() else it.stop()
                }
            })
    }
}

/** Built-in character: tilting art with a face, and particles orbiting in front of and behind it. */
@Composable
private fun LiveEmblem(mood: Mood, talking: Boolean, modifier: Modifier, badge: Boolean) {
    val period = when (mood) {
        Mood.IDLE -> 9000
        Mood.SAD -> 7000
        Mood.LISTENING -> 3000
        Mood.THINKING -> 1800
        Mood.SPEAKING -> 3600
        Mood.COME, Mood.LAUGH -> 2400
        Mood.ANGRY -> 2000
    }
    val phase = rememberPhase(Look.animate, period)
    // Colors blend from one mood to the next.
    val accent by animateColorAsState(when (mood) {
        Mood.IDLE -> Sky
        Mood.COME -> Good
        Mood.LAUGH -> Color(0xFFFBBF24)
        Mood.SAD -> Color(0xFF60A5FA)
        Mood.ANGRY -> Bad
        Mood.LISTENING -> Color(0xFF22F5C8)
        Mood.SPEAKING -> Color(0xFFE879F9)
        Mood.THINKING -> Violet
    }, if (Look.animate) tween(450) else snap(), label = "accent")
    val listening = mood == Mood.LISTENING
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val s = size.minDimension
            val p = phase.value
            val loud = if (Look.animate && listening) ChatStore.level else 0f
            val breathe = .5f + .5f * sin(p)
            drawCircle(Brush.radialGradient(
                listOf(accent.copy(alpha = .22f + .18f * breathe + .3f * loud), Color.Transparent),
                center, s / 2), s / 2)
            if (badge) {
                drawCircle(Panel, s * .43f)
                drawCircle(accent, s * .43f, style = Stroke(s * .022f))
            }
            if (listening || talking) {
                for (i in 0..2) {
                    val grow = (p / TURN + i / 3f) % 1f
                    drawCircle(accent.copy(alpha = (1f - grow) * .55f),
                        s * (.28f + .22f * grow + .05f * loud), style = Stroke(s * .012f))
                }
                // Equalizer ring: follows your voice while listening, pulses while speaking.
                for (i in 0 until 36) {
                    val a = i * TURN / 36
                    val wave = abs(sin(p * 3 + i * .7f))
                    val power = if (listening) loud * (.4f + .6f * wave) else wave * .7f
                    val out = Offset(cos(a), sin(a))
                    drawLine(accent.copy(alpha = .85f), center + out * (s * .44f),
                        center + out * (s * (.455f + .045f * power)), s * .014f, StrokeCap.Round)
                }
            }
            if (mood == Mood.THINKING) {
                val box = Size(s * .9f, s * .9f)
                val corner = Offset(center.x - box.width / 2, center.y - box.height / 2)
                val start = p * 360f / TURN
                drawArc(accent, start, 100f, false, corner, box, style = Stroke(s * .03f, cap = StrokeCap.Round))
                drawArc(Sky, start + 180f, 60f, false, corner, box, style = Stroke(s * .02f, cap = StrokeCap.Round))
            }
            for (i in 0..2) rotate(i * 60f + p * 360f / TURN) {
                drawOval(accent.copy(alpha = .45f), Offset(center.x - s * .46f, center.y - s * .17f),
                    Size(s * .92f, s * .34f), style = Stroke(s * .008f))
            }
            particles(p, s, accent, front = false)
        }
        // Art and face move together.
        Box(Modifier.fillMaxSize().padding(if (badge) 6.dp else 0.dp).graphicsLayer {
            val p = phase.value
            val live = Look.animate
            rotationY = sin(p) * 14f
            rotationX = cos(p) * 6f
            val k = 1f + .03f * sin(p * 2) + if (live && listening) ChatStore.level * .1f else 0f
            scaleX = k
            scaleY = k
            translationY = when {
                !live -> 0f
                mood == Mood.COME || mood == Mood.LAUGH -> -abs(sin(p * 4)) * size.height * .07f
                mood == Mood.SAD -> size.height * .05f
                mood == Mood.IDLE -> sin(p) * size.height * .02f
                else -> 0f
            }
            translationX = if (live && mood == Mood.ANGRY) sin(p * 18) * size.width * .02f else 0f
            cameraDistance = 14f * density
        }) {
            Image(painterResource(R.drawable.enol_art), contentDescription = "Enol", modifier = Modifier.fillMaxSize())
            Canvas(Modifier.fillMaxSize()) { face(mood, talking, phase.value, accent) }
        }
        Canvas(Modifier.fillMaxSize()) { particles(phase.value, size.minDimension, accent, front = true) }
    }
}

/** A small visor over the art's core: eyes, brows and mouth carry the expression. */
private fun DrawScope.face(mood: Mood, talking: Boolean, p: Float, accent: Color) {
    val s = size.minDimension
    val c = center
    val pen = Stroke(s * .026f, cap = StrokeCap.Round)
    fun at(x: Float, y: Float) = c + Offset(x * s, y * s)
    fun line(x1: Float, y1: Float, x2: Float, y2: Float) =
        drawLine(Color.White, at(x1, y1), at(x2, y2), pen.width, StrokeCap.Round)
    fun arc(x: Float, y: Float, w: Float, h: Float, start: Float, sweep: Float) =
        drawArc(Color.White, start, sweep, false, at(x - w / 2, y - h / 2), Size(w * s, h * s), style = pen)

    drawCircle(Color.Black.copy(alpha = .88f), s * .21f, c)
    drawCircle(accent, s * .21f, c, style = Stroke(s * .016f))

    val blink = mood == Mood.IDLE && Look.animate && p < .12f
    for (side in listOf(-1f, 1f)) {
        val x = side * .08f
        when {
            blink -> line(x - .03f, -.04f, x + .03f, -.04f)
            mood == Mood.LAUGH -> arc(x, -.03f, .07f, .06f, 180f, 180f)
            mood == Mood.THINKING -> drawCircle(Color.White, s * .025f, at(x + .02f, -.07f))
            mood == Mood.LISTENING || mood == Mood.COME -> drawCircle(Color.White, s * .037f, at(x, -.045f))
            mood == Mood.SAD || mood == Mood.ANGRY -> drawCircle(Color.White, s * .022f, at(x, -.025f))
            else -> drawCircle(Color.White, s * .028f, at(x, -.04f))
        }
        // Inner brow ends rise when sad and drop when angry.
        if (mood == Mood.SAD) line(side * .04f, -.11f, side * .12f, -.07f)
        if (mood == Mood.ANGRY) line(side * .03f, -.06f, side * .12f, -.11f)
    }

    val open = if (talking && Look.animate) abs(sin(p * 14)) else .4f
    when {
        talking -> drawOval(Color.White, at(-.045f, .075f - .03f * open), Size(.09f * s, (.015f + .06f * open) * s))
        mood == Mood.LAUGH || mood == Mood.COME ->
            drawArc(Color.White, 0f, 180f, true, at(-.07f, .02f), Size(.14f * s, .12f * s))
        mood == Mood.SAD -> arc(0f, .11f, .1f, .07f, 200f, 140f)
        mood == Mood.ANGRY -> line(-.05f, .09f, .05f, .09f)
        mood == Mood.LISTENING -> drawCircle(Color.White, s * .027f, at(0f, .085f), style = pen)
        mood == Mood.THINKING -> line(-.035f, .085f, .035f, .075f)
        else -> arc(0f, .055f, .1f, .07f, 20f, 140f)
    }
}

/** Three tilted orbits; depth changes each particle's size and layer. */
private fun DrawScope.particles(p: Float, s: Float, accent: Color, front: Boolean) {
    for (orbit in 0..2) {
        val tilt = orbit * TURN / 6f - .5f
        for (i in 0..1) {
            val a = p * (if (orbit == 1) -1 else 1) + i * TURN / 2 + orbit * 1.3f
            val depth = sin(a)
            if ((depth >= 0f) != front) continue
            val x = cos(a) * s * .44f
            val y = depth * s * .15f
            val at = center + Offset(x * cos(tilt) - y * sin(tilt), x * sin(tilt) + y * cos(tilt))
            val radius = s * (.016f + .008f * depth)
            drawCircle(accent.copy(alpha = .25f), radius * 2.4f, at)
            drawCircle(Color.White.copy(alpha = .65f + .3f * depth), radius, at)
        }
    }
}

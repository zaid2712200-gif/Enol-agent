package app.enol

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button

/** One thing on screen that can be tapped, typed into or read. */
data class Item(val node: AccessibilityNodeInfo, val label: String, val box: Rect, val edit: Boolean, val tap: Boolean)

/** Screen control with a visible mouse pointer. All calls on the main thread. */
class ControlService : AccessibilityService() {
    companion object {
        var instance: ControlService? = null
            private set
    }

    private val wm by lazy { getSystemService(Context.WINDOW_SERVICE) as WindowManager }
    private var cursor: View? = null
    private var stop: View? = null
    private var x = 200f
    private var y = 400f

    override fun onServiceConnected() { instance = this }
    override fun onDestroy() { hide(); instance = null; super.onDestroy() }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    private fun params(w: Int, h: Int, flags: Int) = WindowManager.LayoutParams(
        w, h, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT)

    /** Shows the pointer and a stop button. */
    fun show(onStop: () -> Unit) {
        hide()
        val size = (32 * resources.displayMetrics.density).toInt()
        val arrow = object : View(this) {
            private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            override fun onDraw(canvas: Canvas) {
                val s = width.toFloat()
                val p = Path().apply {
                    moveTo(2f, 2f); lineTo(2f, s * .8f); lineTo(s * .24f, s * .6f); lineTo(s * .4f, s * .95f)
                    lineTo(s * .56f, s * .88f); lineTo(s * .4f, s * .55f); lineTo(s * .7f, s * .55f); close()
                }
                paint.style = Paint.Style.FILL; paint.color = 0xFF1677FF.toInt(); canvas.drawPath(p, paint)
                paint.style = Paint.Style.STROKE; paint.strokeWidth = s * .06f; paint.color = -1; canvas.drawPath(p, paint)
            }
        }
        val at = params(size, size, WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
        at.gravity = Gravity.TOP or Gravity.LEFT
        at.x = x.toInt(); at.y = y.toInt()
        wm.addView(arrow, at)
        cursor = arrow
        val button = Button(this).apply { text = "إيقاف"; setOnClickListener { onStop() } }
        val top = params(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, 0)
        top.gravity = Gravity.BOTTOM or Gravity.LEFT
        top.y = (90 * resources.displayMetrics.density).toInt()
        wm.addView(button, top)
        stop = button
    }

    fun hide() {
        cursor?.let { runCatching { wm.removeView(it) } }
        stop?.let { runCatching { wm.removeView(it) } }
        cursor = null
        stop = null
    }

    /** Glides the pointer to a point, then runs [then]. */
    fun point(tx: Float, ty: Float, then: () -> Unit) {
        val view = cursor ?: return then()
        val at = view.layoutParams as WindowManager.LayoutParams
        val fx = x
        val fy = y
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 450
            addUpdateListener {
                val t = it.animatedValue as Float
                x = fx + (tx - fx) * t
                y = fy + (ty - fy) * t
                at.x = x.toInt(); at.y = y.toInt()
                if (view.isAttachedToWindow) wm.updateViewLayout(view, at)
            }
            start()
        }
        view.postDelayed(then, 500)
    }

    private fun gesture(path: Path, millis: Long) {
        dispatchGesture(GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, millis)).build(), null, null)
    }

    fun tap(px: Float, py: Float) = gesture(Path().apply { moveTo(px, py) }, 60)

    fun swipe(direction: String) {
        val w = resources.displayMetrics.widthPixels.toFloat()
        val h = resources.displayMetrics.heightPixels.toFloat()
        val (a, b) = when (direction) {
            "down" -> (w / 2 to h * .3f) to (w / 2 to h * .75f)
            "left" -> (w * .85f to h / 2) to (w * .15f to h / 2)
            "right" -> (w * .15f to h / 2) to (w * .85f to h / 2)
            else -> (w / 2 to h * .75f) to (w / 2 to h * .3f)
        }
        gesture(Path().apply { moveTo(a.first, a.second); lineTo(b.first, b.second) }, 300)
    }

    fun type(item: Item, text: String) {
        item.node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        })
    }

    /** The visible screen. Password fields are never read. */
    fun items(): List<Item> {
        val out = mutableListOf<Item>()
        fun inner(n: AccessibilityNodeInfo, depth: Int): String {
            val own = (n.text ?: n.contentDescription)?.toString().orEmpty()
            if (own.isNotBlank() || depth > 3) return own
            return (0 until n.childCount).mapNotNull { n.getChild(it) }
                .map { if (it.isPassword) "" else inner(it, depth + 1) }.filter { it.isNotBlank() }
                .take(3).joinToString(" ")
        }
        fun walk(n: AccessibilityNodeInfo) {
            if (out.size >= 60 || n.isPassword) return
            val label = if (n.isClickable || n.isEditable) inner(n, 0)
                else (n.text ?: n.contentDescription)?.toString().orEmpty()
            if (n.isVisibleToUser && (n.isClickable || n.isEditable || label.isNotBlank())) {
                val box = Rect().also { n.getBoundsInScreen(it) }
                if (!box.isEmpty) out.add(Item(n, label.replace('\n', ' ').take(80), box, n.isEditable, n.isClickable))
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { walk(it) }
        }
        rootInActiveWindow?.let { walk(it) }
        return out
    }
}

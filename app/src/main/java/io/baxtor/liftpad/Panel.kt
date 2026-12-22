package io.baxtor.liftpad

import android.content.Context
import android.graphics.*
import android.view.MotionEvent
import android.view.View
import kotlin.math.*

internal val bg = 0xff0b1119.toInt()
internal val slate = 0xff141f2b.toInt()
internal val edge = 0xff2a3b4c.toInt()
internal val light = 0xfff2f6fb.toInt()
internal val muted = 0xffa0b4c8.toInt()
internal val mint = 0xff73e4ca.toInt()
internal val blue = 0xff88bfff.toInt()
internal val amber = 0xffffbd70.toInt()

/** The touch fallback is for local preview only. Never an input to the transmitter. */
class Panel(context: Context, private val simulate: (Pad) -> Unit) : View(context) {
    var pad = Pad()
        set(value) { field = value; invalidate() }
    var canSimulate = true
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val font = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val d = resources.displayMetrics.density
    private var target = -1
    private val h get() = height / d
    private val w get() = width / d
    private val radius get() = min(w * .175f, (h - 71f) / 2)
    private val mid get() = h * .5f + 8f
    private fun cx(right: Boolean) = w * (if (right) .724f else .276f)
    private fun ink(color: Int, width: Float = 0f): Paint {
        p.color = color
        p.style = if (width > 0f) Paint.Style.STROKE else Paint.Style.FILL
        p.strokeWidth = width
        p.strokeCap = Paint.Cap.ROUND
        return p
    }
    private fun Canvas.label(text: String, x: Float, y: Float, size: Float, color: Int) {
        p.typeface = font
        p.textSize = size
        p.textAlign = Paint.Align.CENTER
        drawText(text, x, y, ink(color))
    }
    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        c.save()
        c.scale(d, d)
        for (right in listOf(false, true)) {
            val color = if (right) blue else mint
            val x = cx(right)
            val y = mid
            val r = radius
            val sx = if (right) pad.rightX else pad.leftX
            val sy = if (right) pad.rightY else pad.leftY
            val strength = hypot(sx, sy).coerceAtLeast(1f)
            val dx = sx / strength * r
            val dy = sy / strength * r
            c.label(if (right) "TURN" else "MOVE", x, 24f, 11f, color)
            c.drawCircle(x, y, r, ink(bg))
            for (i in 0..31) {
                val a = (i * PI / 16).toFloat()
                val inside = r - if (i % 4 == 0) 6f else 3f
                c.drawLine(x + inside * cos(a), y + inside * sin(a), x + r * cos(a), y + r * sin(a),
                    ink(if (i % 8 == 0) muted else edge, 1.3f))
            }
            c.drawCircle(x, y, r, ink(edge, 1.3f))
            c.drawCircle(x, y, r * .52f, ink(edge, .9f))
            c.drawLine(x-r+8, y, x+r-8, y, ink(if (right) 0xff426789.toInt() else edge, 1f))
            c.drawLine(x, y-r+8, x, y+r-8, ink(edge, 1f))
            c.drawLine(x, y, x+dx, y+dy, ink(color, 2f))
            c.drawCircle(x+dx, y+dy, 13f, ink((color and 0xffffff) or 0x38000000))
            c.drawCircle(x+dx, y+dy, 6.5f, ink(color))
            val tx = if (right) w-19 else 19f
            val value = if (right) pad.r2 else pad.l2
            c.label(if (right) "R2" else "L2", tx, 24f, 11f, muted)
            c.drawLine(tx,y-r,tx,y+r,ink(edge,7f))
            if (value > 0f) c.drawLine(tx, y+r, tx, y+r-2*r*value, ink(color,7f))
            c.label(if (right) "Up" else "Down", tx, h-12, 10f, muted)
            c.label(if (right) "Right stick" else "Left stick", x, h-12, 11f, muted)
        }
        c.restore()
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!canSimulate) return false
        val x = e.x/d
        val y = e.y/d
        if (e.actionMasked == MotionEvent.ACTION_DOWN) {
            parent.requestDisallowInterceptTouchEvent(true)
            target = when {
                x < w*.10f -> 0
                x > w*.90f -> 3
                x < w*.50f -> 1
                else -> 2
            }
        }
        if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL ||
            e.actionMasked == MotionEvent.ACTION_POINTER_DOWN) {
            target = -1
            simulate(Pad())
            parent.requestDisallowInterceptTouchEvent(false)
            if (e.actionMasked == MotionEvent.ACTION_UP) performClick()
            return true
        }
        if (target < 0) return true
        val v = ((mid + radius - y) / (2 * radius)).coerceIn(0f, 1f)
        val dx = ((x - cx(target == 2)) / radius).coerceIn(-1f, 1f)
        val dy = ((y - mid) / radius).coerceIn(-1f, 1f)
        simulate(when (target) {
            0 -> Pad(l2 = v)
            1 -> Pad(leftX = dx, leftY = dy)
            2 -> Pad(rightX = dx, rightY = dy)
            else -> Pad(r2 = v)
        })
        return true
    }
    override fun performClick(): Boolean { super.performClick(); return true }
}

class Meter(context: Context, private val color: Int) : View(context) {
    var level = 0f
        set(v) { field = v; invalidate() }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(canvas: Canvas) {
        val mid = width * .5f
        val y = height * .5f
        val d = resources.displayMetrics.density
        paint.strokeCap = Paint.Cap.ROUND
        paint.color = edge
        paint.strokeWidth = 6f*d
        canvas.drawLine(4*d, y, width-4*d, y, paint)
        paint.color = color
        if (abs(level) > .001f) canvas.drawLine(mid, y, mid+level*(mid-4*d), y, paint)
        paint.color = light
        paint.strokeWidth = 1.6f*d
        canvas.drawLine(mid, y-6*d, mid, y+6*d, paint)
    }
}

package io.baxtor.liftpad

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.View

/** Offline practice only. Preview points cannot be sent through the motor link. */
internal class StickTraceView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Path()
    private val dp = resources.displayMetrics.density
    private var points = emptyList<PreviewPoint>()
    private var axes = listOf("Horizontal", "Vertical")

    init { contentDescription = "Waiting for right stick movement" }

    fun show(trace: List<PreviewPoint>) {
        if (trace === points) return
        points = trace
        fun range(name: String, values: List<Int>): String {
            if (values.isEmpty()) return name
            val lo = values.min()
            val hi = values.max()
            return if (lo == hi) "$name   $lo" else "$name   ${lo}–$hi"
        }
        axes = listOf(range("Horizontal",trace.map { it.a }),range("Vertical",trace.map { it.c }))
        contentDescription = "${trace.size} samples. ${axes.joinToString(". ")}"
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        val r = minOf(height * .42f,width * .17f)
        val x = r+6*dp
        val y = height*.5f
        val textX = 2*x+8*dp
        paint.style = Paint.Style.FILL
        paint.color = 0xff0a1219.toInt()
        c.drawCircle(x,y,r,paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.3f*dp
        paint.color = 0xff395369.toInt()
        c.drawCircle(x,y,r,paint)
        c.drawLine(x-r,y,x+r,y,paint)
        c.drawLine(x,y-r,x,y+r,paint)
        paint.color = 0xff7cbcff.toInt()
        paint.strokeWidth = 2*dp
        paint.strokeJoin = Paint.Join.ROUND
        line.reset()
        var lastX = x
        var lastY = y
        for ((i,p) in points.withIndex()) {
            lastX = x + (p.a-128)*r/DirectionCheck.A_LIMIT
            lastY = y - (p.c-128)*r/DirectionCheck.C_LIMIT
            if (i==0) line.moveTo(lastX,lastY) else line.lineTo(lastX,lastY)
        }
        c.drawPath(line,paint)
        paint.style = Paint.Style.FILL
        paint.color = 0xff75dfce.toInt()
        c.drawCircle(lastX,lastY,4.5f*dp,paint)
        paint.textSize = minOf(13f*dp,(width-textX)/10.8f)
        paint.isFakeBoldText = true
        c.drawText("RIGHT STICK",textX,y-19*dp,paint)
        paint.isFakeBoldText = false
        paint.color = 0xffe3edf6.toInt()
        c.drawText(axes[0],textX,y+5*dp,paint)
        c.drawText(axes[1],textX,y+26*dp,paint)
    }
}

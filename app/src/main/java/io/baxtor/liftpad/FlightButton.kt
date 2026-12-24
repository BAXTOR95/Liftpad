package io.baxtor.liftpad

import android.content.Context
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.view.Gravity
import android.widget.Button
import kotlin.math.roundToInt

/** Vector icons keep the cockpit independent of manufacturer-specific button fonts. */
internal class FlightButton(context:Context, val glyph:Glyph, name:String, label:String="", base:Int=0xc4101a2b.toInt(),
                           color:Int=Color.WHITE, private val scale:Float):Button(context) {
    enum class Glyph { BACK, LINK, GUIDE, CONNECT, SCREEN, LENS, ROTATE, LIGHT, HUD, CROSS, STOP, STICK, SAVE }
    private val ink=Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style=Paint.Style.STROKE
        strokeCap=Paint.Cap.ROUND
        strokeJoin=Paint.Join.ROUND
        strokeWidth=1.8f
    }
    init {
        contentDescription=name
        text=label
        typeface=Typeface.create("sans-serif-medium",Typeface.NORMAL)
        isAllCaps=false
        minWidth=0
        minimumWidth=0
        minHeight=0
        minimumHeight=0
        gravity=Gravity.CENTER
        setTextColor(color)
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,13*scale)
        maxLines=1
        setPadding(if (label.isEmpty()) 0 else (24*scale).roundToInt(),0,0,0)
        stateListAnimator=null
        isFocusable=false
        background=RippleDrawable(ColorStateList.valueOf(0x40ffffff),GradientDrawable().apply {
            cornerRadius=12*scale
            setColor(base)
            setStroke(scale.roundToInt().coerceAtLeast(1),0x35ffffff)
        },null)
    }

    override fun onDraw(c:Canvas) {
        c.save()
        super.onDraw(c)
        c.restore()
        ink.color=currentTextColor
        c.save()
        c.translate(scrollX.toFloat(),scrollY.toFloat())
        c.translate(if(text.isEmpty()) width/2f else 20*scale,height/2f)
        c.scale(scale,scale)
        val p=ink
        fun line(a:Float,b:Float,x:Float,y:Float)=c.drawLine(a,b,x,y,p)
        fun arrow(x:Float,y:Float,s:Float) {
            line(x-s,y-s,x,y)
            line(x,y,x-s,y+s)
        }
        when(glyph) {
            Glyph.BACK -> { line(-7f,0f,7f,0f); arrow(-7f,0f,-6f) }
            Glyph.LINK -> {
                c.drawArc(-13f,-2f,13f,24f,224f,92f,false,p)
                c.drawArc(-8f,3f,8f,19f,224f,92f,false,p)
                c.drawCircle(0f,7f,1f,p)
            }
            Glyph.CONNECT -> {
                line(0f,-9f,0f,-1f)
                c.drawArc(-8f,-8f,8f,8f,-55f,290f,false,p)
            }
            Glyph.GUIDE -> {
                c.drawRoundRect(-10f,-6f,10f,6f,4f,4f,p)
                line(-6f,0f,-2f,0f); line(-4f,-2f,-4f,2f)
                line(3f,1f,3.5f,1f); line(6f,-1f,6.5f,-1f)
            }
            Glyph.SCREEN -> {
                repeat(4) { c.rotate(90f); line(-8f,-3f,-8f,-8f); line(-8f,-8f,-3f,-8f) }
                c.drawRoundRect(-4.5f,-2.5f,4.5f,2.5f,1f,1f,p)
            }
            Glyph.LENS -> {
                c.drawCircle(0f,0f,3.2f,p)
                repeat(2) {
                    c.drawArc(-8.5f,-8.5f,8.5f,8.5f,189f,137f,false,p)
                    line(7.4f,-4.4f,7.4f,-9f); line(7.4f,-4.4f,3f,-4.4f)
                    c.rotate(180f)
                }
            }
            Glyph.ROTATE -> {
                c.drawArc(-8f,-8f,8f,8f,-165f,301f,false,p)
                line(-8f,-2f,-8f,-7f)
                line(-8f,-2f,-3f,-2f)
                c.drawRoundRect(-2.7f,-1.2f,3.6f,2.8f,.8f,.8f,p)
            }
            Glyph.LIGHT -> {
                c.drawCircle(0f,0f,4.3f,p)
                repeat(8) { line(0f,7.4f,0f,9.4f); c.rotate(45f) }
            }
            Glyph.HUD -> {
                c.drawCircle(0f,0f,6.2f,p)
                repeat(4) { line(0f,4f,0f,9.5f); c.rotate(90f) }
            }
            Glyph.CROSS -> { line(-5f,-5f,5f,5f); line(5f,-5f,-5f,5f) }
            Glyph.STOP -> c.drawCircle(0f,0f,6.5f,p)
            Glyph.STICK -> {
                c.drawCircle(0f,0f,8.4f,p)
                c.drawCircle(1.5f,-1.5f,3.4f,p)
            }
            Glyph.SAVE -> {
                line(0f,-8f,0f,3f)
                line(-4f,-1f,0f,3f); line(0f,3f,4f,-1f)
                line(-7f,7f,7f,7f)
            }
        }
        c.restore()
    }
}

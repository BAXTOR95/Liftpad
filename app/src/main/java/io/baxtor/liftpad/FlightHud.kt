package io.baxtor.liftpad

import android.content.Context
import android.graphics.*
import android.view.View
import kotlin.math.*

internal enum class FlightView { OFFLINE, WAIT, VIDEO, LOST, CLOSING }

internal data class HudData(
    val view: FlightView = FlightView.OFFLINE,
    val picture: Picture? = null,
    val input: Motion = Motion(),
    val status: FlightStatus = FlightStatus(),
    val hasPad: Boolean = false,
    val fps: Int = 0,
    val age: Int = 0,
    val seconds: Long = 0,
    val compact: Boolean = false,
    val fill: Boolean = true,
    val invert: Boolean = false,
    val boost: Boolean = false,
    val message: String = "",
    val rightX: Float = 0f,
    val rightUp: Float = 0f,
    val layout: FlightLayout = FlightLayout.GAME
)

/** No flight telemetry is inferred from the controls. The ladders are stick and
 * trigger indicators, and the only photographed content is a current camera frame. */
internal class FlightHud(context: Context): View(context) {
    private val white = Color.WHITE
    private val pink = 0xffff93bd.toInt()
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val imagePaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
    private val family = Typeface.create("sans-serif-medium",Typeface.NORMAL)
    private val mono = Typeface.create("monospace",Typeface.BOLD)
    private val bright = ColorMatrixColorFilter(floatArrayOf(
        1.14f,-.04f,-.02f,0f,9f,
        -.02f,1.12f,-.02f,0f,9f,
        -.02f,-.04f,1.14f,0f,9f,
        0f,0f,0f,1f,0f))
    private val backdrop = lazy { PracticeScene.draw() }
    private var shade: Shader? = null
    private val frame = RectF()
    private val path = Path()
    private var d = resources.displayMetrics.density
    var data = HudData()
        set(value) {
            if (value == field) return
            field = value
            invalidate()
        }
    var padLeft = 0
    var padRight = 0

    override fun onSizeChanged(w:Int,h:Int,oldw:Int,oldh:Int) {
        d = min(resources.displayMetrics.density,min(w/565f,h/282f)).coerceAtLeast(.6f)
        shade = LinearGradient(0f,0f,0f,h.toFloat(),intArrayOf(0xac061122.toInt(),0x00040813,
            0x00040813,0xc9040b1a.toInt()),floatArrayOf(0f,.26f,.66f,1f),Shader.TileMode.CLAMP)
    }

    private fun ink(col:Int,stroke:Float=0f):Paint {
        p.color=col
        p.style=if(stroke>0) Paint.Style.STROKE else Paint.Style.FILL
        p.strokeWidth=stroke*d
        return p
    }
    private fun text(c:Canvas,s:String,x:Float,y:Float,size:Float,col:Int,number:Boolean=false) {
        p.typeface=if(number) mono else family
        p.textSize=size*d
        p.letterSpacing=if (number) .015f else .05f
        p.textAlign=Paint.Align.CENTER
        c.drawText(s,x,y-(p.ascent()+p.descent())*.5f,ink(col))
    }
    private fun tag(c:Canvas,x:Float,y:Float,w:Float,h:Float,color:Int=0xad061020.toInt()) {
        val f=w*d*.5f
        val g=h*d*.5f
        c.drawRoundRect(x-f,y-g,x+f,y+g,6*d,6*d,ink(color))
    }
    private fun tape(c:Canvas,x:Float,y:Float,span:Float,dir:Int,title:String,amount:Float,col:Int) {
        val step=span/10
        val dx=d*dir
        for (i in -10..10) {
            val len=if(i%5==0) 13 else 6
            val yy=y+step*i
            c.drawLine(x,yy,x-dx*len,yy,ink(0x82010a11.toInt(),3.5f))
            c.drawLine(x,yy,x-dx*len,yy,ink(if(i%5==0) white else 0xebfffffa.toInt(),1.65f))
        }
        val pos=y-span*amount
        path.reset()
        path.moveTo(x+dx*2,pos)
        path.lineTo(x+dx*9,pos-d*4.5f)
        path.lineTo(x+dx*9,pos+d*4.5f)
        path.close()
        c.drawPath(path,ink(0xff172233.toInt(),2.4f))
        c.drawPath(path,ink(if(abs(amount)>.01f) col else white,1.55f))
        if (data.compact) return
        val value=(amount*100).roundToInt()
        val v=if(value>0) "+$value" else value.toString()
        tag(c,x-dx*6,y-span-14*d,44f,16f)
        text(c,title,x-dx*6,y-span-14*d,9f,white)
        tag(c,x-dx*38,pos,36f,19f)
        text(c,v,x-dx*38,pos,11f,if (value!=0) col else white,true)
    }

    private fun renderImage(c:Canvas,w:Float,h:Float) {
        c.drawColor(0xff07101d.toInt())
        val offline = data.view == FlightView.OFFLINE
        val image = if (offline) backdrop.value else data.picture?.bitmap ?: return
        val sx=w/image.width
        val sy=h/image.height
        val scale=if(offline || data.fill) max(sx,sy) else min(sx,sy)
        val halfW=image.width*scale*.5f
        val halfH=image.height*scale*.5f
        frame.set(w*.5f-halfW,h*.5f-halfH,w*.5f+halfW,h*.5f+halfH)
        imagePaint.colorFilter=if (data.boost) bright else null
        c.save()
        if (!offline && data.invert) c.rotate(180f,w*.5f,h*.5f)
        c.drawBitmap(image,null,frame,imagePaint)
        c.restore()
        p.shader=shade
        c.drawRect(0f,0f,w,h,ink(white))
        p.shader=null
    }

    /** Show received right-stick travel even during a stop. Only the numeric
     * readout is taken from the packet builder. It never implies reception. */
    private fun stickScope(c:Canvas,x:Float,y:Float,span:Float,direct:Boolean) {
        val radius=min(65*d,span*.73f)
        val accent=if (direct) mint else muted
        c.drawCircle(x,y,radius,ink(0x89081727.toInt()))
        c.drawCircle(x,y,radius,ink(0xc1e9f6ff.toInt(),1.3f))
        c.drawCircle(x,y,radius*.5f,ink(0x50638198,1f))
        c.save()
        repeat(24) { i ->
            val bold=i%6==0
            c.drawLine(x,y-radius,x,y-radius+(if(bold) 10 else 4)*d,
                ink(if(bold) accent else 0x9895aec8.toInt(),if(bold) 2.2f else 1f))
            c.rotate(15f,x,y)
        }
        c.restore()
        val scale=radius/max(1f,hypot(data.rightX,data.rightUp))
        val cx=x+data.rightX*scale
        val cy=y-data.rightUp*scale
        c.drawLine(x,y,cx,cy,ink(accent,1.8f))
        c.drawCircle(x,y,2*d,ink(white))
        c.drawCircle(cx,cy,12*d,ink(0xc7050f1a.toInt(),5f))
        c.drawCircle(cx,cy,12*d,ink(if(direct) pink else muted,2.6f))
        val axes=data.status.axes
        val label=if (direct) "A "+axes.a.toString().padStart(3,'0')+
                "   /   C "+axes.c.toString().padStart(3,'0') else "INPUT ONLY"
        val ty=y+radius+22*d
        tag(c,x,ty,if(direct) 145f else 102f,22f)
        text(c,label,x,ty,11f,accent,true)
    }

    override fun onDraw(c: Canvas) {
        val w=width.toFloat()
        val h=height.toFloat()
        val x=w*.5f
        val y=h*.5f
        val info=data
        val state=info.status
        val live=info.view==FlightView.VIDEO
        val demo=info.view==FlightView.OFFLINE
        val stage=state.stage
        val direct=stage==FlightStage.DIRECT
        val preview=(stage==FlightStage.CENTER || stage==FlightStage.READY) &&
            max(abs(info.rightX),abs(info.rightUp))>=.10f
        val scope=direct || (state.experiment==null && (stage.emergency || stage.landing || preview))
        val active=stage.airbornePossible || stage.emergency
        val accent=when {
            stage.emergency -> 0xffff897d.toInt()
            stage.landing || info.view==FlightView.LOST -> amber
            demo -> pink
            else -> mint
        }
        renderImage(c,w,h)
        val clock=if(active && info.seconds>=0 && !stage.emergency && !stage.landing)
            "   "+(info.seconds/60).toString().padStart(2,'0')+":"+(info.seconds%60).toString().padStart(2,'0') else ""
        val label=when {
            info.view==FlightView.CLOSING -> "CLOSING LINK"
            demo && !active -> "PRACTICE   /   OFFLINE"
            demo -> "SIM   /   "+when {
                direct -> "RIGHT STICK"
                stage.emergency -> "STOP"
                stage.landing -> "LAND"
                info.layout==FlightLayout.RC -> "RC"
                else -> "PILOT"
            }
            direct -> "RIGHT STICK LIVE"
            stage.emergency -> "STOP REQUESTED"
            stage.landing -> "LAND REQUESTED"
            state.experiment!=null -> "BENCH   /   "+state.experiment.shortName.uppercase()
            stage==FlightStage.LAUNCH -> "TAKEOFF REQUEST"
            stage==FlightStage.PILOT -> if (info.layout==FlightLayout.RC) "RC INPUT" else "PILOT INPUT"
            stage==FlightStage.READY || stage==FlightStage.HOLD -> "STANDBY"
            stage==FlightStage.CENTER -> "CENTER CONTROLS"
            info.view==FlightView.WAIT -> "CONNECTING"
            else -> "CAMERA ONLY"
        }+clock
        val labelW=32f+label.length*7.35f
        val top=32*d
        tag(c,x,top,labelW,27f)
        c.drawCircle(x-(labelW/2-13)*d,top,3.2f*d,ink(accent))
        text(c,label,x+5*d,top,11f,white,true)
        if (live && !info.compact) {
            val stats=info.picture?.let { "${it.bitmap.width}×${it.bitmap.height}  /  "+(if(info.fps==0) "··" else info.fps.toString())+" FPS  /  ${info.age} ms" }.orEmpty()
            p.setShadowLayer(d*3,0f,d,Color.BLACK)
            text(c,stats,x,top+24*d,10f,white,true)
            p.clearShadowLayer()
        }
        val span=min(h*.28f, h*.5f-91*d).coerceAtLeast(43*d)
        val stride=min(w*.169f,h*.374f)
        if ((demo || live) && scope) {
            stickScope(c,x,y-16*d,span,direct)
        } else if (demo || live) {
            tape(c,x-stride,y,span,1,"MOVE",info.input.forward,pink)
            tape(c,x+stride,y,span,-1,"LIFT",info.input.lift,mint)
            p.strokeCap=Paint.Cap.ROUND
            for (side in listOf(-1,1)) {
                c.drawLine(x+side*d*4,y,x+side*d*15,y,ink(0x66091220,3f))
                c.drawLine(x+side*d*4,y,x+side*d*15,y,ink(white,1.6f))
            }
            c.drawCircle(x,y,d*1.7f,ink(white))
            c.drawLine(x,y-5*d,x,y-2*d,ink(white,1.15f))
            if (!info.compact || abs(info.input.turn)>.01f) {
                val yy=y+span*.82f
                for (i in -5..5) {
                    val xx=x+i*8*d
                    c.drawLine(xx,yy,xx,yy+d*(if(i%5==0) 6f else 2.5f),ink(0xd8ffffff.toInt(),1.2f))
                }
                c.drawCircle(x+info.input.turn*40*d,yy-4*d,d*2.7f,ink(mint))
            }
            if (abs(info.input.strafe)+abs(info.input.forward)>.025f) {
                val xx=x+info.input.strafe*(stride-25*d)
                val yy=y-info.input.forward*(span-12*d)
                c.drawCircle(xx,yy,d*10,ink(0x68050713,3.5f))
                c.drawCircle(xx,yy,d*10,ink(pink,2.3f))
            }
            p.strokeCap=Paint.Cap.BUTT
        } else {
            text(c,when(info.view) {
                FlightView.WAIT -> "Waiting for camera"
                FlightView.LOST -> "Video interrupted"
                else -> "Closing link"
            },x,y-10*d,19f,white)
            text(c,if(stage.inControl) "Output centered" else "No current picture",x,y+14*d,12f,muted)
        }
        if (info.message.isNotEmpty()) {
            val yy=h-83*d
            p.typeface=family
            p.letterSpacing=.05f
            p.textSize=12*d
            val cap=w-(padLeft+padRight)-32*d
            val size=min(12f,12*cap/(p.measureText(info.message)+28*d))
            p.textSize=size*d
            val tw=p.measureText(info.message)/d+25f
            tag(c,x,yy,tw,26f,0xc508101d.toInt())
            text(c,info.message,x,yy,size,if(stage.emergency || stage.landing) accent else white)
            if(state.progress>0f) {
                val start=x-tw*.5f*d
                c.drawLine(start,yy+12*d,start+tw*d*state.progress,yy+12*d,ink(accent,2.2f))
            }
        }
    }
}

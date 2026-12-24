package io.baxtor.liftpad

import android.graphics.*
import kotlin.math.*
import kotlin.random.Random

/** An original coastal practice backdrop. Render once, never composite it with a camera. */
internal object PracticeScene {
    fun draw(): Bitmap {
        val bitmap = Bitmap.createBitmap(1800,900,Bitmap.Config.ARGB_8888)
        val c = Canvas(bitmap)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val rng = Random(857)
        fun rnd() = rng.nextFloat()
        fun gradient(top: Float,bottom: Float,vararg colors: Long) {
            p.shader = LinearGradient(0f,top,0f,bottom,colors.map { it.toInt() }.toIntArray(),null,Shader.TileMode.CLAMP)
            c.drawRect(0f,top,1800f,bottom,p)
            p.shader = null
        }
        fun ink(color: Long): Paint { p.color = color.toInt(); return p }
        fun rect(x:Float,y:Float,w:Float,h:Float,color:Long) = c.drawRect(x,y,x+w,y+h,ink(color))
        fun poly(color: Long,vararg points: Float) {
            val path=Path()
            path.moveTo(points[0],points[1])
            for (i in 2 until points.size step 2) path.lineTo(points[i],points[i+1])
            path.close()
            c.drawPath(path,ink(color))
        }
        fun line(x:Float,y:Float,xx:Float,yy:Float,width:Float,color:Long) {
            p.strokeWidth = width
            c.drawLine(x,y,xx,yy,ink(color))
        }
        gradient(0f,483f,0xff243d79,0xff655997,0xffbf6ca0,0xffff8b80,0xffffc07b)
        p.shader=RadialGradient(777f,389f,520f,intArrayOf(0xffffdda0.toInt(),0x86ff9760.toInt(),0x00ff8460),null,Shader.TileMode.CLAMP)
        c.drawRect(0f,0f,1800f,483f,p)
        p.shader=null
        for (i in 0..41) {
            val x=rnd()*2010-100
            val y=65+rnd()*356
            val size=40+rnd()*180
            for (j in 1..13) {
                val xx=x+rnd()*size
                val yy=y-abs(sin((xx-x)/size*PI)).toFloat()*size*.12f*rnd()
                val w=size*(.2f+rnd()*.5f)
                c.drawOval(xx-w,yy,xx+w,yy+size*.04f,ink(if(y<290) 0x0dbba4ed else 0x12ffddb7))
            }
        }
        c.drawCircle(777f,382f,75f,ink(0xffffe9ac))
        for (i in 0..7) rect(681f,392f+i*10,195f,1f+i*.5f,0xfffeae78)
        // Distant islands and a sunlit coastal skyline
        for (i in 0..177) {
            val x=i*11f
            val h=rnd()*18+sin(i*.12).toFloat()*10f+26
            rect(x,483-h,22f,h,0xffab6387)
        }
        fun tower(x:Float,y:Float,w:Float,body:Long,side:Long) {
            rect(x,y,w,488-y,body)
            rect(x+w*.72f,y,w*.28f,488-y,side)
            rect(x+w*.19f,y-6,w*.49f,8f,body)
            if (rnd()>.62f) line(x+w*.4f,y,x+w*.4f,y-22,1.8f,body)
            for (row in 0 until ((480-y)/8).toInt())
                for (col in 0 until (w*.12f).toInt()) if(rnd()>.63f)
                    rect(x+3+col*6,y+6+row*8,3.2f,2.1f,if(rnd()>.6f) 0x8bffbc85 else 0x5fc3a4d6)
        }
        repeat(2) { j ->
            for (i in 0..90) {
                val x=rnd()*1800
                val height=27f+max(0f,1-abs(x-1350f)/395)*rnd()*155+max(0f,1-abs(x-244)/262)*rnd()*100
                tower(x,482-height*(1-.32f*j),18+rnd()*44,
                    if(j==0) 0xff775181 else 0xff473f6c,if(j==0) 0xff68477c else 0xff34375d)
            }
        }
        tower(1192f,327f,50f,0xff493e69,0xff393562)
        tower(1251f,297f,48f,0xff564375,0xff38335a)
        tower(1347f,355f,38f,0xff543c69,0xff363457)
        for (i in 0..46) {
            val x=rnd()*1800
            line(x,484f,x,467f,2f,0xff43365e)
            c.drawCircle(x,466f,2.7f,ink(0xffffc591))
        }
        gradient(483f,900f,0xffeb8394,0xff6b678e,0xff2d5276,0xff102744)
        repeat(3300) {
            val y=rnd()*414
            val x=rnd()*1800
            rect(x,484+y,2+rnd()*(8+y*.26f),.7f+rnd()*1.8f,
                if(abs(x-777)<(42+y*.7)*rnd()) 0xb8ffd698 else if(rnd()<.5f) 0x49ffc09c else 0x353b316b)
        }
        // The raised road converges just beneath the crosshair.
        fun road(x:Float) = 900f+x
        fun strip(a:Float,b:Float,color:Long) = poly(color,road(a),900f,road(b),900f,
            road(b*.027f),486f,road(a*.027f),486f)
        strip(-857f,857f,0xff272743)
        strip(-773f,773f,0xff46405a)
        strip(-670f,670f,0xff373653)
        for(i in 1..2400) {
            val t=rnd()
            val x=900+(rnd()-.5f)*1470*t
            rect(x,487+t*413,3+rnd()*18,1.3f,if(rnd()<.3) 0x17e7b997 else 0x1e282233)
        }
        strip(-647f,-636f,0xffd48e82)
        strip(636f,647f,0xffc3939a)
        strip(-11f,-3f,0xfff3ab74)
        strip(3f,11f,0xfff3ab74)
        for (side in listOf(-1,1)) {
            for (i in 1..30) {
                val f=1f/i
                val t=1f/(i+.41f)
                poly(0xffbaa5aa,900+313*f*side,485+415*f,900+324*f*side,485+415*f,
                    900+324*t*side,485+415*t,900+313*t*side,485+415*t)
            }
            for (i in 1..48) {
                val t=1.18f/i
                val x=900+side*815*t
                rect(x,485+302*t,15*t,114*t,0xff2a2845)
                if(i%2==0) {
                    val y=485-183*t
                    line(x,485+378*t,x,y,8*t,0xff342849)
                    line(x,y,x-side*90*t,y-20*t,8*t,0xff342849)
                    rect(x-side*90*t-21*t,y-20*t,42*t,8*t,0xffffd5ab)
                }
            }
            for (i in listOf(303,359)) {
                line(900f,485f,900f+side*856,485f+i,11f,0xff272340)
                line(900f,483f,900f+side*856,477f+i,3f,0xffd37882)
            }
        }
        fun palm(x:Float,base:Float,size:Float,sign:Int) {
            val col = 0xff191d39L
            c.save()
            c.translate(x,base-size)
            c.scale(size/470*sign,size/470)
            val trunk=Path()
            trunk.moveTo(-6f,0f)
            trunk.quadTo(-70f,175f,-86f,470f)
            trunk.lineTo(-46f,470f)
            trunk.quadTo(-50f,225f,8f,0f)
            c.drawPath(trunk,ink(col))
            repeat(17) { n ->
                val dir = if(n%2==0) 1f else -1f
                val span = dir*(65+rnd()*161)
                val rise = (n-6)*15f+rnd()*34
                val bow = 49+rnd()*68
                fun y(t:Float) = rise*t-bow*4*t*(1-t)
                for (j in 0..31) {
                    val f=j/32f
                    val length=(12+rnd()*39)*sin(f*PI).toFloat()
                    line(f*span,y(f),(f+.033f)*span,y(f+.033f),5.5f*(1-f)+1.6f,col)
                    poly(col,f*span,y(f)-2,(f+.055f)*span,y(f+.055f),
                        f*span+length*dir*.69f,y(f)+length)
                }
            }
            c.restore()
        }
        for (s in listOf(-1,1)) for (i in 9 downTo 1) {
            val f=1f/(1+(i-1)*.72f)
            palm(900+s*((if (s<0) 798 else 736)*f+28),485+355*f,f*(if(s<0) 540+186*rnd() else 489+205*rnd()),-s)
        }
        for(i in 0..6) {
            val x=832+rnd()*189
            val y=210+rnd()*77
            val w=5+rnd()*8
            poly(0xff543455,x-w,y-3,x-3,y-2,x,y,x+5,y-4,x+w,y-4,x,y+3)
        }
        return bitmap
    }
}

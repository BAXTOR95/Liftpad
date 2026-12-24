package io.baxtor.liftpad

import android.app.AlertDialog
import android.content.pm.ActivityInfo
import android.graphics.*
import android.os.*
import android.view.*
import android.widget.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.*
import org.robolectric.shadows.ShadowAlertDialog
import java.io.File
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],shadows=[TestControllerManager::class],qualifiers="w892dp-h412dp-land-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FlightUiTest {
    private fun nodes(v:View):List<View> = listOf(v) +
        if (v is ViewGroup) (0 until v.childCount).flatMap { nodes(v.getChildAt(it)) } else emptyList()
    private fun shot(v:View,file:String) {
        val dir=System.getProperty("liftpad.screenshots") ?: return
        val b=Bitmap.createBitmap(v.width,v.height,Bitmap.Config.ARGB_8888)
        v.draw(Canvas(b))
        File(dir,"$file.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG,100,it) }
    }
    private fun waitFor(ms:Long=80) { shadowOf(Looper.getMainLooper()).idleFor(ms,TimeUnit.MILLISECONDS) }

    @Test fun homeEntryIsPrivateAndLandscape() {
        val life=Robolectric.buildActivity(MainActivity::class.java).setup()
        val a=life.get()
        val button=nodes(a.window.decorView).filterIsInstance<Button>().first { it.text=="Flight mode" }
        button.performClick()
        val target=shadowOf(a).nextStartedActivity
        assertEquals(FlightActivity::class.java.name,target.component!!.className)
        val info=a.packageManager.getActivityInfo(target.component!!,0)
        assertFalse(info.exported)
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE,info.screenOrientation)
        life.pause().stop().destroy()
    }

    @Test fun offlineControllerThroughLaunchLandingAndCut() {
        val life=Robolectric.buildActivity(FlightActivity::class.java).setup()
        life.windowFocusChanged(true)
        val a=life.get()
        val root=a.window.decorView
        val control=nodes(root).filterIsInstance<FlightHud>().single()
        fun press(code:Int,down:Boolean=true,id:Int=35) {
            val t=SystemClock.uptimeMillis()
            assertTrue(a.dispatchKeyEvent(KeyEvent(t,t,
                if (down) KeyEvent.ACTION_DOWN else KeyEvent.ACTION_UP,code,0,0,id,0,0,InputDevice.SOURCE_GAMEPAD)))
        }
        fun stick(x:Float=0f,forward:Float=0f,turn:Float=0f,up:Float=0f) {
            val axes=MotionEvent.PointerCoords().apply {
                this.x=x
                y=-forward
                setAxisValue(MotionEvent.AXIS_RX,turn)
                setAxisValue(MotionEvent.AXIS_RTRIGGER,up)
            }
            val time=SystemClock.uptimeMillis()
            val e=MotionEvent.obtain(time,time,MotionEvent.ACTION_MOVE,1,
                arrayOf(MotionEvent.PointerProperties().apply {id=0}),arrayOf(axes),
                0,0,1f,1f,35,0,InputDevice.SOURCE_JOYSTICK,0)
            a.dispatchGenericMotionEvent(e)
            e.recycle()
            waitFor()
        }
        waitFor()
        assertEquals(FlightView.OFFLINE,control.data.view)
        shot(root,"flight")
        stick()
        waitFor(1800)
        assertEquals(FlightStage.READY,control.data.status.stage)
        press(KeyEvent.KEYCODE_BUTTON_Y)
        waitFor(900)
        press(KeyEvent.KEYCODE_BUTTON_Y,false)
        waitFor(1650)
        assertEquals(FlightStage.PILOT,control.data.status.stage)
        stick(.9f,.72f,-.7f,.83f)
        val input=control.data.input
        assertTrue(input.strafe>0 && input.forward>0 && input.turn<0 && input.lift>0)
        shot(root,"flight-input")
        press(KeyEvent.KEYCODE_BUTTON_L1)
        waitFor()
        assertEquals(input.lift/2,control.data.input.lift,1e-5f)
        press(KeyEvent.KEYCODE_BUTTON_L1,false)
        press(KeyEvent.KEYCODE_BUTTON_A)
        waitFor()
        assertEquals(FlightStage.LAND,control.data.status.stage)
        press(KeyEvent.KEYCODE_BUTTON_B,id=99)
        waitFor()
        assertEquals(FlightStage.CUT,control.data.status.stage)
        assertNull(a.javaClass.getDeclaredField("link").apply {isAccessible=true}.get(a))
        life.pause().stop().destroy()
    }

    @Test fun cameraOnlyNeedsExplicitSetupAndFreshController() {
        val life=Robolectric.buildActivity(FlightActivity::class.java).setup()
        life.windowFocusChanged(true)
        val a=life.get()
        val root=a.window.decorView
        val hud=nodes(root).filterIsInstance<FlightHud>().single()
        fun button(g:FlightButton.Glyph) = nodes(root).filterIsInstance<FlightButton>().first { it.glyph==g && it.isShown }
        val pilot=FlightPilot()
        val session=FlightLink(a,pilot) { _,_ -> fail("Unexpected network access") }
        // Assign a disconnected link with a synthetic frame. Neither socket is opened.
        fun set(field:String,value:Any) { a.javaClass.getDeclaredField(field).apply {isAccessible=true}.set(a,value) }
        set("padId",35)
        set("pilot",pilot)
        set("link",session)
        val scene=PracticeScene.draw()
        val image=Bitmap.createBitmap(scene,300,0,1200,900)
        val ts=SystemClock.elapsedRealtime()
        session.feed.publish(FlightFeed.Frame(0,ts,byteArrayOf()),Picture(image,ts),ts)
        waitFor()
        assertEquals(FlightView.VIDEO,hud.data.view)
        assertEquals(FlightStage.VIEW,hud.data.status.stage)
        assertFalse(pilot.enabled)
        button(FlightButton.Glyph.ROTATE).performClick()
        waitFor()
        assertFalse(hud.data.invert)
        button(FlightButton.Glyph.SCREEN).performClick()
        waitFor()
        assertFalse(hud.data.fill)
        button(FlightButton.Glyph.LIGHT).performClick()
        waitFor()
        assertTrue(hud.data.boost)
        val enable=nodes(root).single { it.contentDescription=="Enable flight controls" }
        assertTrue(enable.isEnabled)
        enable.performClick()
        assertTrue(nodes(root).none { it is CheckBox })
        waitFor()
        assertTrue(pilot.enabled)
        repeat(25) { pilot.tick(ts+it*40,true) }
        pilot.triangle(true,ts+1000)
        repeat(43) { pilot.tick(ts+1000+it*40,true) }
        waitFor(60)
        shot(root,"test-active")
        assertTrue(button(FlightButton.Glyph.STOP).isEnabled)
        waitFor(700)
        assertNull(hud.data.picture)
        assertEquals(FlightView.LOST,hud.data.view)
        a.onInputDeviceRemoved(35)
        assertTrue(session.closing)
        life.pause().stop().destroy()
    }

    @Test fun settingsAreOptionalAndRemembered() {
        val life=Robolectric.buildActivity(FlightActivity::class.java).setup()
        life.windowFocusChanged(true)
        val a=life.get()
        val root=a.window.decorView
        waitFor()
        nodes(root).first { it.contentDescription=="Flight controls" }.performClick()
        val dialog=ShadowAlertDialog.getLatestAlertDialog()
        val options=nodes(dialog.window!!.decorView)
        assertTrue(options.none { it is CheckBox })
        val choices=options.filterIsInstance<RadioButton>()
        assertEquals(4,choices.size)
        choices[1].performClick()
        choices[3].performClick()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        waitFor()
        val prefs=a.getSharedPreferences("flight",0)
        assertTrue(prefs.getBoolean("rc",false))
        assertTrue(prefs.getBoolean("heightC",false))
        val hud=nodes(root).filterIsInstance<FlightHud>().single()
        assertEquals(FlightLayout.RC,hud.data.layout)
        life.pause().stop().destroy()
    }

    @Test fun gamepadRecoveryFromEmergencyWithNoConfirmationsOrHeldCommands() {
        val life=Robolectric.buildActivity(FlightActivity::class.java).setup()
        life.windowFocusChanged(true)
        val a=life.get()
        val root=a.window.decorView
        val hud=nodes(root).filterIsInstance<FlightHud>().single()
        val pilot=FlightPilot()
        val session=FlightLink(a,pilot) { _,_ -> fail("No network access expected") }
        fun set(field:String,value:Any) { a.javaClass.getDeclaredField(field).apply {isAccessible=true}.set(a,value) }
        set("padId",35)
        set("pilot",pilot)
        set("link",session)
        val picture=PracticeScene.draw()
        fun now()=SystemClock.elapsedRealtime()
        fun publish() {
            val t=now()
            session.feed.publish(FlightFeed.Frame(0,t,byteArrayOf()),Picture(picture,t),t)
        }
        fun step(n:Int=1) {
            repeat(n) {
                publish()
                pilot.tick(now(),true)
                waitFor(40)
            }
        }
        fun key(k:Int,down:Boolean=true) {
            val ts=SystemClock.uptimeMillis()
            a.dispatchKeyEvent(KeyEvent(ts,ts,if (down) KeyEvent.ACTION_DOWN else KeyEvent.ACTION_UP,
                k,0,0,35,0,0,InputDevice.SOURCE_GAMEPAD))
        }
        fun right(x:Float=0f,y:Float=0f) {
            val pos=MotionEvent.PointerCoords().apply {
                setAxisValue(MotionEvent.AXIS_RX,x)
                setAxisValue(MotionEvent.AXIS_RY,y)
            }
            val ts=SystemClock.uptimeMillis()
            val e=MotionEvent.obtain(ts,ts,MotionEvent.ACTION_MOVE,1,
                arrayOf(MotionEvent.PointerProperties().apply {id=0}),arrayOf(pos),
                0,0,1f,1f,35,0,InputDevice.SOURCE_JOYSTICK,0)
            a.dispatchGenericMotionEvent(e)
            e.recycle()
        }
        fun button(label:String)=nodes(root).filterIsInstance<FlightButton>().single { it.isShown && it.text==label }
        step(3)
        button("Enable controls").performClick()
        step(26)
        assertEquals(FlightStage.READY,pilot.status.stage)
        val circle=KeyEvent.KEYCODE_BUTTON_B
        val r3=KeyEvent.KEYCODE_BUTTON_THUMBR
        key(circle)
        step(26)
        key(r3)
        key(r3,false)
        step()
        assertEquals(FlightStage.STOPPED,pilot.status.stage)
        key(circle,false)
        right(.75f,-1f)
        step(2)
        assertEquals(.75f,hud.data.rightX,0f)
        assertEquals(1f,hud.data.rightUp,0f)
        assertEquals(Channels(),hud.data.status.axes)
        key(r3)
        key(r3,false)
        step()
        assertEquals(FlightStage.STOPPED,pilot.status.stage)
        right()
        step()
        key(r3)
        key(r3,false)
        step()
        assertEquals(FlightStage.DIRECT,pilot.status.stage)
        right(1f,-1f)
        step()
        assertEquals(Channels(a=170,c=255),pilot.status.axes)
        assertEquals(0,pilot.status.requests)
        assertTrue(button("STOP").isEnabled)
        button("STOP").performClick()
        step()
        assertEquals(MotorCommand.STOP,pilot.status.action)
        right()
        step(25)
        button("R3  Live stick").performClick()
        step()
        right(-1f,1f)
        step()
        assertEquals(Channels(a=86,c=1),pilot.status.axes)
        button("Land").performClick()
        right()
        step(26)
        assertEquals(FlightStage.CHECK,pilot.status.stage)
        button("End").performClick()
        assertTrue(session.closing)
        assertEquals(MotorCommand.NONE,pilot.closingCommand())
        life.pause().stop().destroy()
    }

    @Test
    @Config(qualifiers="w640dp-h320dp-land-mdpi")
    fun directStickPracticeFitsNarrowScreen() {
        val life=Robolectric.buildActivity(FlightActivity::class.java).setup()
        life.windowFocusChanged(true)
        val a=life.get()
        val root=a.window.decorView
        val pilot=a.javaClass.getDeclaredField("pilot").apply { isAccessible=true }.get(a) as FlightPilot
        fun now()=SystemClock.elapsedRealtime()
        val hud=nodes(root).filterIsInstance<FlightHud>().single()
        a.javaClass.getDeclaredField("padId").apply { isAccessible=true }.set(a,35)
        val axes=a.javaClass.getDeclaredMethod("axes",Pad::class.java,Long::class.javaPrimitiveType).apply { isAccessible=true }
        axes.invoke(a,Pad(),now())
        waitFor(1800)
        pilot.stop()
        waitFor(1750)
        fun checkButtons() {
            val rects=nodes(root).filterIsInstance<FlightButton>().filter { it.isShown }.map {
                val r=Rect()
                assertTrue(it.getGlobalVisibleRect(r))
                assertEquals(it.width,r.width())
                r
            }
            for (i in rects.indices) for(j in 0 until i) assertFalse(Rect.intersects(rects[i],rects[j]))
        }
        checkButtons()
        assertTrue(pilot.selectStick(now()))
        waitFor()
        axes.invoke(a,Pad(rightX=.65f,rightY=-.56f),now())
        waitFor()
        assertEquals(FlightStage.DIRECT,hud.data.status.stage)
        checkButtons()
        shot(root,"flight-stick")
        life.pause().stop().destroy()
    }

    @Test
    @Config(qualifiers="w640dp-h320dp-land-mdpi")
    fun smallScreen() {
        val life=Robolectric.buildActivity(FlightActivity::class.java).setup()
        life.windowFocusChanged(true)
        waitFor()
        val root=life.get().window.decorView
        shot(root,"flight-small")
        val views=nodes(root).filterIsInstance<FlightButton>().filter { it.isShown }
        for(b in views.filter { it.text.isEmpty() }) {
            val icon=Bitmap.createBitmap(b.width,b.height,Bitmap.Config.ARGB_8888)
            b.draw(Canvas(icon))
            val bright=(0 until b.width).sumOf { x ->
                (0 until b.height).count { y -> Color.red(icon.getPixel(x,y))>165 }
            }
            assertTrue("Missing "+b.glyph+" icon at "+b.scrollX,bright>8)
        }
        val rects=views.map { val r=Rect(); assertTrue(it.getGlobalVisibleRect(r)); r }
        for (i in rects.indices) for(j in 0 until i) assertFalse(Rect.intersects(rects[i],rects[j]))
        life.pause().stop().destroy()
    }

    @Test fun latestOnlyDropsOldLensAndStaleImages() {
        val feed=FlightFeed()
        val b=Bitmap.createBitmap(8,8,Bitmap.Config.ARGB_8888)
        val old=FlightFeed.Frame(0,200,byteArrayOf())
        feed.offer(old.copy(time=155))
        feed.offer(old)
        assertSame(old,feed.next(0))
        assertNull(feed.next(0))
        feed.publish(old,Picture(b,200),201)
        assertNotNull(feed.fresh(799))
        assertNull(feed.fresh(800))
        feed.offer(old)
        feed.reset()
        feed.offer(old)
        assertNull(feed.next(0))
        feed.publish(old,Picture(b,200),201)
        assertNull(feed.fresh(204))
        val fresh=old.copy(epoch=feed.current())
        feed.publish(fresh,Picture(b,200),800)
        assertNull(feed.picture)
        feed.publish(fresh,Picture(b,200),300)
        assertNotNull(feed.fresh(305))
    }

    @Test fun fitPreservesWholeFrameAndStaleDoesNotShowPracticeOrPreviousVideo() {
        val a=Robolectric.buildActivity(FlightActivity::class.java).setup()
        val hud=FlightHud(a.get())
        hud.layout(0,0,800,400)
        val dest=Bitmap.createBitmap(800,400,Bitmap.Config.ARGB_8888)
        val cam=Bitmap.createBitmap(640,480,Bitmap.Config.ARGB_8888)
        cam.eraseColor(Color.BLUE)
        Canvas(cam).drawRect(0f,0f,640f,100f,Paint().apply {color=Color.RED})
        hud.data=HudData(FlightView.VIDEO,Picture(cam,1),fill=false)
        hud.draw(Canvas(dest))
        assertEquals(Color.BLUE,dest.getPixel(550,200))
        assertNotEquals(Color.BLUE,dest.getPixel(20,200))
        assertTrue(Color.red(dest.getPixel(182,73))>160)
        hud.data=hud.data.copy(invert=true)
        hud.draw(Canvas(dest))
        assertTrue(Color.blue(dest.getPixel(182,73))>160)
        hud.data=hud.data.copy(fill=true)
        hud.draw(Canvas(dest))
        assertEquals(Color.BLUE,dest.getPixel(20,200))
        hud.data=HudData(FlightView.LOST)
        hud.draw(Canvas(dest))
        assertEquals(0xff07101d.toInt(),dest.getPixel(245,200))
        a.pause().stop().destroy()
    }
}

package io.baxtor.liftpad

import android.app.AlertDialog
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.*
import org.robolectric.shadows.InputDeviceBuilder
import org.robolectric.shadows.ShadowAlertDialog
import org.robolectric.shadows.ShadowInputManagerGlobal
import java.io.File
import java.util.concurrent.TimeUnit

// InputManagerGlobal is a framework singleton. All Android tests share this same shadow.
@Implements(className = "android.hardware.input.InputManagerGlobal", isInAndroidSdk = false)
class TestControllerManager : ShadowInputManagerGlobal() {
    private val source = InputDevice.SOURCE_JOYSTICK
    private val controller by lazy {
        InputDeviceBuilder.newBuilder().setId(35).setName("DualSense Edge Wireless Controller")
            .setExternal(true).setSources(source or InputDevice.SOURCE_GAMEPAD)
            .addMotionRange(MotionEvent.AXIS_LTRIGGER,source,0f,1f,0f,0f,0f)
            .addMotionRange(MotionEvent.AXIS_RTRIGGER,source,0f,1f,0f,0f,0f).build()
    }
    @Implementation fun getInputDevice(id:Int): InputDevice? = if(id==35) controller else null
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],shadows=[TestControllerManager::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TriggerUiTest {
    private fun nodes(view: View): List<View> = listOf(view) +
        (if(view is ViewGroup) (0 until view.childCount).flatMap { nodes(view.getChildAt(it)) } else emptyList())
    private fun shot(root:View,file:String) {
        val dir=System.getProperty("liftpad.screenshots") ?: return
        val b=Bitmap.createBitmap(root.width,root.height,Bitmap.Config.ARGB_8888)
        root.draw(Canvas(b))
        File(dir,"$file.png").outputStream().use {b.compress(Bitmap.CompressFormat.PNG,100,it)}
    }
    private fun verify(name:String) {
        val life=Robolectric.buildActivity(TriggerActivity::class.java).setup()
        life.windowFocusChanged(true)
        val a=life.get()
        val root=a.window.decorView
        val loop=shadowOf(Looper.getMainLooper())
        fun waitMs(ms:Long) = loop.idleFor(ms,TimeUnit.MILLISECONDS)
        fun view(s:String)=nodes(root).filterIsInstance<TextView>().firstOrNull { it.text.toString()==s }
        fun present(s:String)=assertTrue("Missing $s. " + nodes(root).filterIsInstance<TextView>().map{it.text},view(s)?.isShown==true)
        fun controls(r:Float=0f,l:Float=0f) {
            val axes=MotionEvent.PointerCoords().apply {
                setAxisValue(MotionEvent.AXIS_LTRIGGER,l)
                setAxisValue(MotionEvent.AXIS_RTRIGGER,r)
            }
            val now=SystemClock.uptimeMillis()
            val e=MotionEvent.obtain(now,now,MotionEvent.ACTION_MOVE,1,
                arrayOf(MotionEvent.PointerProperties().apply {id=0}),arrayOf(axes),
                0,0,1f,1f,35,0,InputDevice.SOURCE_JOYSTICK,0)
            a.dispatchGenericMotionEvent(e)
            e.recycle()
            waitMs(80)
        }
        waitMs(90)
        present("PRACTICE")
        assertFalse(view("Motor test…")!!.isEnabled)
        controls(1f)
        waitMs(800)
        assertNull(view("Release R2"))
        controls()
        present("Ready for R2")
        shot(root,name)
        assertTrue(view("Motor test…")!!.isEnabled)
        controls(1f)
        present("Keep holding R2")
        assertFalse(view("Motor test…")!!.isEnabled)
        waitMs(650)
        present("Release R2")
        controls()
        waitMs(1050)
        present("Practice at your pace")
        waitMs(8400)
        present("Practice at your pace")
        assertFalse(view("Motor test…")!!.isEnabled)
        controls(l=1f)
        waitMs(680)
        present("Landing request")
        controls()
        waitMs(1900)
        present("Ready for R2")
        view("Motor test…")!!.performClick()
        loop.idle()
        val alert=ShadowAlertDialog.getLatestAlertDialog()
        val boxes=nodes(alert.window!!.decorView).filterIsInstance<CheckBox>()
        val yes=alert.getButton(AlertDialog.BUTTON_POSITIVE)
        assertFalse(yes.isEnabled)
        boxes.first().performClick()
        assertFalse(yes.isEnabled)
        boxes.last().performClick()
        assertTrue(yes.isEnabled)
        shot(alert.window!!.decorView,name+"-confirm")
        alert.getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
        waitMs(300)
        present("PRACTICE")
        a.onInputDeviceRemoved(35)
        waitMs(100)
        assertFalse(view("Motor test…")!!.isEnabled)
        life.pause().stop().destroy()
    }
    @Test @Config(qualifiers="w412dp-h892dp-port-mdpi") fun portrait()=verify("triggers")
    @Test @Config(qualifiers="w892dp-h412dp-land-mdpi") fun landscape()=verify("triggers-land")

    @Test @Config(qualifiers="w412dp-h892dp-port-mdpi")
    fun localSummaryIsReadableAndDoesNotOfferRestart() {
        val life=Robolectric.buildActivity(TriggerActivity::class.java).setup()
        life.windowFocusChanged(true)
        val a=life.get()
        val root=a.window.decorView
        val loop=shadowOf(Looper.getMainLooper())
        val log=MotorLog()
        log.record(0,7070,7080,Wire.hello())
        log.stickCenteredAt=5240L
        var current=320L
        fun send(cmd:MotorCommand, count:Int) {
            repeat(count) {
                log.record(current,7060,7080,TriggerOutput(Phase.READY,cmd).packet())
                current+=40
            }
        }
        for (cause in listOf(LandCause.L2,LandCause.TIMER)) {
            send(MotorCommand.NONE,145)
            send(MotorCommand.TAKEOFF,25)
            send(MotorCommand.NONE,if (cause==LandCause.L2) 42 else 125)
            log.landCause=cause
            send(MotorCommand.LAND,25)
            if (cause == LandCause.L2) {
                send(MotorCommand.NONE,1)
                send(MotorCommand.LAND,25)
            }
            send(MotorCommand.NONE,32)
            log.confirmStationary(current)
        }
        send(MotorCommand.NONE,10)
        fun field(k:String,v:String) {
            a.javaClass.getDeclaredField(k).apply { isAccessible=true; set(a,v) }
        }
        field("report",log.summary(214))
        field("headline",log.headline())
        field("summary","Session ended. Keep clear and disconnect power. Liftpad can’t verify motor response.")
        loop.idleFor(200,TimeUnit.MILLISECONDS)
        val shown=nodes(root).filterIsInstance<TextView>().filter { it.isShown }
        assertTrue(shown.any { it.text=="2 runs confirmed by you" })
        val details=shown.single { it.text.contains("Mismatches  0") }
        assertTrue(details.text.contains("Takeoff  50"))
        assertTrue(details.text.contains("L2 hold"))
        assertTrue(details.text.contains("2 bursts"))
        assertTrue(details.text.contains("Startup to stick  5.24 s"))
        assertTrue(details.text.contains("6 s timer"))
        assertTrue(details.text.contains("Stop  0"))
        assertFalse(shown.any { it.text=="Motor test…" || it.text.startsWith("Stop motors") })
        val pos=IntArray(2)
        details.getLocationOnScreen(pos)
        assertTrue(pos[1]+details.height < root.height)
        shot(root,"motor-report")
        // A controller bump must not clear the only copy of a report.
        val now=SystemClock.uptimeMillis()
        val e=MotionEvent.obtain(now,now,MotionEvent.ACTION_MOVE,1,
            arrayOf(MotionEvent.PointerProperties().apply {id=0}),
            arrayOf(MotionEvent.PointerCoords().apply {setAxisValue(MotionEvent.AXIS_X,.8f)}),
            0,0,1f,1f,35,0,InputDevice.SOURCE_JOYSTICK,0)
        a.dispatchGenericMotionEvent(e)
        e.recycle()
        loop.idleFor(100,TimeUnit.MILLISECONDS)
        assertTrue(details.text.contains("Takeoff  50"))
        shown.single { it.text=="Practice offline" }.performClick()
        loop.idleFor(100,TimeUnit.MILLISECONDS)
        assertTrue(nodes(root).filterIsInstance<TextView>().any { it.isShown && it.text=="PRACTICE" })
        assertFalse(nodes(root).filterIsInstance<Button>().single { it.text=="Motor test…" }.isEnabled)
        life.pause().stop().destroy()
    }

    @Test @Config(qualifiers="w412dp-h892dp-port-mdpi")
    fun cancellationRecordsOnlyTheFirstSourceAndPreservesTheRunNumber() {
        for (first in listOf("Circle pressed","Stop button pressed",null)) {
            val life=Robolectric.buildActivity(TriggerActivity::class.java).setup()
            life.windowFocusChanged(true)
            val a=life.get()
            val root=a.window.decorView
            val run=TriggerSession(Tuning())
            val inert=BenchLink(a,Tuning(),false,run) {_,_-> fail("Unexpected network session") }
            fun set(target:Any,k:String,v:Any) {
                target.javaClass.getDeclaredField(k).apply { isAccessible=true; set(target,v) }
            }
            set(a,"id",35)
            set(a,"link",inert)
            set(run,"requested",true)
            set(run,"confirmed",1)
            set(run,"latest",TriggerOutput(Phase.VERIFY,remainingMs=1400L,round=2))
            shadowOf(Looper.getMainLooper()).idleFor(100,TimeUnit.MILLISECONDS)
            val button=nodes(root).filterIsInstance<Button>().single { it.text.startsWith("Stop motors") }
            fun circle() {
                val now=SystemClock.uptimeMillis()
                val key=KeyEvent(now,now,KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_BUTTON_B,
                    0,0,35,0,0,InputDevice.SOURCE_GAMEPAD)
                assertTrue(a.dispatchKeyEvent(key))
            }
            if (first == null) set(run,"stopAttempted",true)
            if (first=="Stop button pressed") button.performClick() else circle()
            circle()
            button.performClick()
            assertEquals(first,a.javaClass.getDeclaredField("cancelSource").apply { isAccessible=true }.get(a))
            val shown=nodes(root).filterIsInstance<TextView>().filter { it.isShown }.map {it.text.toString()}
            assertTrue(shown.toString(),"Emergency stop" in shown)
            assertTrue(shown.any { it.startsWith("Run 2") })
            assertFalse("All four motors stopped" in shown)
            life.pause().stop().destroy()
        }
    }

    @Test @Config(qualifiers="w412dp-h892dp-port-mdpi")
    fun preflightAndLandingPromptsUseDifferentClocks() {
        val life=Robolectric.buildActivity(TriggerActivity::class.java).setup()
        life.windowFocusChanged(true)
        val a=life.get()
        val root=a.window.decorView
        val loop=shadowOf(Looper.getMainLooper())
        val run=TriggerSession(Tuning())
        // Never call start(). Present frozen session snapshots without opening a socket.
        val inert=BenchLink(a,Tuning(),false,run) {_,_-> fail("Unexpected network session") }
        fun set(target:Any,k:String,v:Any) {
            target.javaClass.getDeclaredField(k).apply { isAccessible=true; set(target,v) }
        }
        set(a,"id",35)
        set(a,"link",inert)
        val testFrame=Bitmap.createBitmap(640,480,Bitmap.Config.ARGB_8888)
        testFrame.eraseColor(0xff132735.toInt())
        val pen=android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            textSize=28f
            textAlign=android.graphics.Paint.Align.CENTER
            color=0xff99b9c5.toInt()
        }
        Canvas(testFrame).drawText("Simulated camera",320f,250f,pen)
        set(inert,"decoded",72)
        set(run,"sent",158)
        fun show(output:TriggerOutput): List<String> {
            inert.picture.set(Picture(testFrame,SystemClock.elapsedRealtime()))
            set(run,"latest",output)
            loop.idleFor(100,TimeUnit.MILLISECONDS)
            return nodes(root).filterIsInstance<TextView>().filter { it.isShown }.map { it.text.toString() }
        }
        val wait=show(TriggerOutput(Phase.CHECK_STICK,remainingMs=18500))
        assertTrue(wait.contains("Wait for a steady light"))
        assertTrue(wait.any { it.contains("Setup ends in 19 s") })
        assertFalse(wait.any { it.contains("Landing timer") })
        shot(root,"light-prompt")
        set(run,"sent",273)
        set(run,"requested",true)
        val start=show(TriggerOutput(Phase.START,remainingMs=5960))
        assertTrue(start.contains("Release R2"))
        assertTrue(start.contains("Landing timer   6.0 s"))
        val active=show(TriggerOutput(Phase.ACTIVE,remainingMs=4780))
        assertTrue(active.contains("Hold L2 to land"))
        assertTrue(active.contains("Landing timer   4.8 s"))
        assertTrue(active.any { it.contains("Stop motors") })
        shot(root,"landing-prompt")
        val land=show(TriggerOutput(Phase.LAND,landCause=LandCause.L2))
        assertFalse(land.any { it.contains("Landing timer") })
        assertTrue(land.any { it.startsWith("L2 hold") })
        assertFalse("All four motors stopped" in land)
        set(a,"sample",Sample(Pad(l2=1f),SystemClock.uptimeMillis()))
        set(run,"sent",304)
        val hold=show(TriggerOutput(Phase.LAND,MotorCommand.LAND,progress=.50f,remainingMs=4500,
            landCause=LandCause.L2,landStep=LandStep.HOLD_FOR_SECOND))
        assertTrue(hold.any { it.startsWith("Keep L2 held") })
        assertTrue("Backup stop in 4.5 s" in hold)
        assertFalse("All four motors stopped" in hold)
        shot(root,"hold-land")
        set(run,"sent",321)
        val second=show(TriggerOutput(Phase.LAND,MotorCommand.LAND,progress=.12f,remainingMs=3840,
            landCause=LandCause.L2,landStep=LandStep.SECOND))
        assertTrue("Release L2" in second)
        assertTrue("Backup stop in 3.9 s" in second)
        assertTrue(second.any { it.contains("Circle now") })
        assertFalse("All four motors stopped" in second)
        shot(root,"release-land")
        set(a,"sample",Sample())
        set(run,"sent",356)
        val verifying=show(TriggerOutput(Phase.VERIFY,remainingMs=3200,landCause=LandCause.L2,round=1))
        assertTrue(verifying.any { it.startsWith("Video live") })
        assertTrue("Backup stop in 3.2 s" in verifying)
        fun button(s:String)=nodes(root).filterIsInstance<Button>().single { it.text==s }
        val stationary=button("All four motors stopped")
        assertTrue(stationary.isEnabled && stationary.isShown)
        assertFalse(button("End session").isShown)
        shot(root,"motor-check")
        set(a,"sample", Sample(Pad(r2=1f),SystemClock.uptimeMillis()))
        loop.idleFor(100,TimeUnit.MILLISECONDS)
        assertFalse(stationary.isEnabled)
        set(a,"sample",Sample())
        loop.idleFor(650,TimeUnit.MILLISECONDS)
        assertFalse(stationary.isEnabled)
        assertTrue(nodes(root).filterIsInstance<TextView>().any { it.text.startsWith("Video stalled") })
        set(run,"confirmed",1)
        val idle=show(TriggerOutput(Phase.STANDBY,remainingMs=28000,round=1))
        assertTrue("Between runs" in idle)
        assertFalse(stationary.isShown)
        assertTrue(button("End session").isShown)
        shot(root,"between-runs")
        set(run,"requested",false)
        life.pause().stop().destroy()
    }
}

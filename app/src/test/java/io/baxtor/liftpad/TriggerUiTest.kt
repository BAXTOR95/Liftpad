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
        fun controls(r:Float=0f,l:Float=0f,forward:Float=0f,rx:Float=0f,ry:Float=0f) {
            val axes=MotionEvent.PointerCoords().apply {
                setAxisValue(MotionEvent.AXIS_RX,rx)
                setAxisValue(MotionEvent.AXIS_RY,ry)
                setAxisValue(MotionEvent.AXIS_Y,-forward)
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
        assertNull(view("Takeoff requested"))
        fun key(code:Int,down:Boolean=true,device:Int=35,repeat:Int=0,age:Long=0) {
            val t=SystemClock.uptimeMillis()-age
            val k=KeyEvent(t,t,if (down) KeyEvent.ACTION_DOWN else KeyEvent.ACTION_UP,code,
                repeat,0,device,0,0,InputDevice.SOURCE_GAMEPAD)
            assertTrue(a.dispatchKeyEvent(k))
        }
        val triangle=KeyEvent.KEYCODE_BUTTON_Y
        val cross=KeyEvent.KEYCODE_BUTTON_A
        controls()
        present("Ready for Triangle")
        shot(root,name)
        val preview = nodes(root).filterIsInstance<StickTraceView>().single()
        assertFalse(preview.isShown)
        controls(rx=1f)
        present("Right stick preview")
        controls()
        assertTrue(nodes(root).filterIsInstance<TextView>().any { it.text.startsWith("One axis stayed centered") })
        assertTrue(preview.isShown && "Vertical   128" in preview.contentDescription)
        for (i in 0..12) {
            val angle=i*Math.PI/6
            controls(rx=Math.cos(angle).toFloat(),ry=Math.sin(angle).toFloat())
        }
        controls()
        present("Ready for Triangle")
        present("Offline   ·   No timer   ·   No Wi-Fi output")
        assertTrue(preview.contentDescription.toString(),"Horizontal   86–170" in preview.contentDescription && "Vertical   1–255" in preview.contentDescription)
        assertNull(a.javaClass.getDeclaredField("link").apply { isAccessible=true }.get(a))
        if (name=="triggers") shot(root,"practice-stick")
        key(KeyEvent.KEYCODE_BUTTON_B)
        key(KeyEvent.KEYCODE_BUTTON_B,false)
        waitMs(500)
        assertFalse(preview.isShown)
        val l1=KeyEvent.KEYCODE_BUTTON_L1
        key(l1,device=36)
        key(l1,repeat=1)
        key(l1,age=500)
        waitMs(100)
        present("L1\nHeadless")
        key(l1)
        key(l1,false)
        waitMs(100)
        present("L1\nHeadless on")
        controls(forward=1f)
        present("Headless example")
        present("Nose →      Stick ↑      Travel ↑")
        if (name=="triggers") shot(root,"headless")
        controls()
        key(KeyEvent.KEYCODE_BUTTON_X)
        assertTrue(nodes(root).filterIsInstance<TextView>().any { it.text.startsWith("Gyro calibration preview") })
        key(KeyEvent.KEYCODE_BUTTON_THUMBR)
        present("R3\nCancel")
        controls(forward=.7f)
        assertTrue(nodes(root).filterIsInstance<TextView>().any { "360° forward" in it.text.toString() })
        controls()
        key(KeyEvent.KEYCODE_BUTTON_B)
        waitMs(500)
        present("L1\nHeadless")
        present("R3\nFlip")
        view("Inspect RCFPVPro recording…")!!.performClick()
        val intent=shadowOf(a).nextStartedActivity
        assertEquals(android.content.Intent.ACTION_OPEN_DOCUMENT,intent.action)
        assertTrue(intent.getBooleanExtra(android.content.Intent.EXTRA_LOCAL_ONLY,false))
        assertTrue(view("Motor test…")!!.isEnabled)
        controls(1f)
        waitMs(750)
        present("Release the controls")
        controls()
        key(triangle,device=36)
        key(triangle,repeat=1)
        key(triangle,age=400)
        waitMs(700)
        present("Ready for Triangle")
        key(triangle)
        waitMs(200)
        present("Keep holding Triangle")
        key(triangle,false)
        waitMs(700)
        present("Ready for Triangle")
        key(triangle)
        controls()
        present("Keep holding Triangle")
        assertFalse(view("Motor test…")!!.isEnabled)
        waitMs(650)
        present("Takeoff requested")
        key(triangle,false)
        waitMs(1050)
        present("R2 up  ·  L2 down")
        controls(1f)
        waitMs(800)
        present("Practice   ·   Up   12 / 12")
        controls(l=1f)
        waitMs(8400)
        present("Practice   ·   Down   12 / 12")
        assertFalse(view("Motor test…")!!.isEnabled)
        controls()
        key(cross,device=36)
        waitMs(100)
        present("R2 up  ·  L2 down")
        key(cross)
        key(cross,false)
        waitMs(100)
        present("Landing request")
        waitMs(2000)
        present("Practice motor check")
        present("Offline   ·   Landing request 1")
        key(cross,repeat=1)
        key(cross,device=36)
        waitMs(100)
        present("Practice motor check")
        key(cross)
        key(cross,false)
        waitMs(100)
        present("Landing request")
        present("Offline   ·   Landing request 2")
        waitMs(1200)
        present("Practice motor check")
        if (name=="triggers") shot(root,"practice-retry")
        key(KeyEvent.KEYCODE_BUTTON_B)
        waitMs(150)
        present("Ready for Triangle")
        key(triangle)
        waitMs(200)
        key(KeyEvent.KEYCODE_BUTTON_B)
        waitMs(800)
        assertFalse(a.isFinishing)
        present("Ready for Triangle")
        view("Motor test…")!!.performClick()
        loop.idle()
        val alert=ShadowAlertDialog.getLatestAlertDialog()
        val boxes=nodes(alert.window!!.decorView).filterIsInstance<CheckBox>()
        val yes=alert.getButton(AlertDialog.BUTTON_POSITIVE)
        assertFalse(yes.isEnabled)
        assertEquals(4,boxes.size)
        val auto=boxes.single { it.text.startsWith("Optional e88pilot") }
        assertFalse(auto.isChecked)
        auto.performClick()
        assertTrue(auto.isChecked)
        val timed=boxes.single { it.text.startsWith("Optional timed test") }
        assertFalse(timed.isChecked)
        assertEquals("Enable manual test",yes.text.toString())
        timed.performClick()
        assertEquals("Enable timed test",yes.text.toString())
        assertFalse(auto.isEnabled || auto.isChecked)
        boxes.first().performClick()
        assertFalse(yes.isEnabled)
        boxes[1].performClick()
        assertTrue(yes.isEnabled)
        timed.performClick()
        assertTrue(yes.isEnabled && auto.isEnabled)
        assertFalse(timed.isChecked || auto.isChecked)
        assertEquals("Enable manual test",yes.text.toString())
        waitMs(350)
        boxes.forEach { it.jumpDrawablesToCurrentState() }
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
    fun offlineInspectorCanOpenAnExistingRecordingWithoutAController() {
        val dir=System.getenv("LIFTPAD_CAPTURES")
        org.junit.Assume.assumeTrue(dir!=null)
        val source=File(dir,"PCAPdroid_22_Dec_20_07_51.pcap")
        org.junit.Assume.assumeTrue(source.isFile)
        val life=Robolectric.buildActivity(TriggerActivity::class.java).setup()
        life.windowFocusChanged(true)
        val a=life.get()
        val root=a.window.decorView
        val loop=shadowOf(Looper.getMainLooper())
        val button=nodes(root).filterIsInstance<Button>().single { it.text=="Inspect RCFPVPro recording…" }
        val target=android.net.Uri.parse("content://local.test/actions.pcap")
        shadowOf(a.contentResolver).registerInputStreamSupplier(target) { source.inputStream() }
        button.performClick()
        val pick=shadowOf(a).nextStartedActivityForResult
        shadowOf(a).callOnActivityResult(pick.requestCode,android.app.Activity.RESULT_OK,android.content.Intent().setData(target))
        val deadline=System.nanoTime()+4_000_000_000L
        while (!button.isEnabled && System.nanoTime()<deadline) {
            loop.idle()
            Thread.sleep(10)
        }
        assertTrue(button.isEnabled)
        val report=nodes(root).filterIsInstance<TextView>().single { it.text.startsWith("1370 valid controls") }
        assertTrue(report.isShown && "02   Land   ×241" in report.text.toString())
        assertFalse(nodes(root).filterIsInstance<Button>().single { it.text=="Motor test…" }.isEnabled)
        life.pause().stop().destroy()
    }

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
        for (cause in listOf(LandCause.CROSS,LandCause.TIMER)) {
            send(MotorCommand.NONE,145)
            send(MotorCommand.TAKEOFF,25)
            send(MotorCommand.NONE,if (cause==LandCause.CROSS) 42 else 125)
            send(MotorCommand.LAND,1)
            log.noteLandingRequest(1,cause)
            send(MotorCommand.LAND,24)
            if (cause == LandCause.TIMER) {
                send(MotorCommand.NONE,12)
                send(MotorCommand.LAND,1)
                log.noteLandingRequest(2,LandCause.CROSS)
                send(MotorCommand.LAND,24)
            }
            send(MotorCommand.NONE,32)
            log.confirmStationary(current)
        }
        send(MotorCommand.NONE,10)
        fun field(k:String,v:String) {
            a.javaClass.getDeclaredField(k).apply { isAccessible=true; set(a,v) }
        }
        a.javaClass.getDeclaredField("completedTrace").apply { isAccessible=true; set(a,log.trace) }
        field("report","Timed test   ·   " + log.summary(214))
        field("headline",log.headline())
        field("summary","Keep clear and disconnect power. Packet counts show local sends only.")
        loop.idleFor(200,TimeUnit.MILLISECONDS)
        val shown=nodes(root).filterIsInstance<TextView>().filter { it.isShown }
        assertTrue(shown.any { it.text=="Session ended" })
        val details=shown.single { it.text.contains("Mismatches  0") }
        assertTrue(details.text.contains("Takeoff  50"))
        assertTrue(details.text.contains("Cross"))
        assertTrue(details.text.contains("1 landing request"))
        assertTrue(details.text.contains("2 bursts"))
        assertTrue(details.text.contains("2 landing requests"))
        assertTrue(details.text.contains("Startup to stick  5.24 s"))
        assertTrue(details.text.contains("6 s timer"))
        assertTrue(details.text.contains("Stop  0"))
        shown.single { it.text=="Save command log" }.performClick()
        val request = shadowOf(a).nextStartedActivityForResult
        val create = request.intent
        assertEquals(android.content.Intent.ACTION_CREATE_DOCUMENT,create.action)
        assertEquals("text/csv",create.type)
        assertTrue(create.getBooleanExtra(android.content.Intent.EXTRA_LOCAL_ONLY,false))
        assertFalse(shown.any { it.text=="Motor test…" || it.text.startsWith("Emergency stop") })
        val pos=IntArray(2)
        details.getLocationOnScreen(pos)
        assertTrue(pos[1]+details.height < root.height)
        shot(root,"motor-report")
        val dest = android.net.Uri.parse("content://local.test/commands.csv")
        val bytes = java.io.ByteArrayOutputStream()
        shadowOf(a.contentResolver).registerOutputStreamSupplier(dest) { bytes }
        shadowOf(a).callOnActivityResult(request.requestCode,android.app.Activity.RESULT_OK,
            android.content.Intent().setData(dest))
        val deadline=System.nanoTime()+4_000_000_000L
        while (shown.none { it.text.startsWith("Saved") } && System.nanoTime()<deadline) {
            loop.idle()
            Thread.sleep(10)
        }
        assertTrue(shown.any { it.text.startsWith("Saved") })
        val rows = bytes.toString("UTF-8").trim().lines()
        assertEquals("send,elapsed_ms,source_port,action,A,B,C,D,payload_hex",rows.first())
        assertTrue(rows[1].startsWith("1,0,7070,hello,"))
        assertEquals(75,rows.count { ",7060,02," in it })
        assertEquals(50,rows.count { ",7060,01," in it })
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
    fun timedCancellationRecordsOnlyTheFirstSourceAndPreservesTheRunNumber() {
        for (first in listOf("Circle pressed","Stop button pressed",null)) {
            val life=Robolectric.buildActivity(TriggerActivity::class.java).setup()
            life.windowFocusChanged(true)
            val a=life.get()
            val root=a.window.decorView
            val run=TriggerSession(Tuning(),CycleMode.TIMED)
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
            val button=nodes(root).filterIsInstance<Button>().single { it.text.startsWith("Emergency stop") }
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
    fun manualStopKeepsTheActivityAndBlocksConfirmationUntilCircleIsReleased() {
        for (origin in StopOrigin.entries) {
            val life=Robolectric.buildActivity(TriggerActivity::class.java).setup()
            life.windowFocusChanged(true)
            val a=life.get()
            val root=a.window.decorView
            val run=TriggerSession(Tuning())
            val inert=BenchLink(a,Tuning(),false,run) {_,_->fail("Unexpected network session")}
            fun set(target:Any,k:String,v:Any) {
                target.javaClass.getDeclaredField(k).apply { isAccessible=true; set(target,v) }
            }
            fun frame() {
                inert.picture.set(Picture(Bitmap.createBitmap(32,32,Bitmap.Config.ARGB_8888),SystemClock.elapsedRealtime()))
                shadowOf(Looper.getMainLooper()).idleFor(100,TimeUnit.MILLISECONDS)
            }
            fun circle(action:Int,repeat:Int=0) {
                val now=SystemClock.uptimeMillis()
                val key=KeyEvent(now,now,action,KeyEvent.KEYCODE_BUTTON_B,repeat,0,72,0,0,InputDevice.SOURCE_GAMEPAD)
                assertTrue(a.dispatchKeyEvent(key))
            }
            set(a,"id",35)
            set(a,"link",inert)
            set(inert,"decoded",3)
            set(run,"requested",true)
            set(run,"confirmed",1)
            set(run,"latest",TriggerOutput(Phase.STANDBY,round=1))
            frame()
            val buttons=nodes(root).filterIsInstance<Button>()
            val end=buttons.single { it.text=="End session" }
            val cut=buttons.single { it.text.startsWith("Emergency stop") }
            val confirm=buttons.single { it.text=="All four motors stopped" }
            assertTrue(cut.isShown && end.isShown)
            if (origin==StopOrigin.CIRCLE) circle(KeyEvent.ACTION_DOWN) else cut.performClick()
            assertTrue(run.stopPending)
            assertFalse(a.isFinishing || end.isShown || confirm.isShown)
            assertFalse(a.javaClass.getDeclaredField("cancelling").apply{isAccessible=true}.getBoolean(a))
            val queue=run.javaClass.getDeclaredField("pendingStop").apply { isAccessible=true }.get(run)
                as java.util.concurrent.atomic.AtomicReference<*>
            assertEquals(origin,queue.get())
            queue.set(null)
            set(run,"latest",TriggerOutput(Phase.CHECK_STOP,round=1,stopId=1,stopOrigin=origin))
            frame()
            if (origin==StopOrigin.CIRCLE) {
                assertFalse(confirm.isEnabled)
                circle(KeyEvent.ACTION_DOWN,1)
                assertFalse(run.stopPending)
                circle(KeyEvent.ACTION_UP)
                frame()
            }
            assertTrue(confirm.isShown && confirm.isEnabled)
            assertFalse(end.isShown)
            set(run,"requested",false)
            life.pause().stop().destroy()
        }
    }

    @Test @Config(qualifiers="w412dp-h892dp-port-mdpi")
    fun missingWifiOffersSettingsWithoutStartingTheDrone() {
        val life=Robolectric.buildActivity(TriggerActivity::class.java).setup()
        life.windowFocusChanged(true)
        val a=life.get()
        val root=a.window.decorView
        fun set(k:String,v:Any) {
            a.javaClass.getDeclaredField(k).apply { isAccessible=true; set(a,v) }
        }
        val issue=DroneWifi.Missing.WIFI
        set("wifiIssue",issue)
        set("headline","No drone Wi-Fi route")
        set("summary",issue.message + " Rejoin the drone Wi-Fi and stay connected without internet. Check the network before starting a new test.")
        set("report","Manual test   ·   "+MotorLog().summary(0))
        shadowOf(Looper.getMainLooper()).idleFor(100,TimeUnit.MILLISECONDS)
        val buttons=nodes(root).filterIsInstance<Button>()
        val wifi=buttons.single { it.text=="Open Wi-Fi settings" }
        assertTrue(wifi.isShown)
        assertFalse(buttons.single { it.text=="End session" }.isShown)
        shot(root,"missing-wifi")
        wifi.performClick()
        assertEquals(android.provider.Settings.ACTION_WIFI_SETTINGS,shadowOf(a).nextStartedActivity.action)
        life.pause().stop().destroy()
    }

    @Test @Config(qualifiers="w412dp-h892dp-port-mdpi")
    fun timedCountdown() = verifyClocks(CycleMode.TIMED)

    @Test @Config(qualifiers="w412dp-h892dp-port-mdpi")
    fun manualElapsedTime() = verifyClocks(CycleMode.MANUAL)

    private fun verifyClocks(mode: CycleMode) {
        val timed=mode==CycleMode.TIMED
        val life=Robolectric.buildActivity(TriggerActivity::class.java).setup()
        life.windowFocusChanged(true)
        val a=life.get()
        val root=a.window.decorView
        val loop=shadowOf(Looper.getMainLooper())
        val run=TriggerSession(Tuning(),mode)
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
        Canvas(testFrame).apply {
            // Simulate the inverted camera input before display correction.
            rotate(180f,320f,240f)
            drawText("Simulated camera",320f,250f,pen)
        }
        set(inert,"decoded",72)
        set(run,"sent",158)
        fun show(output:TriggerOutput): List<String> {
            inert.picture.set(Picture(testFrame,SystemClock.elapsedRealtime()))
            set(run,"latest",output)
            loop.idleFor(100,TimeUnit.MILLISECONDS)
            return nodes(root).filterIsInstance<TextView>().filter { it.isShown }.map { it.text.toString() }
        }
        fun checkClock(lines:List<String>, countdown:String, elapsed:String) {
            assertTrue(lines.toString(),(if (timed) countdown else elapsed) in lines)
            assertFalse(lines.any { if (timed) it.startsWith("Since ") else
                it.startsWith("Landing timer") || it.startsWith("Backup stop") })
        }
        val wait=show(TriggerOutput(Phase.CHECK_STICK,remainingMs=18500))
        assertTrue((if (timed) "TIMED TEST" else "MANUAL TEST") in wait)
        assertTrue(wait.contains("Check the right stick"))
        assertTrue(wait.any { "slow blink" in it && "rapidly" in it })
        assertTrue(wait.any { it.contains("Setup ends in 19 s") })
        assertFalse(wait.any { it.contains("Landing timer") })
        if (!timed) shot(root,"light-prompt")
        set(run,"sent",273)
        set(run,"requested",true)
        val start=show(TriggerOutput(Phase.START,remainingMs=5960,elapsedMs=40))
        assertTrue(start.contains("Takeoff requested"))
        checkClock(start,"Landing timer   6.0 s","Since takeoff   0.0 s")
        val active=show(TriggerOutput(Phase.ACTIVE,remainingMs=4780,elapsedMs=12800,round=1))
        assertTrue(active.contains("R2 up  ·  L2 down"))
        checkClock(active,"Landing timer   4.8 s","Since takeoff   12.8 s")
        assertTrue(active.any { it.contains("Emergency stop") })
        assertFalse(active.any { "OFFLINE ONLY" in it || "Inspect RCFPVPro" in it })
        val lastSample=inert.sample.get()
        for (code in listOf(KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_BUTTON_X, KeyEvent.KEYCODE_BUTTON_THUMBR)) {
            val now=SystemClock.uptimeMillis()
            a.dispatchKeyEvent(KeyEvent(now,now,KeyEvent.ACTION_DOWN,code,0,0,35,0,0,InputDevice.SOURCE_GAMEPAD))
            assertSame(lastSample,inert.sample.get())
        }
        if (!timed) shot(root,"landing-prompt")
        val land=show(TriggerOutput(Phase.LAND,landCause=LandCause.CROSS))
        assertFalse(land.any { it.contains("Landing timer") })
        assertTrue(land.any { it.startsWith("Cross") })
        assertFalse("All four motors stopped" in land)
        set(a,"sample",Sample(Pad(crossAt=SystemClock.uptimeMillis(),crossHeld=true),SystemClock.uptimeMillis()))
        set(run,"sent",304)
        val hold=show(TriggerOutput(Phase.LAND,MotorCommand.LAND,progress=.50f,remainingMs=4500,elapsedMs=500,
            landCause=LandCause.CROSS,round=1,landAttempt=1,landStep=LandStep.HOLD_FOR_SECOND))
        assertTrue("Run 1   ·   Landing request 1" in hold)
        assertTrue(hold.any { "Hold Cross for two bursts" in it })
        checkClock(hold,"Backup stop in 4.5 s","Since Cross   0.5 s")
        assertFalse("All four motors stopped" in hold)
        if (!timed) shot(root,"hold-land")
        set(run,"sent",321)
        val released=show(TriggerOutput(Phase.LAND,MotorCommand.LAND,remainingMs=3840,elapsedMs=1160,
            landCause=LandCause.CROSS,round=1,landAttempt=1,landStep=LandStep.SECOND))
        assertTrue("Run 1   ·   Landing request 1" in released)
        assertTrue("Release Cross" in released)
        checkClock(released,"Backup stop in 3.9 s","Since Cross   1.1 s")
        assertTrue(released.any { it.contains("Circle now") })
        assertFalse(released.any { it.contains("all four stopped") })
        if (!timed) shot(root,"release-land")
        show(TriggerOutput(Phase.VERIFY,round=1,landAttempt=1))
        assertFalse(nodes(root).filterIsInstance<Button>().single { it.text=="Motors spun, now all four stopped" }.isEnabled)
        set(a,"sample",Sample())
        set(run,"sent",356)
        val verifying=show(TriggerOutput(Phase.VERIFY,remainingMs=3200,elapsedMs=6800,landCause=LandCause.CROSS,round=1,landAttempt=1))
        assertTrue(verifying.any { it.startsWith("Video live") })
        assertTrue(verifying.any { "Press Circle now" in it })
        assertTrue("Run 1   ·   Landing request 1" in verifying)
        checkClock(verifying,"Backup stop in 3.2 s","Since Cross   6.8 s")
        fun button(s:String)=nodes(root).filterIsInstance<Button>().single { it.text==s }
        val stationary=button("Motors spun, now all four stopped")
        val noStart=button("All stayed off    ·    End session")
        assertTrue(noStart.isShown && noStart.isEnabled)
        assertTrue(stationary.isEnabled && stationary.isShown)
        assertFalse(button("End session").isShown)
        if (!timed) shot(root,"motor-check")
        // Cross is routed to the sender even with the confirmation button visible.
        val press=SystemClock.uptimeMillis()
        for (action in listOf(KeyEvent.ACTION_DOWN,KeyEvent.ACTION_UP)) {
            val key=KeyEvent(press,press,action,KeyEvent.KEYCODE_BUTTON_A,0,0,35,0,0,InputDevice.SOURCE_GAMEPAD)
            assertTrue(a.dispatchKeyEvent(key))
        }
        assertEquals(press,inert.sample.get().raw.crossAt)
        assertFalse(inert.sample.get().raw.crossHeld)
        val retry=show(TriggerOutput(Phase.LAND,MotorCommand.LAND,round=1,landAttempt=2,landCause=LandCause.CROSS))
        assertTrue("Run 1   ·   Landing request 2" in retry)
        assertFalse(stationary.isShown || noStart.isShown)
        show(TriggerOutput(Phase.VERIFY,round=1,landAttempt=2,landCause=LandCause.CROSS))
        assertTrue(stationary.isEnabled && stationary.isShown)
        set(a,"sample", Sample(Pad(r2=1f),SystemClock.uptimeMillis()))
        loop.idleFor(100,TimeUnit.MILLISECONDS)
        assertFalse(stationary.isEnabled || noStart.isEnabled)
        set(a,"sample",Sample())
        loop.idleFor(650,TimeUnit.MILLISECONDS)
        assertFalse(stationary.isEnabled || noStart.isEnabled)
        assertTrue(nodes(root).filterIsInstance<TextView>().any { it.text.startsWith("Video stalled") })
        set(run,"confirmed",1)
        val idle=show(TriggerOutput(Phase.STANDBY,remainingMs=28000,round=1))
        assertTrue("Between runs" in idle)
        assertFalse(stationary.isShown)
        assertTrue(button("End session").isShown)
        val finish=button("End session")
        val stop=button("Emergency stop    •    Circle")
        val x=IntArray(2)
        val y=IntArray(2)
        finish.getLocationOnScreen(x)
        stop.getLocationOnScreen(y)
        assertTrue(stop.isShown && x[1]+finish.height+80 < y[1])
        if (!timed) {
            shot(root,"between-runs")
            val sending=show(TriggerOutput(Phase.STOPPING,MotorCommand.STOP,round=1,progress=.5f,stopId=1))
            assertTrue("Sending emergency stop" in sending)
            assertFalse(stationary.isShown || finish.isShown)
            val checked=show(TriggerOutput(Phase.CHECK_STOP,round=2,stopId=1,stopOrigin=StopOrigin.BUTTON))
            assertTrue("Check after emergency stop" in checked)
            assertFalse(finish.isShown)
            assertTrue(stationary.isShown && stationary.isEnabled)
            assertTrue(noStart.isEnabled && noStart.isShown)
            assertTrue(button("Spun, now stopped   ·   Right stick").isEnabled)
            shot(root,"stop-check")
            set(run,"confirmed",2)
            val choice=show(TriggerOutput(Phase.CHECK_LINK,round=2,stopId=1,remainingMs=29000))
            assertTrue("Motor control unverified" in choice)
            assertFalse(stationary.isShown || noStart.isShown)
            val rapid=button("Rapid blinking    ·    End session")
            val resume=button("No rapid blinking    ·    Recheck stick")
            val reconnect=button("Reconnect once")
            assertTrue(stop.isShown && finish.isShown && !rapid.isShown && resume.isShown)
            assertTrue(reconnect.isShown && reconnect.isEnabled)
            val direction = button("Right stick recovery")
            assertTrue(direction.isShown && direction.isEnabled)
            shot(root,"link-check")
            show(TriggerOutput(Phase.CHECK_LINK,round=2,stopId=1,remainingMs=28900,reconnectWaitMs=750))
            assertFalse(reconnect.isEnabled)
            assertTrue(direction.isEnabled)
            val waiting = show(TriggerOutput(Phase.WAIT_DIRECTION,round=2,stopId=1,remainingMs=24000,directionReady=true))
            assertTrue(waiting.any { "Move only the right stick" in it })
            assertFalse(waiting.any { "L1" in it || "left stick" in it })
            assertTrue(stop.isShown && finish.isShown && !resume.isShown && !direction.isShown)
            shot(root,"direction-check")
            val now = SystemClock.uptimeMillis()
            val before = inert.sample.get()
            a.dispatchKeyEvent(KeyEvent(now,now,KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_BUTTON_L1,
                0,0,35,0,0,InputDevice.SOURCE_GAMEPAD))
            assertSame(before,inert.sample.get())
            fun axes(x: Float,y: Float=0f) {
                val at = SystemClock.uptimeMillis()
                val coords = MotionEvent.PointerCoords().apply {
                    setAxisValue(MotionEvent.AXIS_RX,x)
                    setAxisValue(MotionEvent.AXIS_RY,y)
                }
                val event = MotionEvent.obtain(at,at,MotionEvent.ACTION_MOVE,1,
                    arrayOf(MotionEvent.PointerProperties().apply { id=0 }),arrayOf(coords),
                    0,0,1f,1f,35,0,InputDevice.SOURCE_JOYSTICK,0)
                a.dispatchGenericMotionEvent(event)
                event.recycle()
            }
            axes(.8f,-.6f)
            assertEquals(.8f,inert.sample.get().raw.rightX,.001f)
            assertEquals(-.6f,inert.sample.get().raw.rightY,.001f)
            show(TriggerOutput(Phase.DIRECTION,channels=Channels(a=162),round=2,stopId=1,remainingMs=23000))
            assertFalse(finish.isShown || stationary.isShown)
            assertTrue(stop.isShown)
            val trail = List(16) {
                val angle=it*2*Math.PI/16
                Channels(a=128+(42*Math.cos(angle)).toInt(),c=128+(127*Math.sin(angle)).toInt())
            }
            show(TriggerOutput(Phase.VERIFY_DIRECTION,round=2,stopId=1,remainingMs=22600,
                gesture=trail,lastGesture="16 packets   ·   A 86–170   ·   C 1–255"))
            val plot = nodes(root).filterIsInstance<StickTraceView>().single()
            assertTrue(plot.isShown && "Vertical   1–255" in plot.contentDescription)
            shot(root,"gesture")
            assertFalse(stationary.isEnabled)
            axes(0f)
            loop.idleFor(80,TimeUnit.MILLISECONDS)
            assertTrue(stationary.isShown && stationary.isEnabled && !noStart.isShown)
            assertTrue(stop.isShown && !finish.isShown && !resume.isShown)
            val after = show(TriggerOutput(Phase.RECHECK_LINK,round=2,stopId=1,remainingMs=29000,directionChecked=true))
            assertTrue(after.any { "Direction checked" in it })
            assertFalse(after.any { "reconnect packets" in it })
            assertTrue(reconnect.isShown && reconnect.isEnabled && direction.isShown && direction.isEnabled)
            assertFalse(rapid.isShown)
            shot(root,"fallback")
            show(TriggerOutput(Phase.RECONNECTING,round=2,stopId=1,remainingMs=27000))
            assertTrue(stop.isShown && finish.isShown)
            assertFalse(reconnect.isShown || rapid.isShown || resume.isShown)
            val recheck=show(TriggerOutput(Phase.RECHECK_LINK,round=2,stopId=1,remainingMs=26000,handshakeSent=true))
            assertTrue("Check the light again" in recheck)
            assertTrue(rapid.isShown && resume.isShown && stop.isShown && !reconnect.isShown)
            shot(root,"recheck-link")
            set(a,"sample",Sample(Pad(r2=1f),SystemClock.uptimeMillis()))
            loop.idleFor(100,TimeUnit.MILLISECONDS)
            assertFalse(resume.isEnabled)
            assertTrue(rapid.performClick())
            assertFalse(run.respond(run.latest,PilotChoice.NO_RAPID_BLINK))
        }
        set(run,"requested",false)
        life.pause().stop().destroy()
    }
}

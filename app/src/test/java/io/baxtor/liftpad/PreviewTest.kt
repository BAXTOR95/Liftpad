package io.baxtor.liftpad

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.MotionEvent
import android.view.InputDevice
import org.robolectric.shadows.InputDeviceBuilder
import android.view.View
import android.view.ViewGroup
import android.widget.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowAlertDialog
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], shadows = [TestControllerManager::class])
class PreviewTest {
    private fun children(view: View): List<View> = listOf(view) +
        (if (view is ViewGroup) (0 until view.childCount).flatMap { children(view.getChildAt(it)) } else emptyList())
    private fun snapshot(root: View, file: String) {
        val dir = System.getProperty("liftpad.screenshots") ?: return
        val shot = Bitmap.createBitmap(root.width,root.height,Bitmap.Config.ARGB_8888)
        root.draw(Canvas(shot))
        File(dir, "$file.png").outputStream().use { shot.compress(Bitmap.CompressFormat.PNG,100,it) }
    }
    private fun inspect(file: String) {
        val lifecycle = Robolectric.buildActivity(MainActivity::class.java).setup()
        shadowOf(Looper.getMainLooper()).idle()
        val root = lifecycle.get().window.decorView
        val tree = children(root)
        fun label(name: String) = tree.filterIsInstance<TextView>().first { it.text.toString() == name }
        assertTrue(label("PREVIEW").isShown)
        assertTrue(label("Bench test").isEnabled)
        val panel = tree.filterIsInstance<Panel>().single()
        assertTrue(panel.width > 0 && panel.height > 0)
        snapshot(root, file)
        val down = MotionEvent.obtain(1,1,MotionEvent.ACTION_DOWN,panel.width*.96f,1f,0)
        panel.dispatchTouchEvent(down)
        assertEquals(1f, panel.pad.r2, 0f)
        assertTrue(label("+30%").isShown)
        val up = MotionEvent.obtain(1,2,MotionEvent.ACTION_UP,panel.width*.96f,1f,0)
        panel.dispatchTouchEvent(up)
        down.recycle()
        up.recycle()
        assertTrue(panel.pad.centered())
        label("Tune").performClick()
        val tune = ShadowAlertDialog.getLatestAlertDialog()
        assertEquals(5,children(tune.window!!.decorView).filterIsInstance<SeekBar>().size)
        tune.dismiss()
        label("Bench test").performClick()
        val dialog = ShadowAlertDialog.getLatestAlertDialog()
        val checks = children(dialog.window!!.decorView).filterIsInstance<CheckBox>()
        assertFalse(dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled)
        assertFalse(checks[1].isEnabled)
        checks[0].performClick()
        assertTrue(dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled)
        dialog.dismiss()
        label("Camera check").performClick()
        val camera = shadowOf(lifecycle.get()).nextStartedActivity
        assertEquals(CameraActivity::class.java.name,camera.component?.className)
        lifecycle.pause().stop().destroy()
    }
    @Config(qualifiers = "w412dp-h892dp-port-mdpi")
    @Test fun portrait() = inspect("portrait")
    @Config(qualifiers = "w892dp-h412dp-land-mdpi")
    @Test fun landscape() = inspect("landscape")

    @Test fun androidControllerAxes() {
        val source = InputDevice.SOURCE_JOYSTICK
        val device = InputDeviceBuilder.newBuilder().setId(4).setName("Gamepad").setSources(source)
            .addMotionRange(MotionEvent.AXIS_Z, source, -1f, 1f, 0f, 0f, 0f)
            .addMotionRange(MotionEvent.AXIS_RZ, source, -1f, 1f, 0f, 0f, 0f)
            .addMotionRange(MotionEvent.AXIS_RTRIGGER, source, 0f, 1f, 0f, 0f, 0f)
            .addMotionRange(MotionEvent.AXIS_BRAKE, source, 0f, 1f, 0f, 0f, 0f).build()
        val axes = MotionEvent.PointerCoords().apply {
            x = .25f
            y = -.75f
            setAxisValue(MotionEvent.AXIS_Z, -.5f)
            setAxisValue(MotionEvent.AXIS_RZ, .6f)
            setAxisValue(MotionEvent.AXIS_RTRIGGER, .8f)
            setAxisValue(MotionEvent.AXIS_BRAKE, .1f)
        }
        val event = MotionEvent.obtain(0, 1, MotionEvent.ACTION_MOVE, 1,
            arrayOf(MotionEvent.PointerProperties().apply { id = 0 }), arrayOf(axes),
            0, 0, 1f, 1f, 4, 0, source, 0)
        val pad = AndroidPad.read(event, device, Pad())
        event.recycle()
        assertEquals(Pad(.25f,-.75f,-.5f,.6f,.1f,.8f), pad)
        val mapped = Mixer.map(pad, Tuning())
        assertTrue(mapped.strafe > 0 && mapped.turn < 0 && mapped.forward > 0 && mapped.lift > 0)
    }

    @Config(qualifiers = "w412dp-h892dp-port-mdpi")
    @Test fun cameraCaptureAndSaveWithZeroFrames() {
        val lifecycle = Robolectric.buildActivity(CameraActivity::class.java).setup()
        val activity = lifecycle.get()
        val root = activity.window.decorView
        val loop = shadowOf(Looper.getMainLooper())
        loop.idle()
        fun find(name: String) = children(root).filterIsInstance<TextView>().first { it.text.toString() == name }
        val check = children(root).filterIsInstance<CheckBox>().single()
        assertFalse(find("Start check").isEnabled)
        assertFalse(find("Live view").isEnabled)
        snapshot(root,"camera")
        check.performClick()
        assertTrue(find("Start check").isEnabled)
        assertTrue(find("Live view").isEnabled)
        val trace = FeedTrace()
        activity.showResult(ProbeResult(trace,trace.stats(10000),ProbeEnd.FINISHED))
        loop.idle()
        assertFalse(check.isChecked)
        assertTrue(find("STOPPED").isShown)
        assertFalse(find("Start check").isEnabled)
        val random = kotlin.random.Random(84)
        repeat(870) { i ->
            val n = random.nextInt(140,1340)
            trace.record(ByteArray(n) { 42 },n,7080,i * 11490L)
        }
        activity.showResult(ProbeResult(trace,trace.stats(10000),ProbeEnd.FINISHED))
        loop.idle()
        assertTrue(find("Save ZIP").isEnabled)
        assertFalse(check.isShown)
        assertTrue(find("870").isShown)
        assertTrue(find("CAPTURED").isShown)
        snapshot(root,"captured")
        find("Save ZIP").performClick()
        val shadow = shadowOf(activity)
        val create = shadow.nextStartedActivityForResult
        assertEquals(android.content.Intent.ACTION_CREATE_DOCUMENT,create.intent.action)
        assertEquals("application/zip",create.intent.type)
        assertEquals("Liftpad-camera.zip",create.intent.getStringExtra(android.content.Intent.EXTRA_TITLE))
        shadow.callOnActivityResult(create.requestCode,Activity.RESULT_CANCELED,null)
        assertTrue(find("Save ZIP").isEnabled)
        find("Save ZIP").performClick()
        val second = shadow.nextStartedActivityForResult
        val dest = android.net.Uri.parse("content://local.test/camera.zip")
        val buffer = java.io.ByteArrayOutputStream()
        shadowOf(activity.contentResolver).registerOutputStreamSupplier(dest) { buffer }
        shadow.callOnActivityResult(second.requestCode, Activity.RESULT_OK, android.content.Intent().setData(dest))
        val deadline = System.nanoTime() + 4_000_000_000L
        while (System.nanoTime() < deadline) {
            loop.idle()
            if (children(root).filterIsInstance<TextView>().any { it.text.toString() == "SAVED" }) break
            Thread.sleep(10)
        }
        assertTrue(find("SAVED").isShown)
        assertTrue(buffer.size() > 0)
        java.util.zip.ZipInputStream(buffer.toByteArray().inputStream()).use { zip ->
            assertEquals("summary.json",zip.nextEntry.name)
            val summary = org.json.JSONObject(String(zip.readBytes()))
            assertEquals(870,summary.getInt("packets"))
            assertEquals(0,summary.getInt("decoded_frames"))
            assertEquals(0,summary.getInt("control_packets"))
        }
        find("Clear").performClick()
        assertTrue(check.isShown)
        assertFalse(find("Start check").isEnabled)
        lifecycle.pause().stop().destroy()
    }

    @Test fun decodesSplitJpegOnAndroid() {
        val bitmap = Bitmap.createBitmap(110,70,Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(0xff368a71.toInt())
        val bytes = java.io.ByteArrayOutputStream()
        assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG,85,bytes))
        val jpg = bytes.toByteArray()
        val trace = FeedTrace()
        val a = byteArrayOf(23,0,0,9) + jpg.copyOfRange(0,120)
        val b = byteArrayOf(23,1,1,9) + jpg.copyOfRange(120,jpg.size) + byteArrayOf(0,0)
        assertNull(trace.record(a,a.size,7080,1000))
        val frame = trace.record(b,b.size,7080,2000)!!
        assertArrayEquals(jpg,frame)
        val result = decodePreview(frame)!!
        assertEquals(110,result.width)
        assertEquals(70,result.height)
        trace.decoded()
        assertEquals("JPEG video decoded", trace.stats(200).hint)
        assertNull(decodePreview(byteArrayOf(-1,-40,-1,-39)))
    }

    @Test fun monitorDropsStaleVideoAndClearsOnClose() {
        val activity = Robolectric.buildActivity(CameraActivity::class.java).setup()
        val view = LiveMonitor(activity.get())
        val bitmap = Bitmap.createBitmap(640,480,Bitmap.Config.ARGB_8888)
        val image = Picture(bitmap,100L)
        val stats = FeedStats(count = 8, decoded = 1)
        val screen = children(view).filterIsInstance<ImageView>().single()
        assertEquals("WAITING",view.display(FeedStats(),null,10))
        assertEquals("LIVE",view.display(stats,image,699))
        assertNotNull(screen.drawable)
        assertEquals("STALE",view.display(stats,image,700))
        assertNull(screen.drawable)
        assertEquals("LIVE",view.display(stats,Picture(bitmap,850L),865L))
        view.clear()
        assertNull(screen.drawable)
        activity.get().showResult(ProbeResult(FeedTrace(),stats,ProbeEnd.STOPPED,live=true))
        assertFalse(children(activity.get().window.decorView).filterIsInstance<Button>().any { it.text == "Save ZIP" })
        activity.pause().stop().destroy()
    }

    private fun verifyCameraRotation(file: String) {
        val lifecycle = Robolectric.buildActivity(CameraActivity::class.java).setup()
        val activity = lifecycle.get()
        val root = activity.window.decorView
        val loop = shadowOf(Looper.getMainLooper())
        val views = children(root)
        val rotate = views.filterIsInstance<Button>().single { it.text == "Rotate 180°" }
        val monitor = views.filterIsInstance<LiveMonitor>().single()
        val screen = children(monitor).filterIsInstance<ImageView>().single()
        val thumbnail = views.filterIsInstance<ImageView>().single { it.contentDescription == "Live camera preview" }
        val switch = views.filterIsInstance<Button>().single { it.text == "R1 · Switch" }
        assertFalse(switch.isShown)
        assertFalse(rotate.isShown)
        // Show the live controls locally without starting a network session.
        activity.render(CameraProbe(live = true))
        loop.idle()
        assertTrue(rotate.isShown)
        assertTrue(switch.isShown && !switch.isEnabled)
        assertTrue(views.filterIsInstance<Button>().single { it.text == "Stop view" }.isShown)
        assertEquals(180f,screen.rotation,0f)
        assertEquals(180f,thumbnail.rotation,0f)
        assertEquals(0f,monitor.rotation,0f)
        snapshot(root,file)
        val bitmap = Bitmap.createBitmap(640,480,Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(0xff182838.toInt())
        assertEquals("LIVE",monitor.display(FeedStats(count=9,decoded=1),Picture(bitmap,20L),30L))
        rotate.performClick()
        assertEquals(0f,screen.rotation,0f)
        assertEquals(0f,thumbnail.rotation,0f)
        assertNotNull(screen.drawable)
        val other = LiveMonitor(activity)
        assertEquals(0f,children(other).filterIsInstance<ImageView>().single().rotation,0f)
        val main = Robolectric.buildActivity(MainActivity::class.java).setup()
        val bench = children(main.get().window.decorView).filterIsInstance<ImageView>()
            .single { it.contentDescription == "Live bench camera" }
        assertEquals(0f,bench.rotation,0f)
        main.pause().stop().destroy()
        rotate.performClick()
        assertEquals(180f,screen.rotation,0f)
        activity.render()
        assertNull(screen.drawable)
        assertFalse(rotate.isShown)
        lifecycle.pause().stop().destroy()
    }

    @Config(qualifiers = "w412dp-h892dp-port-mdpi")
    @Test fun rotatePortrait() = verifyCameraRotation("live-portrait")

    @Config(qualifiers = "w892dp-h412dp-land-mdpi")
    @Test fun rotateLandscape() = verifyCameraRotation("live-landscape")

    @Test fun liveCameraOnlyAcceptsFreshR1DownWithoutRepeatsOrCancellation() {
        val life = Robolectric.buildActivity(CameraActivity::class.java).setup()
        life.windowFocusChanged(true)
        val a = life.get()
        val probe = CameraProbe(live=true)
        fun set(o: Any, key: String, value: Any) {
            o.javaClass.getDeclaredField(key).apply { isAccessible=true; set(o,value) }
        }
        set(a,"probe",probe)
        val code = android.view.KeyEvent.KEYCODE_BUTTON_R1
        fun press(repeat: Int=0, flags: Int=0, age: Long=0) {
            val at=android.os.SystemClock.uptimeMillis()-age
            a.dispatchKeyEvent(android.view.KeyEvent(at,at,android.view.KeyEvent.ACTION_DOWN,
                code,repeat,0,35,0,flags,InputDevice.SOURCE_GAMEPAD))
        }
        press()
        set(probe,"started",System.nanoTime()-10_000_000L)
        set(probe,"lastFrameUs",5_000L)
        assertTrue(probe.canSwitch())
        press(repeat=1)
        press(flags=android.view.KeyEvent.FLAG_CANCELED)
        press(age=300)
        assertTrue(probe.canSwitch())
        press()
        assertFalse(probe.canSwitch())
        assertEquals(0,probe.switches)
        life.pause().stop().destroy()
    }
}

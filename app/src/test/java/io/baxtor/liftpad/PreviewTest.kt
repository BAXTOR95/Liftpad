package io.baxtor.liftpad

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
@Config(sdk = [35])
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
            .addMotionRange(MotionEvent.AXIS_RTRIGGER, source, 0f, 1f, 0f, 0f, 0f)
            .addMotionRange(MotionEvent.AXIS_BRAKE, source, 0f, 1f, 0f, 0f, 0f).build()
        val axes = MotionEvent.PointerCoords().apply {
            x = .25f
            y = -.75f
            setAxisValue(MotionEvent.AXIS_Z, -.5f)
            setAxisValue(MotionEvent.AXIS_RTRIGGER, .8f)
            setAxisValue(MotionEvent.AXIS_BRAKE, .1f)
        }
        val event = MotionEvent.obtain(0, 1, MotionEvent.ACTION_MOVE, 1,
            arrayOf(MotionEvent.PointerProperties().apply { id = 0 }), arrayOf(axes),
            0, 0, 1f, 1f, 4, 0, source, 0)
        val pad = AndroidPad.read(event, device, Pad())
        event.recycle()
        assertEquals(Pad(.25f,-.75f,-.5f,0f,.1f,.8f), pad)
        val mapped = Mixer.map(pad, Tuning())
        assertTrue(mapped.strafe > 0 && mapped.turn < 0 && mapped.forward > 0 && mapped.lift > 0)
    }
}

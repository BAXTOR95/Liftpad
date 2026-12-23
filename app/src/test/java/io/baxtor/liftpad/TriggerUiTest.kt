package io.baxtor.liftpad

import android.app.AlertDialog
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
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
        assertNull(view("Takeoff request"))
        controls()
        present("Ready for R2")
        shot(root,name)
        assertTrue(view("Motor test…")!!.isEnabled)
        controls(1f)
        present("Keep holding R2")
        assertFalse(view("Motor test…")!!.isEnabled)
        waitMs(650)
        present("Takeoff request")
        controls()
        waitMs(1050)
        present("Height control")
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
}

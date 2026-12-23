package io.baxtor.liftpad

import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.*
import kotlin.math.roundToInt

// The camera tested here is mounted upside down. Rotate only the image layer,
// so changing the phone orientation never rotates the buttons or the saved sample.
internal var Context.cameraInverted: Boolean
    get() = getSharedPreferences("camera", Context.MODE_PRIVATE).getBoolean("inverted", true)
    set(value) {
        getSharedPreferences("camera", Context.MODE_PRIVATE).edit().putBoolean("inverted", value).apply()
    }

internal fun ImageView.syncCameraRotation() {
    rotation = if (context.cameraInverted) 180f else 0f
}

/** Fit the full image in portrait or landscape without ever presenting a stale frame as live. */
internal class LiveMonitor(context: Context) : LinearLayout(context) {
    private val video = ImageView(context).apply {
        scaleType = ImageView.ScaleType.FIT_CENTER
        contentDescription = "Live drone camera"
        syncCameraRotation()
    }
    private val placeholder = TextView(context).apply {
        gravity = Gravity.CENTER
        setTextColor(muted)
        textSize = 16f
    }
    private val telemetry = TextView(context).apply {
        gravity = Gravity.CENTER
        textSize = 13f
        typeface = Typeface.create("sans-serif-medium",Typeface.NORMAL)
        setTextColor(light)
        val v = (resources.displayMetrics.density * 10).roundToInt()
        setPadding(v,v,v,v)
    }
    init {
        orientation = VERTICAL
        val frame = FrameLayout(context)
        frame.setBackgroundColor(0xff03070b.toInt())
        frame.addView(video,FrameLayout.LayoutParams(-1,-1))
        frame.addView(placeholder,FrameLayout.LayoutParams(-1,-1))
        addView(frame,LayoutParams(-1,0,1f))
        addView(telemetry,LayoutParams(-1,-2))
    }

    fun rotateCamera() {
        context.cameraInverted = !context.cameraInverted
        video.syncCameraRotation()
    }

    fun display(stats: FeedStats, latest: Picture?, now: Long, switches: Int = 0): String {
        val current = latest?.takeIf { now - it.whenMs in 0L..599L }
        if (current == null) clear() else video.setImageBitmap(current.bitmap)
        placeholder.visibility = if (current == null) View.VISIBLE else View.GONE
        val dimensions = current?.let { "${it.bitmap.width} × ${it.bitmap.height}   ·   " }.orEmpty()
        telemetry.text = "$dimensions${stats.decoded} frames   ·   ${stats.count} packets"
        if (switches > 0) telemetry.append("\nSwitch requests sent  $switches   ·   Check the image")
        if (current != null) return "LIVE"
        val waiting = stats.decoded == 0 && latest == null
        placeholder.text = when {
            !waiting -> "Waiting for a fresh frame…"
            stats.count > 0 -> "Receiving packets. Waiting for a picture…"
            else -> "Waiting for the camera…"
        }
        return if (waiting) "WAITING" else "STALE"
    }

    fun clear() { video.setImageDrawable(null) }
}

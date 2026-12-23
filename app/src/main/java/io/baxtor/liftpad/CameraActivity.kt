package io.baxtor.liftpad

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.*
import android.view.*
import android.widget.*
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.math.roundToInt

private class Traffic(context: Context) : View(context) {
    var stats = FeedStats()
        set(value) { field = value; invalidate() }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(canvas: Canvas) {
        val bins = stats.bins
        val peak = (bins.maxOrNull() ?: 0).coerceAtLeast(1)
        val step = width.toFloat() / bins.size
        val d = resources.displayMetrics.density
        bins.forEachIndexed { i, n ->
            val h = (height * (n.toFloat()/peak)).coerceAtLeast(d * 2)
            p.color = when {
                n > 0 -> mint
                (i+1)*BIN_MS <= stats.elapsedMs -> muted
                else -> edge
            }
            canvas.drawRoundRect(i*step, height-h, (i+.72f)*step, height.toFloat(), 1.4f*d, 1.4f*d, p)
        }
    }
}

class CameraActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private var probe: CameraProbe? = null
    private var result: ProbeResult? = null
    private var saving = false
    private var saved = false
    private lateinit var state: TextView
    private lateinit var rx: TextView
    private lateinit var rate: TextView
    private lateinit var frames: TextView
    private lateinit var sizes: TextView
    private lateinit var clock: TextView
    private lateinit var hint: TextView
    private lateinit var description: TextView
    private lateinit var graph: Traffic
    private lateinit var picture: ImageView
    private lateinit var notes: LinearLayout
    private lateinit var confirm: CheckBox
    private lateinit var monitor: LiveMonitor
    private lateinit var liveButton: Button
    private lateinit var rotateButton: Button
    private lateinit var switchButton: Button
    private lateinit var heading: TextView
    private lateinit var primary: Button
    private lateinit var secondary: Button
    private lateinit var scroll: ScrollView
    private lateinit var message: TextView
    private fun dp(i: Int) = (i * resources.displayMetrics.density).roundToInt()
    private fun box(color: Int, radius: Int = 16) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }
    private fun stack(row: Boolean = false) = LinearLayout(this).apply {
        orientation = if (row) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        if (row) gravity = Gravity.CENTER_VERTICAL
    }
    private fun fill(h: Int = -2) = LinearLayout.LayoutParams(-1, if (h < 0) h else dp(h))
    private fun flex(h: Int = -2) = LinearLayout.LayoutParams(0, if (h < 0) h else dp(h), 1f)
    private fun LinearLayout.gap(i: Int) = addView(Space(context),dp(i),dp(i))
    private fun label(value: String, size: Int = 14, color: Int = light, bold: Boolean = false) =
        TextView(this).apply {
            text = value
            setTextColor(color)
            textSize = size.toFloat()
            if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setLineSpacing(dp(2).toFloat(),1f)
            includeFontPadding = false
        }
    private fun section(name: String) = stack().apply {
        setPadding(dp(16),dp(16),dp(16),dp(16))
        background = box(slate)
        addView(label(name,12,muted,true).apply { letterSpacing = .08f })
        gap(12)
    }
    private fun button(onTap: () -> Unit) = Button(this).apply {
        isAllCaps = false
        textSize = 15f
        stateListAnimator = null
        background = box(edge,13)
        setTextColor(light)
        setPadding(dp(4),0,dp(4),0)
        setOnClickListener { onTap() }
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        if (Build.VERSION.SDK_INT in 30..34) window.setDecorFitsSystemWindows(false)
        val root = stack().apply {
            setBackgroundColor(bg)
            if (Build.VERSION.SDK_INT >= 30) setOnApplyWindowInsetsListener { view, insets ->
                val e = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                view.setPadding(e.left,e.top,e.right,e.bottom)
                insets
            }
        }
        val head = stack(true).apply { setPadding(dp(16),dp(12),dp(16),dp(12)) }
        head.addView(ImageView(this).apply { setImageResource(R.drawable.mark) }, dp(34), dp(34))
        head.gap(10)
        heading = label("Camera check",21,light,true)
        head.addView(heading,flex())
        state = label("",11,mint,true).apply {
            setPadding(dp(10),dp(7),dp(10),dp(7))
            letterSpacing = .05f
        }
        head.addView(state)
        root.addView(head, fill())
        scroll = ScrollView(this)
        val body = stack().apply { setPadding(dp(16),dp(4),dp(16),dp(12)) }
        val card = section("INCOMING DATA")
        val numbers = stack(true)
        fun metric(title: String, color: Int): TextView {
            val col = stack()
            val value = label("0",23,color,true).apply {
                maxLines = 1
                setAutoSizeTextTypeUniformWithConfiguration(12,23,1,android.util.TypedValue.COMPLEX_UNIT_SP)
            }
            col.addView(value, fill(31))
            col.gap(3)
            col.addView(label(title,12,muted))
            numbers.addView(col,flex())
            return value
        }
        rx = metric("Packets",mint)
        rate = metric("Avg KiB/s",blue)
        frames = metric("Frames",light)
        card.addView(numbers,fill())
        card.gap(14)
        graph = Traffic(this)
        card.addView(graph,fill(62))
        card.gap(6)
        val range = stack(true)
        clock = label("",12,muted)
        range.addView(clock,flex())
        sizes = label("",12,muted)
        range.addView(sizes)
        card.addView(range,fill())
        body.addView(card,fill())
        body.gap(12)
        val camera = section("CAMERA STREAM")
        picture = ImageView(this).apply {
            syncCameraRotation()
            scaleType = ImageView.ScaleType.FIT_CENTER
            adjustViewBounds = true
            maxHeight = dp(210)
            contentDescription = "Live camera preview"
        }
        camera.addView(picture,fill())
        hint = label("",16,light,true)
        camera.addView(hint,fill())
        camera.gap(7)
        description = label("",14,muted)
        camera.addView(description,fill())
        body.addView(camera,fill())
        body.gap(12)
        notes = section("BEFORE YOU START")
        notes.addView(label("Disconnect the battery and remove all four propellers. Keep the original remote off.",14,amber),fill())
        notes.gap(10)
        notes.addView(label("Close RCFPVPro and PCAPdroid. Aim the camera at a blank wall. Power on the drone and join its Wi-Fi. Keep clear of the motors."),fill())
        notes.gap(6)
        confirm = CheckBox(this).apply {
            text = "All propellers are off and the drone is on a level surface."
            textSize = 14f
            setTextColor(light)
            minHeight = dp(52)
            setOnCheckedChangeListener { _, _ -> render() }
        }
        notes.addView(confirm,fill())
        body.addView(notes,fill())
        body.gap(12)
        message = label("",14,amber)
        camera.addView(message,fill())
        body.addView(label("A diagnostic ZIP can contain images. Only Save ZIP writes a file. Live view never records a sample.",13,muted),fill())
        scroll.addView(body, ViewGroup.LayoutParams(-1,-2))
        root.addView(scroll, LinearLayout.LayoutParams(-1,0,1f))
        monitor = LiveMonitor(this)
        root.addView(monitor, LinearLayout.LayoutParams(-1,0,1f))
        val actions = stack(true).apply { setPadding(dp(16),dp(8),dp(16),dp(12)) }
        secondary = button {
            if (result != null) discard { clear() } else finish()
        }
        primary = button {
            when {
                probe != null -> probe?.stop()
                result != null -> chooseFile()
                confirm.isChecked && hasWindowFocus() -> begin(false)
            }
        }
        liveButton = button {
            if (confirm.isChecked && hasWindowFocus()) begin(true)
        }.apply {
            background = box(mint,13)
            setTextColor(bg)
            text = "Live view"
        }
        actions.addView(secondary,dp(68),dp(50))
        rotateButton = button {
            monitor.rotateCamera()
            picture.syncCameraRotation()
        }.apply { text = "Rotate 180°" }
        switchButton = button { if (hasWindowFocus()) probe?.requestSwitch() }.apply {
            text = "R1 · Switch"
            contentDescription = "Switch camera with R1"
            setTextColor(bg)
            background = box(mint,13)
        }
        actions.addView(switchButton,flex(50))
        actions.addView(rotateButton,flex(50).apply { marginStart = dp(8) })
        actions.addView(primary,flex(50).apply { marginStart = dp(10) })
        actions.addView(liveButton,flex(50).apply { marginStart = dp(10) })
        root.addView(actions,fill())
        setContentView(root)
        result = lastNonConfigurationInstance as? ProbeResult
        render()
    }

    private fun begin(live: Boolean) {
        if (probe != null || result != null || saving || !confirm.isChecked) return
        saved = false
        message.text = ""
        val session = CameraProbe(live)
        probe = session
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        scroll.scrollTo(0,0)
        render()
        handler.post(tick)
        session.start(applicationContext) { finished ->
            handler.post {
                if (isDestroyed || isFinishing || session !== probe) return@post
                handler.removeCallbacks(tick)
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                probe = null
                showResult(finished)
            }
        }
    }

    internal fun showResult(finished: ProbeResult) {
        result = finished.takeIf { !it.live && it.stats.count > 0 }
        message.text = when (finished.end) {
            ProbeEnd.ERROR -> finished.message
            ProbeEnd.WIFI_CHANGED -> "Stopped because the Wi-Fi connection changed."
            ProbeEnd.STOPPED -> if (finished.live) "Live view stopped. ${finished.stats.decoded} frames decoded." else "Check stopped."
            ProbeEnd.LIMIT -> "The sample reached its size limit."
            ProbeEnd.FINISHED -> when {
                finished.live -> "Live view stopped after 10 seconds without packets. ${finished.stats.decoded} frames decoded."
                result == null -> "No packets arrived in 10 seconds. Check the drone Wi-Fi and close other drone apps."
                else -> ""
            }
        }
        confirm.isChecked = false
        render()
    }

    private val tick = object : Runnable {
        override fun run() {
            if (probe == null) return
            render()
            handler.postDelayed(this,if (probe?.live == true) 40L else 80L)
        }
    }

    internal fun render(session: CameraProbe? = probe) {
        val running = session != null
        val ready = result != null
        val stats = session?.stats ?: result?.stats ?: FeedStats()
        val live = session?.live == true
        switchButton.visibility = if (live) View.VISIBLE else View.GONE
        switchButton.isEnabled = session?.canSwitch() == true
        switchButton.alpha = if (switchButton.isEnabled) 1f else .45f
        if (live && monitor.visibility == View.VISIBLE) {
            refreshMonitor(stats,session?.picture,session?.switches ?: 0)
            return
        }
        scroll.visibility = if (live) View.GONE else View.VISIBLE
        monitor.visibility = if (live) View.VISIBLE else View.GONE
        if (!live) monitor.clear()
        heading.text = if (live) "Live view" else "Camera check"
        liveButton.visibility = if (running || ready) View.GONE else View.VISIBLE
        liveButton.isEnabled = !saving && !running && !ready && confirm.isChecked
        liveButton.alpha = if (liveButton.isEnabled) 1f else .43f
        secondary.visibility = if (live) View.GONE else View.VISIBLE
        rotateButton.visibility = if (live) View.VISIBLE else View.GONE
        val badge = when {
            saving -> "SAVING"
            running -> "LISTENING"
            saved -> "SAVED"
            ready -> "CAPTURED"
            message.text.isNotEmpty() -> "STOPPED"
            else -> "READY"
        }
        state.text = badge
        state.background = box(if (running) 0xff41301f.toInt() else 0xff183a38.toInt(),9)
        state.setTextColor(if (running) amber else mint)
        rx.text = stats.count.toString()
        rate.text = String.format(Locale.US,"%.1f",stats.bytes / 1024.0 * 1000 / stats.elapsedMs.coerceAtLeast(1))
        frames.text = stats.decoded.toString()
        graph.stats = stats
        clock.text = String.format(Locale.US,"%.1f / 10 s",minOf(CHECK_MS,stats.elapsedMs) / 1000.0)
        sizes.text = if (stats.count == 0) "0 B" else if (stats.smallest == stats.largest) "${stats.largest} B each"
            else "${stats.smallest} to ${stats.largest} B"
        val pictureNow = session?.picture?.takeIf { SystemClock.elapsedRealtime() - it.whenMs < 600 }
        picture.visibility = if (pictureNow == null) View.GONE else View.VISIBLE
        picture.setImageBitmap(pictureNow?.bitmap)
        hint.text = when {
            ready -> stats.hint
            running && stats.count == 0 -> "Waiting for camera data…"
            running -> stats.hint
            message.text.isNotEmpty() -> "Check ended"
            else -> "Live view or camera check"
        }
        description.text = when {
            saved -> "Your sample is saved. Clear it to start another check."
            ready -> String.format(Locale.US, "%,d bytes captured. Disconnect the battery. Save the ZIP even if the frame count is zero.", stats.bytes)
            running -> "Listening on port 7070. No flight commands are sent."
            message.text.isNotEmpty() -> "Disconnect the drone battery when you finish."
            else -> "Live view lets you try switching cameras with R1. Start check captures 10 seconds of data. Neither sends flight commands."
        }
        notes.visibility = if (running || ready) View.GONE else View.VISIBLE
        message.visibility = if (message.text.isEmpty()) View.GONE else View.VISIBLE
        message.setPadding(0,dp(10),0,0)
        primary.text = when {
            saving -> "Saving…"
            live -> "Stop view"
            running -> "Stop check"
            ready -> "Save ZIP"
            else -> "Start check"
        }
        primary.setTextColor(if (running || ready) bg else light)
        primary.background = box(when {
            running -> amber
            ready -> mint
            else -> edge
        },13)
        primary.isEnabled = !saving && (running || ready || confirm.isChecked)
        primary.alpha = if (primary.isEnabled) 1f else .43f
        secondary.text = if (ready) "Clear" else "Back"
        secondary.isEnabled = !running && !saving
        secondary.alpha = if (secondary.isEnabled) 1f else .4f
        if (live) refreshMonitor(stats, session?.picture,session?.switches ?: 0)
    }

    private fun refreshMonitor(stats: FeedStats, latest: Picture?, switches: Int) {
        val badge = monitor.display(stats, latest, SystemClock.elapsedRealtime(),switches)
        if (state.text.toString() == badge) return
        state.text = badge
        state.setTextColor(if (badge == "LIVE") mint else amber)
        state.background = box(if (badge == "LIVE") 0xff183a38.toInt() else 0xff41301f.toInt(),9)
    }

    private fun discard(then: () -> Unit) {
        if (saved || result == null) return then()
        AlertDialog.Builder(this).setTitle("Discard this sample?")
            .setMessage("You haven’t saved the ZIP yet.")
            .setNegativeButton("Keep", null)
            .setPositiveButton("Discard") { _, _ -> then() }.show()
    }

    private fun clear() {
        result = null
        saved = false
        message.text = ""
        confirm.isChecked = false
        render()
    }

    @Suppress("DEPRECATION")
    private fun chooseFile() {
        if (probe != null || result == null || saving) return
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/zip"
            putExtra(Intent.EXTRA_TITLE,"Liftpad-camera.zip")
        }
        try { startActivityForResult(intent, 20) }
        catch (_: android.content.ActivityNotFoundException) {
            message.text = "No document picker available. Enable Android Files and try again."
            render()
        }
    }

    @Deprecated("Uses the platform document picker without AndroidX dependencies")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode,resultCode,data)
        if (requestCode != 20 || resultCode != RESULT_OK || saving) return
        val uri = data?.data ?: return
        val capture = result ?: return
        if (uri.scheme != "content") return
        saving = true
        render()
        val resolver = applicationContext.contentResolver
        thread(name = "Export camera ZIP") {
            val ok = runCatching {
                val out = checkNotNull(resolver.openOutputStream(uri, "w"))
                capture.trace.writeZip(out, capture.stats.elapsedMs, capture.end)
            }.isSuccess
            handler.post {
                if (isDestroyed || isFinishing) return@post
                saving = false
                saved = saved || ok
                message.text = if (ok) "" else "Save failed. Choose a writable folder and try again."
                render()
            }
        }
    }
    @Suppress("DEPRECATION")
    override fun onRetainNonConfigurationInstance(): Any? = result
    override fun onWindowFocusChanged(focus: Boolean) {
        super.onWindowFocusChanged(focus)
        if (!focus) probe?.stop()
    }
    override fun onPause() {
        probe?.stop()
        super.onPause()
    }
    override fun onDestroy() {
        probe?.stop()
        probe = null
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
    @Deprecated("Back stops an active check and offers to keep unsaved samples")
    override fun onBackPressed() {
        when {
            saving -> return
            probe != null -> probe?.stop()
            else -> discard { finish() }
        }
    }
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.isFromSource(InputDevice.SOURCE_GAMEPAD) || event.isFromSource(InputDevice.SOURCE_JOYSTICK)) {
            if (event.keyCode == KeyEvent.KEYCODE_BUTTON_R1 && event.action == KeyEvent.ACTION_DOWN &&
                event.repeatCount == 0 && !event.isCanceled && hasWindowFocus() &&
                SystemClock.uptimeMillis()-event.eventTime in 0L..150L) probe?.requestSwitch()
            if (event.action == KeyEvent.ACTION_DOWN && event.keyCode == KeyEvent.KEYCODE_BUTTON_B) probe?.stop()
            return true
        }
        return super.dispatchKeyEvent(event)
    }
}

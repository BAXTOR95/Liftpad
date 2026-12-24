package io.baxtor.liftpad

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.input.InputManager
import android.os.Bundle
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.*
import android.widget.*
import kotlin.math.roundToInt

class MainActivity : Activity(), InputManager.InputDeviceListener {
    private val ui = Handler(Looper.getMainLooper())
    private val inputs by lazy { getSystemService(Context.INPUT_SERVICE) as InputManager }
    private val prefs by lazy { getSharedPreferences("controls", MODE_PRIVATE) }
    private var tuning = Tuning()
    private var padId: Int? = null
    private var raw = Pad()
    private var lastEvent = -1L
    private var r1 = -1L
    private var link: BenchLink? = null
    private var visible = false
    private var compact = false
    private var startToken = 0
    private var message = ""
    private var lastRun = ""
    private lateinit var status: TextView
    private lateinit var device: TextView
    private lateinit var panel: Panel
    private lateinit var tuneButton: Button
    private lateinit var testButton: Button
    private lateinit var cameraButton: Button
    private lateinit var flightButton: Button
    private lateinit var triggerButton: Button
    private lateinit var instruction: TextView
    private lateinit var rawLabel: TextView
    private lateinit var output: TextView
    private lateinit var stats: TextView
    private lateinit var picture: ImageView
    private val meters = mutableListOf<Pair<Meter, TextView>>()
    private val hex = Array(256) { it.toString(16).uppercase().padStart(2, '0') }

    private fun dp(n: Int) = (n * resources.displayMetrics.density).roundToInt()
    private fun fill(height: Int = -2) = LinearLayout.LayoutParams(-1, if (height < 0) height else dp(height))
    private fun weighted(height: Int = -2) = LinearLayout.LayoutParams(0, if (height < 0) height else dp(height), 1f)
    private fun shape(color: Int, corner: Int = 16) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(corner).toFloat()
    }
    private fun stack(horizontal: Boolean = false) = LinearLayout(this).apply {
        orientation = if (horizontal) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        if (horizontal) gravity = Gravity.CENTER_VERTICAL
    }
    private fun tile() = stack().apply {
        background = shape(slate)
        val v = dp(if (compact) 8 else 14)
        setPadding(dp(15), v, dp(15), v)
    }
    private fun text(value: String, sp: Int = 14, color: Int = light, bold: Boolean = false) = TextView(this).apply {
        text = value
        textSize = sp.toFloat()
        setTextColor(color)
        if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        includeFontPadding = false
        setLineSpacing(dp(2).toFloat(), 1f)
    }
    private fun action(value: String, color: Int, foreground: Int, fn: () -> Unit) = Button(this).apply {
        text = value
        isAllCaps = false
        textSize = 15f
        stateListAnimator = null
        minWidth = 0
        minimumWidth = 0
        setPadding(dp(16), 0, dp(16), 0)
        background = shape(color, 13)
        setTextColor(foreground)
        setOnClickListener { fn() }
    }
    private fun LinearLayout.gap(n: Int = 12) = addView(Space(context), dp(n), dp(n))
    private fun LinearLayout.caption(title: String) {
        addView(text(title, 12, muted, true).apply { letterSpacing = .08f })
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        tuning = Tuning(prefs.getInt("strafe", 30), prefs.getInt("forward", 30),
            prefs.getInt("turn", 30), prefs.getInt("lift", 30), prefs.getInt("dead", 10),
            prefs.getBoolean("swap", false))
        val wide = resources.configuration.screenWidthDp >= 670
        compact = wide && resources.configuration.screenHeightDp < 510
        val root = stack()
        root.setBackgroundColor(bg)
        if (Build.VERSION.SDK_INT >= 30) {
            @Suppress("DEPRECATION")
            if (Build.VERSION.SDK_INT < 35) window.setDecorFitsSystemWindows(false)
            root.setOnApplyWindowInsetsListener { v, insets ->
                val edges = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                v.setPadding(edges.left, edges.top, edges.right, edges.bottom)
                insets
            }
        }
        val titleRow = stack(true)
        titleRow.setPadding(dp(17), dp(if (compact) 3 else 10), dp(16), dp(if (compact) 3 else 8))
        titleRow.addView(ImageView(this).apply { setImageResource(io.baxtor.liftpad.R.drawable.mark) }, dp(36), dp(36))
        titleRow.gap(10)
        titleRow.addView(text("Liftpad Lab", 23, light, true), weighted())
        status = text("PREVIEW", 11, mint, true).apply {
            background = shape(0xff183a38.toInt(), 9)
            letterSpacing = .06f
            setPadding(dp(10),dp(7),dp(10),dp(7))
        }
        titleRow.addView(status)
        root.addView(titleRow, fill())
        flightButton = action("Flight mode",mint,bg) {
            if (link == null) startActivity(Intent(this,FlightActivity::class.java)
                .putExtra("device",padId ?: -1))
        }.apply {
            typeface = Typeface.create("sans-serif-medium",Typeface.NORMAL)
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(0xffb7fced.toInt(),mint,0xff60cfde.toInt())).apply { cornerRadius = dp(13).toFloat() }
            setCompoundDrawablesWithIntrinsicBounds(R.drawable.flight,0,R.drawable.enter,0)
            compoundDrawablePadding = dp(10)
            contentDescription = "Flight mode. Open landscape cockpit in offline practice"
        }
        root.addView(flightButton,fill(if (compact) 44 else 51).apply {
            setMargins(dp(16),dp(2),dp(16),dp(if(compact) 4 else 8))
        })
        val scroll = ScrollView(this).apply { isFillViewport = true }
        val body = stack(wide).apply {
            gravity = Gravity.TOP
            val v = dp(if (compact) 2 else 6)
            setPadding(dp(16), v, dp(16), v)
        }
        val left = stack()
        val right = stack()
        val inputCard = tile()
        val controllerRow = stack(true)
        controllerRow.addView(text("CONTROLLER",12,muted,true).apply { letterSpacing = .08f },weighted())
        triggerButton = action("Triggers  ›",0xff183a38.toInt(),mint) {
            if (link == null) startActivity(Intent(this, TriggerActivity::class.java)
                .putExtra("device",padId ?: -1))
        }.apply {
            textSize = 14f
            contentDescription = "Triggers. Practice Triangle, Cross, Circle and vertical movement"
        }
        controllerRow.addView(triggerButton,dp(116),dp(if (compact) 36 else 44))
        inputCard.addView(controllerRow,fill())
        inputCard.gap(5)
        device = text("", 16, light, true).apply { maxLines = 2 }
        inputCard.addView(device, fill())
        panel = Panel(this) { simulated ->
            if (link == null && padId == null) {
                raw = simulated
                render()
            }
        }
        inputCard.addView(panel, fill(if (compact) 145 else if (wide) 184 else 206))
        left.addView(inputCard, fill())
        left.gap(if (compact) 6 else 12)
        instruction = text("", if (compact) 13 else 14, muted)
        instruction.setPadding(dp(3), 0, dp(3), 0)
        left.addView(instruction, fill())
        picture = ImageView(this).apply {
            adjustViewBounds = true
            maxHeight = dp(280)
            scaleType = ImageView.ScaleType.FIT_CENTER
            visibility = View.GONE
            contentDescription = "Live bench camera"
        }
        left.addView(picture, fill())
        val movement = tile()
        movement.caption("PILOT INPUT")
        movement.gap(7)
        listOf("Strafe", "Forward", "Turn", "Altitude").forEachIndexed { i, label ->
            val row = stack(true)
            val color = if (i < 2) mint else blue
            row.addView(text(label, 14), dp(77), -2)
            val meter = Meter(this, color)
            val value = text("0%", 13, color).apply {
                gravity = Gravity.END
                typeface = Typeface.MONOSPACE
            }
            row.addView(meter, weighted(24))
            row.addView(value, dp(60), -2)
            movement.addView(row, fill(if (compact) 25 else 34))
            meters.add(meter to value)
        }
        right.addView(movement, fill())
        right.gap(if (compact) 6 else 12)
        val packet = tile()
        rawLabel = text("", 12, muted, true).apply { letterSpacing = .065f }
        output = text("", if (compact) 13 else 14, light).apply {
            typeface = Typeface.MONOSPACE
            setLineSpacing(dp(5).toFloat(), 1f)
        }
        stats = text("", 12, muted)
        packet.addView(rawLabel, fill())
        packet.gap(if (compact) 5 else 9)
        packet.addView(output, fill())
        packet.gap(if (compact) 4 else 8)
        packet.addView(stats, fill())
        right.addView(packet, fill())
        body.addView(left, if (wide) weighted() else fill())
        body.gap()
        body.addView(right, if (wide) weighted() else fill())
        scroll.addView(body, ViewGroup.LayoutParams(-1, -2))
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val actions = stack(true)
        actions.setPadding(dp(16),dp(if (compact) 3 else 7),dp(16),dp(if (compact) 4 else 12))
        tuneButton = action("Tune", edge, light) { tune() }
        actions.addView(tuneButton, dp(68), dp(49))
        actions.gap()
        testButton = action("Bench test", edge, light) {
            if (link == null) confirmBench() else endBench("Stopped. Preview is offline.")
        }
        cameraButton = action("Camera check", mint, bg) {
            if (link == null) startActivity(Intent(this, CameraActivity::class.java))
        }
        for (b in listOf(tuneButton, testButton, cameraButton)) {
            b.setPadding(dp(4), 0, dp(4), 0)
            b.setAutoSizeTextTypeUniformWithConfiguration(11, 15, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
            b.maxLines = 1
        }
        actions.addView(testButton, weighted(49))
        actions.gap(9)
        actions.addView(cameraButton, weighted(49))
        root.addView(actions, fill())
        setContentView(root)
        render()
    }

    private fun render() {
        val session = link
        val state = session?.status?.get()
        val connected = padId?.let { inputs.getInputDevice(it) }
        val mix = Mixer.map(raw, tuning)
        panel.pad = raw
        panel.canSimulate = session == null && connected == null
        device.text = connected?.name ?: "Move a stick to connect"
        instruction.text = when {
            session == null && message.isNotEmpty() -> message
            session == null && connected == null -> "Pair your DualSense in Bluetooth settings, or drag the controls here to preview. Nothing is sent."
            session == null -> "Left stick to move, right stick to turn. R2 climbs and L2 descends. Preview sends nothing."
            state?.sent == 0 -> "Checking the drone Wi-Fi…"
            state?.mode == BenchGate.Mode.NEUTRAL -> "Neutral only. Keep propellers off. The controls show local input."
            state?.mode == BenchGate.Mode.RESET -> "Output centered. Release R1 and center both sticks and triggers."
            state?.mode == BenchGate.Mode.HELD -> "Limited output. Release R1 to center. Keep propellers off."
            else -> "Center the controls, hold R1, then move one axis immediately. Keep propellers off."
        }
        mix.values().forEachIndexed { i, v ->
            meters[i].first.level = v
            val amount = (v * 100).roundToInt()
            meters[i].second.text = (if (amount > 0) "+" else "") + amount + "%"
        }
        val bytes = Wire.frame(state?.channels ?: mix.encode(tuning.swapVertical))
        fun line(indices: IntRange) = indices.joinToString(" ") { hex[bytes[it].toInt() and 255] }
        output.text = if (compact) {
            bytes.asList().chunked(2).joinToString(" ") { pair -> pair.joinToString("") { hex[it.toInt() and 255] } }
        } else line(0..6) + "\n" + line(7..13)
        val layout = if (tuning.swapVertical) "Height C" else "Height B"
        rawLabel.text = when {
            state == null -> "PACKET PREVIEW"
            state.sent == 0 -> "WAITING FOR WI-FI"
            else -> "LAST PACKET SENT"
        }
        stats.text = if (session == null || state == null) {
            "14 bytes   /   $layout   /   No Wi-Fi output" + lastRun
        } else {
            "${state.sent} sent   /   ${session.received} RX   /   ${session.decoded} frames\n$layout   /   Delivery unconfirmed"
        }
        val image = session?.picture?.get()?.takeIf { SystemClock.elapsedRealtime() - it.whenMs < 600 }
        picture.visibility = if (image == null) View.GONE else View.VISIBLE
        picture.setImageBitmap(image?.bitmap)
        status.text = if (state == null) "PREVIEW" else "BENCH  ${state.seconds}s"
        status.setTextColor(if (state == null) mint else amber)
        tuneButton.isEnabled = session == null
        tuneButton.alpha = if (session == null) 1f else .4f
        testButton.text = if (session == null) "Bench test" else "Stop test"
        cameraButton.isEnabled = session == null
        flightButton.isEnabled = session == null
        flightButton.alpha = if (session == null) 1f else .35f
        triggerButton.isEnabled = session == null
        triggerButton.alpha = if (session == null) 1f else .35f
        cameraButton.alpha = if (session == null) 1f else .35f
        testButton.backgroundTintList = android.content.res.ColorStateList.valueOf(if (session == null) edge else amber)
        testButton.setTextColor(if (session == null) light else bg)
    }

    private fun dialogBody() = stack().apply { setPadding(dp(22),dp(14),dp(22),dp(4)) }
    private fun scroll(body: View) = ScrollView(this).apply { addView(body) }

    private fun tune() {
        if (link != null) return
        val body = dialogBody()
        val values = listOf(tuning.strafe, tuning.forward, tuning.turn, tuning.lift, tuning.dead)
        val sliders = listOf("Strafe", "Forward / back", "Turn", "Altitude", "Stick dead zone").mapIndexed { i, name ->
            val label = text("", 14, light, true)
            body.addView(label, fill())
            val bar = SeekBar(this).apply {
                max = if (i == 4) 30 else 100
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(view: SeekBar, value: Int, user: Boolean) {
                        label.text = "$name   $value%"
                    }
                    override fun onStartTrackingTouch(view: SeekBar) = Unit
                    override fun onStopTrackingTouch(view: SeekBar) = Unit
                })
                progress = values[i]
                label.text = "$name   $progress%"
                contentDescription = name
            }
            body.addView(bar, fill(42))
            bar
        }
        val swap = CheckBox(this).apply {
            text = "Swap the height and forward channels"
            isChecked = tuning.swapVertical
        }
        body.addView(swap)
        body.addView(text("Height uses B by default, or C when swapped. Physical direction is unverified. Bench output stays limited to 12 steps from center.", 13, muted))
        AlertDialog.Builder(this).setTitle("Tune controls").setView(scroll(body))
            .setNegativeButton("Cancel", null)
            .setNeutralButton("Reset") { _, _ -> save(Tuning()) }
            .setPositiveButton("Save") { _, _ ->
                save(Tuning(sliders[0].progress, sliders[1].progress, sliders[2].progress,
                    sliders[3].progress, sliders[4].progress, swap.isChecked))
            }.show()
    }

    private fun save(settings: Tuning) {
        tuning = settings
        prefs.edit().putInt("strafe", settings.strafe).putInt("forward", settings.forward)
            .putInt("turn", settings.turn).putInt("lift", settings.lift)
            .putInt("dead", settings.dead).putBoolean("swap", settings.swapVertical).apply()
        render()
    }

    private fun confirmBench() {
        val body = dialogBody()
        body.addView(text("Remove all four propellers with the battery disconnected. Close RCFPVPro, then power the drone and join its Wi-Fi. Keep fingers clear of the motors.", 15))
        body.gap()
        body.addView(text("This sends real UDP packets for up to 30 seconds. It cannot land or cut motor power. Disconnect the battery after the test.", 14, amber))
        body.gap()
        val confirm = CheckBox(this).apply { text = "All propellers are removed and the drone is on the bench." }
        val axes = CheckBox(this).apply {
            text = "Allow limited stick output with R1"
            isEnabled = padId != null && raw.centered()
        }
        body.addView(confirm, fill())
        body.addView(axes, fill())
        body.addView(text(if (axes.isEnabled) "Leave unchecked for the first test. The app will send only centered controls after the handshake."
            else "For a stick test, first move and release a paired controller in Preview.", 13, muted))
        val dialog = AlertDialog.Builder(this).setTitle("Bench test only").setView(scroll(body))
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Start test") { _, _ ->
                if (confirm.isChecked && visible && link == null) {
                    val limited = axes.isChecked && padId != null && raw.centered()
                    // Wait until the dialog window has closed and focus is back.
                    val token = ++startToken
                    ui.postDelayed({
                        if (token != startToken) return@postDelayed
                        if (visible && hasWindowFocus() && link == null && (!limited || padId != null && raw.centered())) beginBench(limited)
                        else if (visible) { message = "Focus changed. Try again in Preview."; render() }
                    }, 180L)
                }
            }.show()
        val go = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        go.isEnabled = false
        confirm.setOnCheckedChangeListener { _, checked -> go.isEnabled = checked }
    }

    private fun beginBench(axes: Boolean) {
        r1 = -1
        if (padId == null) raw = Pad()
        val session = BenchLink(this, tuning, axes) { completed, result ->
            ui.post { if (link === completed) endBench(result) }
        }
        link = session
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        session.start()
        ui.post(tick)
    }
    private val tick = object : Runnable {
        override fun run() {
            if (link == null || !visible) return
            render()
            ui.postDelayed(this, 80)
        }
    }

    private fun endBench(reason: String) {
        link?.let { run ->
            val count = run.status.get().sent
            lastRun = "\nLast test   $count sent   /   ${run.received} RX   /   ${run.decoded} frames"
            run.close()
        }
        link = null
        r1 = -1
        ui.removeCallbacks(tick)
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        message = reason
        render()
    }

    private fun resetInput(reason: String) {
        startToken++
        padId = null
        raw = Pad()
        r1 = -1
        lastEvent = -1
        if (link != null) endBench(reason) else render()
    }

    override fun onResume() {
        super.onResume()
        picture.syncCameraRotation()
        visible = true
        inputs.registerInputDeviceListener(this, ui)
    }
    override fun onPause() {
        visible = false
        inputs.unregisterInputDeviceListener(this)
        resetInput("Test ended when Liftpad left the foreground.")
        super.onPause()
    }
    override fun onWindowFocusChanged(focus: Boolean) {
        super.onWindowFocusChanged(focus)
        if (!focus && link != null) resetInput("Test ended when Liftpad lost focus.")
    }
    override fun onInputDeviceRemoved(id: Int) {
        if (id == padId) resetInput("Controller disconnected. Test ended.")
    }
    override fun onInputDeviceChanged(id: Int) {
        if (id == padId) resetInput("Controller changed. Test ended.")
    }
    override fun onInputDeviceAdded(id: Int) = Unit

    private fun update(eventTime: Long) {
        lastEvent = eventTime
        link?.sample?.set(Sample(raw, lastEvent, r1))
        if (link == null) {
            message = ""
            render()
        }
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (!visible || !hasWindowFocus() || !event.isFromSource(InputDevice.SOURCE_JOYSTICK) ||
            event.action != MotionEvent.ACTION_MOVE) return super.dispatchGenericMotionEvent(event)
        val device = event.device ?: return false
        if (padId != null && padId != device.id) return true
        if (SystemClock.uptimeMillis() - event.eventTime !in 0L..200L) return true
        padId = device.id
        raw = AndroidPad.read(event, device, raw)
        update(event.eventTime)
        return true
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (!event.isFromSource(InputDevice.SOURCE_GAMEPAD) && !event.isFromSource(InputDevice.SOURCE_JOYSTICK))
            return super.dispatchKeyEvent(event)
        // Do not let a face button silently click a focused Android button.
        if (!hasWindowFocus() || event.deviceId != padId) return true
        val down = event.action == KeyEvent.ACTION_DOWN && !event.isCanceled
        if (event.repeatCount > 0 && down) return true
        val device = event.device ?: return true
        fun analog(one: Int, two: Int) = device.getMotionRange(one) != null || device.getMotionRange(two) != null
        when (event.keyCode) {
            KeyEvent.KEYCODE_BUTTON_R1 -> {
                if (down && (!raw.centered() || link?.axes != true)) return true
                r1 = if (down) event.eventTime else -1L
            }
            KeyEvent.KEYCODE_BUTTON_L2 -> if (!analog(MotionEvent.AXIS_LTRIGGER, MotionEvent.AXIS_BRAKE)) {
                raw = raw.copy(l2 = if (down) 1f else 0f)
            } else return true
            KeyEvent.KEYCODE_BUTTON_R2 -> if (!analog(MotionEvent.AXIS_RTRIGGER, MotionEvent.AXIS_GAS)) {
                raw = raw.copy(r2 = if (down) 1f else 0f)
            } else return true
            KeyEvent.KEYCODE_BUTTON_B -> {
                if (down && link != null) endBench("Test stopped with Circle. Output is offline.")
                return true
            }
            else -> return true
        }
        update(event.eventTime)
        return true
    }
}

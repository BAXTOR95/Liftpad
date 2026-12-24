package io.baxtor.liftpad

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.input.InputManager
import android.os.*
import android.view.*
import android.widget.*
import kotlin.concurrent.thread
import kotlin.math.roundToInt

/** Practice is always local. A live test is never retained or restarted across recreation. */
class TriggerActivity : Activity(), InputManager.InputDeviceListener {
    private val handler = Handler(Looper.getMainLooper())
    private val inputs by lazy { getSystemService(InputManager::class.java)!! }
    private var id = -1
    private var sample = Sample()
    private var sawCenter = false
    private var visible = false
    private var pending = false
    private var cancelling = false
    private var cancelSource: String? = null
    private var link: BenchLink? = null
    private lateinit var practice: TriggerCycle
    private var practiceStick: DirectionCheck? = null
    private var practicePath = emptyList<Channels>()
    private var extras = PracticeExtras()
    private lateinit var extrasCard: LinearLayout
    private lateinit var extraMessage: TextView
    private lateinit var heading: TextView
    private lateinit var headless: Button
    private lateinit var flip: Button
    private lateinit var inspect: Button
    private lateinit var recording: TextView
    private var inspecting = false
    private var summary: String? = null
    private var headline = "Test ended"
    private var report = ""
    private var result = TriggerOutput(Phase.WAITING)
    private lateinit var badge: TextView
    private lateinit var title: TextView
    private lateinit var hint: TextView
    private lateinit var deadline: TextView
    private lateinit var triangle: TextView
    private lateinit var cross: TextView
    private lateinit var circle: TextView
    private var circleUntil = 0L
    private val circleDevices = mutableSetOf<Int>()
    private var wifiIssue: DroneWifi.Missing? = null
    private lateinit var wifiSettings: Button
    private lateinit var control: LinearLayout
    private lateinit var detail: TextView
    private lateinit var connected: TextView
    private lateinit var progress: ProgressBar
    private lateinit var l2: ProgressBar
    private lateinit var r2: ProgressBar
    private lateinit var back: Button
    private lateinit var again: Button
    private lateinit var start: Button
    private lateinit var cut: Button
    private lateinit var saveLog: Button
    private lateinit var plot: StickTraceView
    private var completedTrace: CommandTrace? = null
    private lateinit var stationary: Button
    private lateinit var neverSpun: Button
    private lateinit var rapid: Button
    private lateinit var direction: Button
    private lateinit var reconnect: Button
    private lateinit var resume: Button
    private lateinit var finishLink: Button
    private lateinit var linkStatus: TextView
    private lateinit var monitor: ImageView
    private lateinit var instructions: LinearLayout
    private lateinit var scroll: ScrollView
    private val prefs by lazy { getSharedPreferences("controls", Context.MODE_PRIVATE) }
    private val tuning by lazy { Tuning(lift = prefs.getInt("lift",30), swapVertical = prefs.getBoolean("swap",false)) }
    private val red = 0xffff8078.toInt()
    private fun dp(n: Int) = (resources.displayMetrics.density * n).roundToInt()
    private fun fill(h: Int = -2) = LinearLayout.LayoutParams(-1,if (h<0) h else dp(h))
    private fun flex(h: Int = -2) = LinearLayout.LayoutParams(0,if (h<0) h else dp(h),1f)
    private fun box(c: Int) = GradientDrawable().apply { setColor(c); cornerRadius = dp(15).toFloat() }
    private fun stack(row: Boolean = false) = LinearLayout(this).apply {
        orientation = if (row) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        if (row) gravity = Gravity.CENTER_VERTICAL
    }
    private fun card() = stack().apply { setPadding(dp(16),dp(15),dp(16),dp(15)); background = box(slate) }
    private fun LinearLayout.gap(n: Int = 10) = addView(Space(context),dp(n),dp(n))
    private fun label(s: String, size: Int = 14, color: Int = light, bold: Boolean = false) =
        TextView(this).apply {
            text = s; textSize = size.toFloat(); setTextColor(color)
            if (bold) typeface = Typeface.create("sans-serif-medium",Typeface.NORMAL)
            includeFontPadding = false; setLineSpacing(dp(3).toFloat(),1f)
        }
    private fun bar(c: Int) = ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal).apply {
        isIndeterminate = false
        max = 1000
        progressTintList = android.content.res.ColorStateList.valueOf(c)
        progressBackgroundTintList = android.content.res.ColorStateList.valueOf(edge)
    }
    private fun button(name: String, color: Int, onClick: () -> Unit) = Button(this).apply {
        text = name; isAllCaps = false; textSize = 15f; background = box(color)
        setTextColor(if (color == edge) light else bg)
        minWidth = 0; minimumWidth = 0; setPadding(dp(6),0,dp(6),0); stateListAnimator = null
        setOnClickListener { onClick() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        practice = TriggerCycle(tuning,CycleMode.PRACTICE)
        val existing = intent.getIntExtra("device",-1)
        if (existing >= 0 && inputs.getInputDevice(existing) != null) id = existing
        val root = stack().apply { setBackgroundColor(bg) }
        @Suppress("DEPRECATION")
        if (Build.VERSION.SDK_INT in 30..34) window.setDecorFitsSystemWindows(false)
        if (Build.VERSION.SDK_INT >= 30) root.setOnApplyWindowInsetsListener { v, w ->
            val e = w.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            v.setPadding(e.left,e.top,e.right,e.bottom)
            w
        }
        val head = stack(true).apply { setPadding(dp(16),dp(12),dp(16),dp(12)) }
        head.addView(ImageView(this).apply { setImageResource(R.drawable.mark) },dp(34),dp(34))
        head.gap()
        head.addView(label("Triggers",21,light,true),flex())
        badge = label("PRACTICE",11,mint,true).apply {
            setPadding(dp(11),dp(8),dp(11),dp(8)); letterSpacing = .06f
        }
        head.addView(badge)
        root.addView(head,fill())
        scroll = ScrollView(this)
        val body = stack().apply { setPadding(dp(16),0,dp(16),dp(8)) }
        val state = card()
        title = label("",22,light,true)
        hint = label("",15)
        deadline = label("",20,amber,true).apply { setPadding(0,dp(8),0,0) }
        progress = bar(mint)
        detail = label("",13,muted)
        linkStatus = label("",13,muted,true).apply { setPadding(0,0,0,dp(9)) }
        state.addView(linkStatus,fill())
        state.addView(title,fill()); state.gap(6)
        state.addView(hint,fill()); state.gap(4)
        state.addView(deadline,fill())
        state.addView(progress,fill(16)); state.gap(4)
        state.addView(detail,fill())
        plot = StickTraceView(this)
        state.addView(plot,fill(112).apply { topMargin = dp(6) })
        saveLog = button("Save command log",edge) { exportLog() }
        state.addView(saveLog,fill(50).apply { topMargin = dp(12) })
        stationary = button("All four motors stopped",mint) {
            if (stationary.isEnabled && (result.phase == Phase.VERIFY || result.phase == Phase.CHECK_STOP ||
                result.phase == Phase.VERIFY_DIRECTION) &&
                sample.raw.centered() && circleDevices.isEmpty() && !cancelling && hasWindowFocus())
                link?.triggers?.respond(result)
        }
        state.addView(stationary,fill(50).apply { topMargin = dp(12) })
        neverSpun = button("All stayed off    ·    End session",edge) {
            if (neverSpun.isEnabled && sample.raw.centered() && circleDevices.isEmpty() &&
                !cancelling && hasWindowFocus()) link?.triggers?.respond(result,PilotChoice.NEVER_SPUN)
        }
        state.addView(neverSpun,fill(50).apply { topMargin = dp(8) })
        finishLink = button("End session",mint) {
            if (result.phase.idleExit && !cancelling) link?.triggers?.respond(result)
        }
        state.addView(finishLink,fill(50).apply { topMargin = dp(12) })
        direction = button("Right stick recovery",blue) {
            if (direction.isEnabled && sample.raw.centered() && circleDevices.isEmpty() &&
                !cancelling && hasWindowFocus()) {
                val choice = if (result.phase == Phase.CHECK_STOP) PilotChoice.STOPPED_DIRECTION else PilotChoice.DIRECTION
                link?.triggers?.respond(result,choice)
            }
        }
        state.addView(direction,fill(50).apply { topMargin = dp(8) })
        reconnect = button("Reconnect once",edge) {
            if (reconnect.isEnabled && sample.raw.centered() && circleDevices.isEmpty() &&
                !cancelling && hasWindowFocus()) link?.triggers?.respond(result,PilotChoice.RECONNECT)
        }
        state.addView(reconnect,fill(50).apply { topMargin = dp(8) })
        rapid = button("Rapid blinking    ·    End session",amber) {
            if (!cancelling) link?.triggers?.respond(result,PilotChoice.RAPID_BLINK)
        }
        state.addView(rapid,fill(50).apply { topMargin = dp(8) })
        resume = button("No rapid blinking    ·    Recheck stick",edge) {
            if (resume.isEnabled && sample.raw.centered() && circleDevices.isEmpty() &&
                !cancelling && hasWindowFocus()) link?.triggers?.respond(result,PilotChoice.NO_RAPID_BLINK)
        }
        state.addView(resume,fill(50).apply { topMargin = dp(8) })
        wifiSettings = button("Open Wi-Fi settings",mint) {
            if (link == null && wifiIssue != null) {
                runCatching { startActivity(Intent(Settings.ACTION_WIFI_SETTINGS)) }.onFailure {
                    Toast.makeText(this,"Open Wi-Fi in Android settings.",Toast.LENGTH_LONG).show()
                }
            }
        }
        state.addView(wifiSettings,fill(50).apply { topMargin = dp(12) })
        body.addView(state,fill()); body.gap(12)
        control = card()
        connected = label("",14,muted,true)
        control.addView(connected,fill())
        control.gap(16)
        val row = stack(true)
        fun axis(text: String,c: Int): ProgressBar {
            val col = stack()
            col.addView(label(text,15,c,true),fill())
            col.gap(6)
            val meter = bar(c)
            meter.contentDescription = text
            col.addView(meter,fill(16))
            row.addView(col,flex())
            return meter
        }
        l2 = axis("L2   Down",mint)
        row.gap(18)
        r2 = axis("R2   Up",blue)
        control.addView(row,fill())
        control.gap(12)
        val keys = stack(true)
        fun key(name: String): TextView = label(name,13,muted,true).also {
            it.gravity = Gravity.CENTER
            keys.addView(it,flex(34))
        }
        triangle = key("Triangle")
        keys.gap(8)
        cross = key("Cross (X)")
        keys.gap(8)
        circle = key("Circle")
        control.addView(keys,fill())
        body.addView(control,fill()); body.gap(12)
        extrasCard = card()
        extrasCard.addView(label("EXTRA CONTROLS   ·   OFFLINE ONLY",12,mint,true),fill())
        extrasCard.gap()
        val shortcuts = stack(true)
        fun shortcut(text: String, key: PracticeExtras.Key): Button {
            val b = button(text,edge) { preview(key) }
            b.textSize = 13f
            shortcuts.addView(b,flex(54))
            return b
        }
        shortcut("Square\nCalibrate",PracticeExtras.Key.SQUARE)
        shortcuts.gap(8)
        headless = shortcut("L1\nHeadless",PracticeExtras.Key.L1)
        shortcuts.gap(8)
        flip = shortcut("R3\nFlip",PracticeExtras.Key.R3)
        extrasCard.addView(shortcuts,fill())
        extrasCard.gap()
        extraMessage = label("",14)
        extrasCard.addView(extraMessage,fill())
        heading = label("",15,blue,true).apply { gravity = Gravity.CENTER }
        extrasCard.addView(heading,fill().apply { topMargin=dp(8) })
        extrasCard.gap()
        inspect = button("Inspect RCFPVPro recording…",edge) { pickRecording() }
        extrasCard.addView(inspect,fill(48))
        extrasCard.gap(8)
        recording = label("For an axis check, use a recording with only the stock left stick up, center, down, center. Pause before and between moves. Nothing is replayed.",13,muted)
        extrasCard.addView(recording,fill())
        body.addView(extrasCard,fill().apply { bottomMargin=dp(12) })
        instructions = card()
        instructions.addView(label("PRACTICE GUIDE",12,muted,true))
        instructions.gap(12)
        fun guide(key: String, color: Int, text: String) {
            val line = stack(true)
            line.addView(label(key,15,color,true),dp(80),-2)
            line.addView(label(text,14),flex())
            instructions.addView(line,fill())
            instructions.gap(13)
        }
        guide("Triangle",mint,"Hold for 0.6 s to request takeoff. Release to use the triggers.")
        guide("R2 / L2",blue,"Squeeze R2 to climb or L2 to descend. Release to center.")
        guide("Cross (X)",light,"Tap for one landing burst. Hold until the release prompt for two.")
        guide("Circle",red,"Emergency stop in a motor test. Resets practice.")
        instructions.addView(label("Practice is offline. Motor tests default to manual landing and stop. Vertical input centers after 0.4 s without new axis input.",13,muted),fill())
        body.addView(instructions,fill())
        monitor = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            syncCameraRotation()
            contentDescription = "Live camera during motor test"
        }
        body.addView(monitor,fill(230))
        body.gap(12)
        body.addView(label("Motor testing only. Remove all propellers with the battery disconnected. Keep clear of the motors. Never fly with this build.",14,amber),fill())
        scroll.addView(body,ViewGroup.LayoutParams(-1,-2))
        root.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        val actions = stack(true).apply { setPadding(dp(16),dp(8),dp(16),dp(12)) }
        back = button("Back",edge) { if (link == null) finish() }
        again = button("Practice offline",mint) {
            if (link == null && summary != null) {
                summary = null
                completedTrace = null
                practice = TriggerCycle(tuning,CycleMode.PRACTICE)
                sawCenter = false
                result = TriggerOutput(Phase.WAITING)
                scroll.scrollTo(0,0)
                render()
            }
        }
        start = button("Motor test…",amber) { confirmTest() }
        cut = button("Emergency stop    •    Circle",red) { emergency(StopOrigin.BUTTON) }
        actions.addView(back,dp(94),dp(52))
        actions.addView(start,flex(52).apply { marginStart = dp(10) })
        actions.addView(again,flex(52).apply { marginStart = dp(10) })
        actions.addView(cut,flex(54))
        root.addView(actions,fill())
        setContentView(root)
        render()
    }

    private fun physical() = if (id < 0) null else inputs.getInputDevice(id)?.takeIf {
        !it.isVirtual && it.supportsSource(InputDevice.SOURCE_JOYSTICK)
    }

    private fun canStart() = link == null && summary == null && visible && !pending && !inspecting && physical() != null &&
        sawCenter && sample.raw.centered() && practice.phase == Phase.READY

    private fun preview(key: PracticeExtras.Key) {
        if (link != null || summary != null || !visible || pending || !hasWindowFocus()) return
        extras.press(key,sample.raw)
        render()
    }

    @Suppress("DEPRECATION")
    private fun pickRecording() {
        if (link != null || summary != null || pending || inspecting || !hasWindowFocus()) return
        val pick = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_LOCAL_ONLY,true)
        }
        try { startActivityForResult(pick,31) }
        catch (_: android.content.ActivityNotFoundException) { recording.text = "No Android file picker available." }
    }

    @Suppress("DEPRECATION")
    private fun exportLog() {
        if (link != null || summary == null || completedTrace == null || inspecting || !hasWindowFocus()) return
        val pick = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "text/csv"
            putExtra(Intent.EXTRA_LOCAL_ONLY,true)
            putExtra(Intent.EXTRA_TITLE,"Liftpad-commands.csv")
        }
        try { startActivityForResult(pick,32) }
        catch (_: android.content.ActivityNotFoundException) { saveLog.text = "File picker unavailable" }
    }

    @Deprecated("Uses the platform document picker without AndroidX dependencies")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode,resultCode,data)
        if (requestCode !in 31..32 || resultCode != RESULT_OK || link != null || pending || inspecting) return
        val uri = data?.data?.takeIf { it.scheme == "content" } ?: return
        if (requestCode == 32) {
            val trace = completedTrace ?: return
            if (summary == null) return
            val resolver = applicationContext.contentResolver
            inspecting = true
            saveLog.text = "Saving…"
            render()
            thread(name="Save command log") {
                val status = try {
                    trace.writeCsv(checkNotNull(resolver.openOutputStream(uri,"wt")))
                    "Saved   ·   Save another copy"
                } catch (_: Exception) { "Save failed   ·   Retry" }
                handler.post {
                    if (!isDestroyed && !isFinishing) {
                        inspecting = false
                        saveLog.text = status
                        render()
                    }
                }
            }
            return
        }
        if (summary != null) return
        inspecting = true
        recording.text = "Reading control packets…"
        render()
        val resolver = applicationContext.contentResolver
        thread(name="Read local PCAP",isDaemon=true) {
            val text = try {
                checkNotNull(resolver.openInputStream(uri)).use(ControlRecording::inspect)
            } catch (_: Exception) {
                "Couldn’t read this file. Select a classic raw IP PCAPdroid .pcap up to 16 MiB."
            }
            handler.post {
                if (!isDestroyed && !isFinishing) {
                    inspecting = false
                    val axis = if (tuning.swapVertical) "C" else "B"
                    recording.text = "$text\n\nCurrent trigger setting   ·   Height $axis"
                    render()
                }
            }
        }
    }

    private fun confirmTest() {
        if (!canStart() || !hasWindowFocus()) return
        val choose = stack().apply { setPadding(dp(22),dp(12),dp(22),dp(8)) }
        choose.addView(label("Triangle can start motors. Hold Cross for two landing bursts. Use Circle if motors keep turning. Manual runs have no timer. Right stick recovery can send full throttle.",15,amber),fill())
        choose.gap()
        choose.addView(label("Close RCFPVPro and PCAPdroid. Keep the remote off. Use a level bench and stay clear of the motors. Cancel with Circle if the light blinks rapidly or you’re unsure.",14),fill())
        fun check(s: String) = CheckBox(this).apply {
            text = s; setTextColor(light); textSize = 14f; minHeight = dp(58)
            choose.addView(this,fill())
        }
        choose.gap()
        val props = check("I removed all four propellers with the battery disconnected.")
        val clear = check("I am on the drone’s Wi-Fi and can safely disconnect power.")
        choose.gap()
        val timed = check("Optional timed test. Land at 6 s or on Cross. Stop 5 s after landing is requested unless I confirm.")
        val auto = check("Optional e88pilot reconnect. Send three startup packets once, 1.7 s after the last manual stop packet. Keep sticks centered.")
        val selectedId = id
        val dialog = AlertDialog.Builder(this).setTitle("Enable a real motor test?")
            .setView(ScrollView(this).apply { addView(choose) })
            .setNegativeButton("Cancel",null)
            .setPositiveButton("Enable manual test") { _,_ ->
                if (props.isChecked && clear.isChecked && canStart() && selectedId == id) {
                    val mode = if (timed.isChecked) CycleMode.TIMED else CycleMode.MANUAL
                    val reconnectAfterStop = auto.isChecked && mode == CycleMode.MANUAL
                    pending = true
                    handler.postDelayed({
                        if (!pending) return@postDelayed
                        pending = false
                        if (hasWindowFocus() && canStart() && selectedId == id) begin(mode,reconnectAfterStop)
                    },200)
                }
            }.show()
        val yes = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        yes.isEnabled = false
        timed.setOnCheckedChangeListener { _,checked ->
            if (checked) auto.isChecked = false
            auto.isEnabled = !checked
            yes.text = if (checked) "Enable timed test" else "Enable manual test"
        }
        for (c in listOf(props,clear)) c.setOnCheckedChangeListener { _,_ ->
            yes.isEnabled = props.isChecked && clear.isChecked && canStart()
        }
    }

    private fun begin(mode: CycleMode, autoReconnect: Boolean) {
        clearPracticeStick()
        extras = PracticeExtras()
        summary = null
        report = ""
        cancelling = false
        cancelSource = null
        circleDevices.clear()
        wifiIssue = null
        val run = TriggerSession(tuning,mode,autoReconnect)
        val current = BenchLink(this,tuning,false,run) { target, reason ->
            handler.post {
                if (link !== target || isDestroyed) return@post
                link = null
                cancelling = false
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                practice = TriggerCycle(tuning,CycleMode.PRACTICE)
                sawCenter = false
                result = TriggerOutput(Phase.WAITING)
                completedTrace = run.log.trace.takeIf { it.hasData }
                saveLog.text = "Save command log"
                report = (if (mode == CycleMode.TIMED) "Timed test" else if (autoReconnect) "Manual   ·   e88pilot" else "Manual test") + "   ·   " + run.log.summary(target.decoded)
                circleDevices.clear()
                wifiIssue = target.startupWifiIssue
                headline = when {
                    wifiIssue != null -> "No drone Wi-Fi route"
                    run.stopAttempted && run.terminalStopSends == 0 -> "Stop send failed"
                    run.requested && run.takeoffSends == 0 -> "Takeoff send uncertain"
                    run.stopAttempted -> "Emergency stop requested"
                    else -> run.log.headline()
                }
                val ending = when (reason) {
                    "Test interrupted", "Setup cancelled" -> cancelSource ?: reason
                    else -> reason.trimEnd('.')
                }
                summary = if (wifiIssue != null) {
                    "${wifiIssue?.message} Rejoin the drone Wi-Fi and stay connected without internet. Check the network before starting a new test."
                } else if (run.requested) {
                    val reasonText = if (headline == ending) "" else "$ending. "
                    "${reasonText}Keep clear and disconnect power. Packet counts show local sends only."
                } else "$ending. Liftpad can’t read the light. Disconnect power before another test."
                scroll.scrollTo(0,0)
                render()
            }
        }
        link = current
        current.sample.set(sample)
        current.lastUiMs = SystemClock.uptimeMillis()
        result = run.latest
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        scroll.scrollTo(0,0)
        render()
        current.start()
    }

    private fun emergency(origin: StopOrigin) {
        val run = link?.triggers ?: return
        if (cancelling) return
        if (!run.requestStop(origin)) {
            abort("${origin.label} pressed")
            return
        }
        scroll.scrollTo(0,0)
        render()
    }

    private fun abort(source: String? = null) {
        pending = false
        val session = link ?: return
        if (!cancelling && session.triggers?.stopAttempted != true) cancelSource = source
        cancelling = true
        session.close()
        render()
    }

    private fun clearPracticeStick() {
        practiceStick = null
        practicePath = emptyList()
    }

    // Preview the same two axes with no socket, packet creation or motor commands.
    private fun previewStick(now: Long) {
        val pad = sample.raw
        if ((practice.phase != Phase.READY && practice.phase != Phase.CENTER) ||
            !pad.copy(rightX=0f,rightY=0f).centered()) {
            clearPracticeStick()
            return
        }
        // Arm the next preview on the first centered sample, even between fast circles.
        if (pad.centered() && practiceStick?.started != false) practiceStick = DirectionCheck(now)
        val gate = practiceStick ?: return
        val first = !gate.started
        val point = gate.next(now,sample)
        if (point.phase == Phase.DIRECTION)
            practicePath = if (first) listOf(point.channels) else practicePath + point.channels
    }

    private fun reset() {
        abort()
        clearPracticeStick()
        extras = PracticeExtras()
        id = -1
        sample = Sample()
        sawCenter = false
        practice = TriggerCycle(tuning,CycleMode.PRACTICE)
        if (link == null) result = TriggerOutput(Phase.WAITING)
    }

    private val tick = object: Runnable {
        override fun run() {
            if (!visible) return
            val now = SystemClock.uptimeMillis()
            val current = link
            if (current != null) {
                if (!cancelling) {
                    if (!hasWindowFocus() || physical() == null) abort()
                    else current.lastUiMs = now
                }
                val next = current.triggers!!.latest
                if (result.phase != next.phase && next.phase in listOf(
                    Phase.CHECK_STICK, Phase.START, Phase.ACTIVE, Phase.LAND, Phase.VERIFY, Phase.STANDBY, Phase.STOPPING, Phase.CHECK_STOP, Phase.CHECK_LINK, Phase.RECONNECTING, Phase.WAIT_DIRECTION, Phase.DIRECTION, Phase.VERIFY_DIRECTION, Phase.RECHECK_LINK, Phase.STOP
                )) scroll.scrollTo(0,0)
                result = next
            } else if (hasWindowFocus() && !pending && summary == null) {
                if (practice.phase == Phase.STOP && sample.raw.centered()) practice = TriggerCycle(tuning,CycleMode.PRACTICE)
                result = practice.next(now,sample,physical() != null && sawCenter)
                previewStick(now)
            }
            render()
            handler.postDelayed(this,50)
        }
    }

    private fun render() {
        val session = link
        val live = session != null
        val end = !live && summary != null
        val color = if (live || end) amber else mint
        val run = session?.triggers
        val timed = run?.mode == CycleMode.TIMED
        badge.text = when {
            end -> "ENDED"
            !live -> "PRACTICE"
            timed -> "TIMED TEST"
            else -> "MANUAL TEST"
        }
        badge.background = box(if (live || end) 0xff42301e.toInt() else 0xff183a38.toInt())
        badge.setTextColor(color)
        val phase = when {
            cancelling -> Phase.STOP
            run?.stopPending == true -> Phase.STOPPING
            else -> result.phase
        }
        val count = (result.remainingMs+999)/1000
        val previewPath = !live && !end && practicePath.isNotEmpty()
        val pair = when (phase) {
            Phase.CAMERA -> "Waiting for video" to "Keep the controls released. Setup continues as soon as fresh camera frames arrive."
            Phase.NEUTRAL -> "Sending neutral  ·  $count s" to "Keep the controls released. Watch the light on the drone."
            Phase.CHECK_STICK -> "Check the right stick" to "A solid light or slow blink can’t confirm readiness. If blinking rapidly or unsure, cancel with Circle. Otherwise move the right stick halfway and release."
            Phase.RECENTER -> "Release the right stick" to "This checks your controller only. If the light blinks rapidly or you’re unsure, cancel with Circle."
            Phase.WAITING -> if (live) "Connecting" to "Leave both triggers released. Waiting for a fresh camera image."
                else "Connect your controller" to "Move a DualSense stick and let it return to center."
            Phase.CENTER -> if (previewPath)
                "Right stick preview" to "Trace one circle and let go. Check that both ranges change."
                else if (!live && extras.showHeading)
                "Headless example" to "Compare the arrows below. Return both sticks to center before practicing takeoff."
                else "Release the controls" to "Center both sticks and release the triggers and buttons."
            Phase.READY -> "Ready for Triangle" to if (live)
                "If blinking rapidly or unsure, cancel with Circle. Hold Triangle for 0.6 s to request takeoff. Cross requests landing."
                else if (previewPath && (practicePath.all { it.a == 128 } || practicePath.all { it.c == 128 }))
                    "One axis stayed centered. Try a full circle and check both ranges before a motor test."
                else "Circle the right stick to preview recovery or hold Triangle for 0.6 s to practice takeoff."
            Phase.HOLD_TRIANGLE -> "Keep holding Triangle" to "Release now to cancel the takeoff request."
            Phase.START -> "Takeoff requested" to "Release Triangle. Keep the triggers centered. Cross requests landing."
            Phase.ACTIVE -> "R2 up  ·  L2 down" to if (live)
                "Hold Cross (X) until the release prompt for two landing bursts. Tap for one. Circle requests an emergency stop."
                else "Try the full trigger range. Press Cross (X) to practice landing."
            Phase.LAND -> when (result.landStep) {
                LandStep.HOLD_FOR_SECOND -> "Hold Cross for two bursts" to
                    "First burst. Keep the sticks and triggers centered. Release early for one. Circle requests an emergency stop."
                LandStep.SECOND -> "Release Cross" to
                    "Second burst. No further repeats. If motors keep turning, press Circle now."
                LandStep.SINGLE -> "Landing request" to
                    "One burst. Release the controls. If motors keep turning, press Circle now."
            }
            Phase.VERIFY -> if (live) "Check all four motors" to when {
                !sample.raw.centered() -> "Release the controls. If any motor is spinning, press Circle now."
                else -> "Still spinning or unsure? Press Circle now. Choose an observation only if all four motors are still."
            } else "Practice motor check" to "Release Cross and press it again to retry landing. Press Circle to reset practice."
            Phase.STANDBY -> "Between runs" to
                "Tap End session to finish. For another run, move the right stick halfway and release. If blinking rapidly or unsure, end the session."
            Phase.STOPPING -> "Sending emergency stop" to
                "Keep clear of the motors. The controls are locked."
            Phase.CHECK_STOP -> "Check after emergency stop" to when {
                !sample.raw.centered() || circleDevices.isNotEmpty() ->
                    "Release all controls. If motors keep turning, press Circle again and disconnect power when safe."
                run?.autoReconnect == true -> "Confirm only when all four motors are still. The handshake cannot confirm a stop. If a motor turns, press Circle again."
                else -> "Confirm only when all four motors are still. For rapid blinking, the blue option also enables live right stick input. It can start motors."
            }
            Phase.CHECK_LINK -> "Motor control unverified" to
                "For rapid blinking, use Right stick recovery only with all four motors still. Vertical travel can send full throttle."
            Phase.WAIT_DIRECTION -> "Right stick recovery" to if (result.directionReady)
                "Move only the right stick in one smooth circle, then release. Live input can start motors. Press Circle if any turn."
                else "Release all controls first. Keep clear of the motors. Circle requests a stop."
            Phase.DIRECTION -> "Live right stick" to
                "Release to center. If any motor turns, press Circle now."
            Phase.VERIFY_DIRECTION -> "Check all four motors again" to
                "Center both sticks. Confirm only if all motors are still. If any turn, press Circle now."
            Phase.RECONNECTING -> (if (result.autoPending) "Reconnect pending" else "Reconnect sent") to
                "Movement stays locked. Watch the light and keep clear of the motors. Circle still requests a stop."
            Phase.RECHECK_LINK -> "Check the light again" to when {
                result.handshakeSent -> "Video cannot confirm motor control. If still blinking rapidly, end the session or use the right stick only if all motors remain still. It can start motors."
                else -> "Still blinking rapidly? You can retry the right stick or use Reconnect once. End if unsure. Press Circle if any motor turns."
            }
            Phase.STOP, Phase.DONE -> if (live) (if (session?.triggers?.stopAttempted == true || cancelling && session?.triggers?.requested == true) "Emergency stop" else "Ending test") to "Keep clear. Check the motors and disconnect power."
                else "Practice complete" to "Release the controls to practice again."
        }
        title.text = if (end) headline else pair.first
        hint.text = if (end) summary else pair.second
        title.setTextColor(when {
            end -> light
            live && (phase.linkChoice || phase == Phase.RECONNECTING || phase == Phase.WAIT_DIRECTION || phase == Phase.DIRECTION || phase == Phase.VERIFY_DIRECTION) -> amber
            live && phase in listOf(Phase.STOP,Phase.STOPPING,Phase.CHECK_STOP) -> red
            phase == Phase.START -> blue
            phase == Phase.ACTIVE || phase == Phase.STANDBY -> mint
            else -> light
        })
        val showClock = live && phase in listOf(Phase.START,Phase.ACTIVE,Phase.LAND,Phase.VERIFY)
        deadline.visibility = if (showClock) View.VISIBLE else View.GONE
        if (showClock) {
            val landing = phase == Phase.VERIFY || phase == Phase.LAND
            val tenths = if (timed) (result.remainingMs+99)/100 else result.elapsedMs/100
            val label = when {
                timed && landing -> "Backup stop in "
                timed -> "Landing timer   "
                landing -> "Since Cross   "
                else -> "Since takeoff   "
            }
            deadline.setTextColor(if (timed) amber else blue)
            deadline.text = "$label${tenths/10}.${tenths%10} s"
        }
        val setup = phase in listOf(Phase.CHECK_STICK,Phase.RECENTER,Phase.CENTER,Phase.READY,Phase.HOLD_TRIANGLE)
        val pic = session?.picture?.get()
        val age = if (pic == null) -1L else SystemClock.elapsedRealtime() - pic.whenMs
        val fresh = !cancelling && age in 0L..599L && (session?.decoded ?: 0) >= 2
        linkStatus.visibility = if (live) View.VISIBLE else View.GONE
        if (live) {
            val status = when {
                cancelling || phase == Phase.STOP || phase == Phase.DONE -> "Closing"
                fresh -> "Video live   ·   ${age} ms old"
                session!!.decoded < 2 -> "Waiting for camera"
                else -> "Video stalled"
            }
            linkStatus.text = "$status   ·   ${run!!.sent} controls sent"
            linkStatus.setTextColor(if (fresh) mint else amber)
        }
        val checking = phase == Phase.VERIFY || phase == Phase.CHECK_STOP || phase == Phase.VERIFY_DIRECTION
        val observeRun = live && checking && result.round > run!!.confirmed
        val linkCheck = live && phase.linkChoice
        val released = fresh && sample.raw.centered() && circleDevices.isEmpty()
        stationary.text = if (observeRun) "Motors spun, now all four stopped" else "All four motors stopped"
        stationary.visibility = if (live && checking) View.VISIBLE else View.GONE
        stationary.isEnabled = checking && released
        neverSpun.visibility = if (observeRun) View.VISIBLE else View.GONE
        neverSpun.isEnabled = observeRun && released
        neverSpun.alpha = if (neverSpun.isEnabled) 1f else .44f
        val shortcut = live && !timed && phase == Phase.CHECK_STOP && run?.autoReconnect == false
        val offer = live && !timed && phase == result.phase && result.canTryRecovery
        val stickOption = shortcut || (live && !timed && phase.linkChoice && !result.autoPending)
        direction.text = when {
            !shortcut -> "Right stick recovery"
            observeRun -> "Spun, now stopped   ·   Right stick"
            else -> "All stopped   ·   Right stick"
        }
        direction.visibility = if (stickOption) View.VISIBLE else View.GONE
        direction.isEnabled = stickOption && released && (shortcut || result.remainingMs > DirectionCheck.MIN_TIME_LEFT)
        direction.alpha = if (direction.isEnabled) 1f else .44f
        reconnect.visibility = if (offer) View.VISIBLE else View.GONE
        reconnect.isEnabled = offer && released && result.reconnectWaitMs == 0L && result.remainingMs > TriggerSession.CENTER_MS
        reconnect.alpha = if (reconnect.isEnabled) 1f else .44f
        reconnect.text = when {
            !offer -> "Reconnect once"
            result.remainingMs <= TriggerSession.CENTER_MS -> "Session ending"
            result.reconnectWaitMs > 0 -> "Reconnect available in ${(result.reconnectWaitMs + 999) / 1000} s"
            else -> "Reconnect once"
        }
        rapid.visibility = if (live && phase == Phase.RECHECK_LINK && !result.directionChecked) View.VISIBLE else View.GONE
        resume.visibility = if (linkCheck) View.VISIBLE else View.GONE
        resume.isEnabled = linkCheck && released
        resume.alpha = if (resume.isEnabled) 1f else .44f
        wifiSettings.visibility = if (end && wifiIssue != null) View.VISIBLE else View.GONE
        stationary.alpha = if (stationary.isEnabled) 1f else .44f
        finishLink.visibility = if (live && phase.idleExit) View.VISIBLE else View.GONE
        val delta = (if (tuning.swapVertical) result.channels.c else result.channels.b) - 128
        val vertical = when {
            delta > 0 -> "Up   $delta / 12"
            delta < 0 -> "Down   ${-delta} / 12"
            else -> "Centered"
        }
        detail.text = when {
            end -> report
            phase == Phase.ACTIVE -> if (live) "Run ${result.round}   ·   $vertical" else "Practice   ·   $vertical"
            live && phase == Phase.CAMERA -> "Camera timeout in $count s"
            live && phase == Phase.STOPPING -> "Movement locked   ·   Keep clear"
            live && phase == Phase.CHECK_STOP -> when {
                result.autoPending -> "Reconnect pending   ·   Movement locked"
                result.handshakeSent -> "Reconnect sent   ·   Movement locked"
                else -> "${result.stopOrigin?.label}   ·   Movement locked"
            }
            live && phase == Phase.CHECK_LINK -> "Neutral only   ·   Session ends in $count s"
            live && phase == Phase.WAIT_DIRECTION -> "Neutral only   ·   Session ends in $count s"
            live && phase == Phase.DIRECTION -> "A ${result.channels.a-128}   ·   C ${result.channels.c-128}   ·   Stop on timeout in $count s"
            live && phase == Phase.VERIFY_DIRECTION ->
                listOf(result.lastGesture,"Neutral only   ·   Stop on timeout in $count s").filter { it.isNotEmpty() }.joinToString("\n")
            live && phase == Phase.RECONNECTING && result.autoPending -> "Waiting for the handshake   ·   Controls locked"
            live && phase == Phase.RECHECK_LINK && result.directionChecked -> "Direction checked   ·   Neutral only   ·   $count s left"
            live && (phase == Phase.RECONNECTING || phase == Phase.RECHECK_LINK) ->
                "3 reconnect packets sent   ·   Locked   ·   $count s left"
            live && phase == Phase.STANDBY -> "Run ${result.round} checked by you   ·   Idle limit $count s"
            phase == Phase.LAND || phase == Phase.VERIFY -> {
                val source = if (live) "Run ${result.round}" else "Offline"
                val action = when {
                    result.landAttempt > 1 -> "Landing request ${result.landAttempt}"
                    result.landCause == LandCause.TIMER -> "6 s timer"
                    result.landCause == LandCause.BOTH -> "Cross and timer"
                    else -> "Landing request 1"
                }
                "$source   ·   $action"
            }
            live && setup && run!!.confirmed > 0 -> "Next run ${run.confirmed+1}   ·   Idle limit $count s"
            live && setup -> "Setup ends in $count s   ·   No takeoff sent"
            live -> "Run ${maxOf(1,result.round)}   ·   ${session!!.decoded} camera frames"
            else -> "Offline   ·   No timer   ·   No Wi-Fi output"
        }
        val plotVisible = previewPath || (live && phase in listOf(Phase.WAIT_DIRECTION,Phase.DIRECTION,Phase.VERIFY_DIRECTION))
        plot.visibility = if (plotVisible) View.VISIBLE else View.GONE
        if (plotVisible) plot.show(if (previewPath) practicePath else result.gesture)
        saveLog.visibility = if (end && completedTrace != null) View.VISIBLE else View.GONE
        saveLog.isEnabled = end && !inspecting
        again.isEnabled = !inspecting
        control.visibility = if (end) View.GONE else View.VISIBLE
        connected.text = physical()?.name ?: "Waiting for DualSense"
        l2.progress = (sample.raw.l2*1000).toInt()
        r2.progress = (sample.raw.r2*1000).toInt()
        fun showKey(key: TextView, down: Boolean, color: Int) {
            if (key.tag == down) return
            key.tag = down
            key.setTextColor(if (down) bg else color)
            key.background = box(if (down) color else edge)
        }
        showKey(triangle,sample.raw.triangleAt >= 0,mint)
        showKey(cross,sample.raw.crossHeld,blue)
        showKey(circle,circleDevices.isNotEmpty() || SystemClock.uptimeMillis() < circleUntil,red)
        progress.visibility = if (!end && phase in listOf(Phase.CAMERA,Phase.NEUTRAL,Phase.HOLD_TRIANGLE,Phase.START,Phase.LAND,Phase.STOPPING)) View.VISIBLE else View.GONE
        progress.progress = (result.progress*1000).toInt()
        instructions.visibility = if (live || end) View.GONE else View.VISIBLE
        extrasCard.visibility = instructions.visibility
        if (!live && !end) {
            headless.text = if (extras.headless) "L1\nHeadless on" else "L1\nHeadless"
            headless.setTextColor(if (extras.headless) mint else light)
            flip.text = if (extras.choosingFlip) "R3\nCancel" else "R3\nFlip"
            flip.setTextColor(if (extras.choosingFlip) blue else light)
            if (extraMessage.text != extras.message) extraMessage.text = extras.message
            heading.visibility = if (extras.showHeading) View.VISIBLE else View.GONE
            if (extras.showHeading) heading.text = extras.heading(sample.raw)
            inspect.isEnabled = !inspecting
        }
        val img = pic?.takeIf { fresh }
        monitor.visibility = if (img == null) View.GONE else View.VISIBLE
        monitor.setImageBitmap(img?.bitmap)
        cut.visibility = if (live) View.VISIBLE else View.GONE
        cut.text = when {
            run?.requested == true -> "Emergency stop    •    Circle"
            else -> "Cancel setup    •    Circle"
        }
        back.visibility = if (live) View.GONE else View.VISIBLE
        again.visibility = if (end) View.VISIBLE else View.GONE
        start.visibility = if (live || end) View.GONE else View.VISIBLE
        start.isEnabled = !live && !end && canStart()
        start.alpha = if (start.isEnabled) 1f else .48f
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (!event.isFromSource(InputDevice.SOURCE_JOYSTICK)) return super.dispatchGenericMotionEvent(event)
        if (!visible || !hasWindowFocus() || pending || cancelling || event.action != MotionEvent.ACTION_MOVE) return true
        val device = inputs.getInputDevice(event.deviceId) ?: return true
        if (device.isVirtual || (device.id != id && (id >= 0 || link != null))) return true
        if (SystemClock.uptimeMillis() - event.eventTime !in 0L..140L || event.eventTime < sample.lastEvent) {
            if (link != null) abort()
            return true
        }
        id = device.id
        val previous = sample.raw
        val axes = AndroidPad.read(event,device,previous)
        // Any deflection cancels a pending launch, even between sender ticks.
        val pad = axes.copy(triangleAt=if (axes.axesCentered()) previous.triangleAt else -1L,
            crossAt=previous.crossAt,crossHeld=previous.crossHeld)
        if (pad.centered()) sawCenter = true
        // Preserve even a brief conflicting input between two sender ticks.
        val interrupted = if (pad.copy(rightX=0f,rightY=0f).centered()) sample.conflictAt else event.eventTime
        sample = Sample(pad,event.eventTime,conflictAt=interrupted)
        if (link == null && summary == null) extras.move(pad)
        link?.sample?.set(sample)
        return true
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.isFromSource(InputDevice.SOURCE_GAMEPAD) || event.isFromSource(InputDevice.SOURCE_JOYSTICK)) {
            val down = event.action == KeyEvent.ACTION_DOWN
            if (event.keyCode == KeyEvent.KEYCODE_BUTTON_B) {
                // Never restrict emergency stop to a particular input device.
                if (link != null) {
                    if (down && circleDevices.add(event.deviceId)) emergency(StopOrigin.CIRCLE)
                    if (event.action == KeyEvent.ACTION_UP) circleDevices.remove(event.deviceId)
                } else if (down && hasWindowFocus() && summary == null && event.repeatCount == 0) {
                    pending = false
                    clearPracticeStick()
                    extras = PracticeExtras()
                    circleUntil = SystemClock.uptimeMillis() + 450L
                    practice = TriggerCycle(tuning,CycleMode.PRACTICE)
                    result = TriggerOutput(Phase.WAITING)
                    sample = sample.copy(raw=sample.raw.copy(triangleAt=-1L,crossAt=-1L,crossHeld=false))
                    render()
                }
                return true
            }
            if (!visible || !hasWindowFocus() || pending || cancelling || summary != null ||
                event.deviceId != id || physical() == null || (!down && event.action != KeyEvent.ACTION_UP)) return true
            if (down && (event.repeatCount != 0 || event.isCanceled ||
                    SystemClock.uptimeMillis()-event.eventTime !in 0L..140L)) return true
            val pad = sample.raw
            if (down && link != null && event.keyCode == KeyEvent.KEYCODE_BUTTON_Y &&
                (result.phase == Phase.DIRECTION || result.phase == Phase.WAIT_DIRECTION)) {
                sample = sample.copy(conflictAt=event.eventTime)
                link?.sample?.set(sample)
                return true
            }
            val extra = when (event.keyCode) {
                KeyEvent.KEYCODE_BUTTON_X -> PracticeExtras.Key.SQUARE
                KeyEvent.KEYCODE_BUTTON_L1 -> PracticeExtras.Key.L1
                KeyEvent.KEYCODE_BUTTON_THUMBR -> PracticeExtras.Key.R3
                else -> null
            }
            if (extra != null) {
                if (down && link == null) preview(extra)
                return true
            }
            val next = when (event.keyCode) {
                KeyEvent.KEYCODE_BUTTON_Y -> when {
                    !down -> pad.copy(triangleAt=-1L)
                    result.phase != Phase.READY || !pad.centered() -> return true
                    else -> pad.copy(triangleAt=event.eventTime)
                }
                KeyEvent.KEYCODE_BUTTON_A -> when {
                    !down -> pad.copy(crossHeld=false)
                    pad.crossHeld -> return true
                    else -> pad.copy(triangleAt=-1L,crossAt=event.eventTime,crossHeld=true)
                }
                else -> return true
            }
            // A key press must never make an old analog sample look fresh.
            sample = sample.copy(raw=next)
            link?.sample?.set(sample)
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onResume() {
        super.onResume()
        visible = true
        inputs.registerInputDeviceListener(this,handler)
        handler.post(tick)
    }
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) clearPracticeStick()
        if (!hasFocus && link != null) abort()
        else if (!hasFocus && summary == null && practice.phase != Phase.READY) {
            sample = sample.copy(raw=sample.raw.copy(triangleAt=-1L,crossAt=-1L,crossHeld=false))
            practice = TriggerCycle(tuning,CycleMode.PRACTICE)
            result = TriggerOutput(Phase.WAITING)
        }
    }
    override fun onPause() {
        visible = false
        handler.removeCallbacks(tick)
        inputs.unregisterInputDeviceListener(this)
        reset()
        super.onPause()
    }
    override fun onDestroy() {
        abort()
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
    override fun onInputDeviceRemoved(deviceId: Int) { if (deviceId == id) reset() }
    override fun onInputDeviceChanged(deviceId: Int) { if (deviceId == id) reset() }
    override fun onInputDeviceAdded(deviceId: Int) = Unit
    @Deprecated("Cancel motor test before exiting")
    override fun onBackPressed() {
        if (link == null) finish()
        else if (result.phase.idleExit && !cancelling) link?.triggers?.respond(result)
        else abort()
    }
}

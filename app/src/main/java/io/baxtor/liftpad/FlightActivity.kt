package io.baxtor.liftpad

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.hardware.input.InputManager
import android.os.*
import android.view.*
import android.widget.*
import io.baxtor.liftpad.FlightButton.Glyph
import kotlin.concurrent.thread
import kotlin.math.*

class FlightActivity : Activity(), InputManager.InputDeviceListener {
    private val ui = Handler(Looper.getMainLooper())
    private val inputs by lazy { getSystemService(InputManager::class.java)!! }
    private val prefs by lazy { getSharedPreferences("flight",MODE_PRIVATE) }
    private val tune by lazy { getSharedPreferences("controls",MODE_PRIVATE) }
    private var tuning = Tuning()
    private var pilot = FlightPilot()
    private var link: FlightLink? = null
    private var padId = -1
    private var pad = Pad()
    private var precision = false
    private var active = false
    private var modal = false
    private var lastAxis = -1L
    private var previewAt = -1L
    private var quit = false
    private var boost = false
    private var fill = true
    private var inverted = true
    private var compact = false
    private var hint = ""
    private var hintUntil = -1L
    private var verify: FlightStatus? = null
    private var verifyUntil = -1L
    private var savedTrace: CommandTrace? = null
    private var writing = false
    private var extras = PracticeExtras()

    private lateinit var hud: FlightHud
    private lateinit var root: FrameLayout
    private lateinit var back: FlightButton
    private lateinit var guide: FlightButton
    private lateinit var connect: FlightButton
    private lateinit var end: FlightButton
    private lateinit var enable: FlightButton
    private lateinit var lab: FlightButton
    private lateinit var confirm: FlightButton
    private lateinit var land: FlightButton
    private lateinit var stop: FlightButton
    private lateinit var lens: FlightButton
    private lateinit var fit: FlightButton
    private lateinit var rotate: FlightButton
    private lateinit var lightButton: FlightButton
    private lateinit var reticle: FlightButton
    private lateinit var save: FlightButton
    private val unit by lazy {
        val config=resources.configuration
        resources.displayMetrics.density * minOf(1f,
            max(config.screenWidthDp,config.screenHeightDp)/670f,
            min(config.screenWidthDp,config.screenHeightDp)/326f).coerceAtLeast(.7f)
    }
    private fun dp(v:Int)=(v*unit).roundToInt()
    private fun now()=SystemClock.elapsedRealtime()
    private fun online() = link!=null
    private fun authorized() = online() && pilot.enabled
    private fun validDevice(id:Int) = if (id<0) null else inputs.getInputDevice(id)?.takeIf {
        !it.isVirtual && it.supportsSource(InputDevice.SOURCE_JOYSTICK)
    }

    override fun onCreate(state:Bundle?) {
        super.onCreate(state)
        val swapped = prefs.getBoolean("heightC",tune.getBoolean("swap",false))
        tuning=Tuning(tune.getInt("strafe",30),tune.getInt("forward",30),
            tune.getInt("turn",30),tune.getInt("lift",30),tune.getInt("dead",10),swapped)
        inverted = cameraInverted
        fill=prefs.getBoolean("fill",true)
        boost=prefs.getBoolean("boost",false)
        padId=validDevice(intent.getIntExtra("device",-1))?.id ?: -1
        root=FrameLayout(this)
        hud=FlightHud(this)
        root.addView(hud,-1,-1)
        val chrome=FrameLayout(this)
        root.addView(chrome,-1,-1)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT>=28) window.attributes=window.attributes.apply {
            layoutInDisplayCutoutMode=WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        if (Build.VERSION.SDK_INT>=30) {
            @Suppress("DEPRECATION")
            window.setDecorFitsSystemWindows(false)
            root.setOnApplyWindowInsetsListener { _,i ->
                val e=i.getInsets(WindowInsets.Type.displayCutout() or WindowInsets.Type.captionBar())
                chrome.setPadding(e.left,e.top,e.right,e.bottom)
                hud.padLeft=e.left
                hud.padRight=e.right
                i
            }
        } else if (Build.VERSION.SDK_INT>=28) root.setOnApplyWindowInsetsListener { _,i ->
            val cut=i.displayCutout
            chrome.setPadding(cut?.safeInsetLeft ?: 0,0,cut?.safeInsetRight ?: 0,0)
            i
        }
        fun group(position:Int):LinearLayout {
            val row=LinearLayout(this).apply {
                orientation=LinearLayout.HORIZONTAL
                gravity=Gravity.CENTER_VERTICAL
                layoutDirection=View.LAYOUT_DIRECTION_LTR
            }
            chrome.addView(row,FrameLayout.LayoutParams(-2,-2,position).apply {
                setMargins(dp(14),dp(9),dp(14),dp(12))
            })
            return row
        }
        fun LinearLayout.key(icon:Glyph,name:String,label:String="",w:Int=46,
                             color:Int=0xc4101a2b.toInt(),fg:Int=Color.WHITE,click:()->Unit):FlightButton {
            val b=FlightButton(this@FlightActivity,icon,name,label,color,fg,unit)
            b.setOnClickListener { click() }
            addView(b,LinearLayout.LayoutParams(dp(w),dp(46)).apply { if(childCount>0) leftMargin=dp(6) })
            return b
        }
        with(group(Gravity.TOP or Gravity.START)) {
            back=key(Glyph.BACK,"Return to Liftpad") { leave() }
            guide=key(Glyph.GUIDE,"Flight controls","Controls",105) { guide() }
        }
        with(group(Gravity.TOP or Gravity.END)) {
            save=key(Glyph.SAVE,"Save flight command log","Log",70) { saveLog() }
            connect=key(Glyph.LINK,"Connect camera","Connect",110,mint,bg) { connect() }
            end=key(Glyph.CONNECT,"Disconnect camera and controls","Disconnect",122) { disconnect() }
        }
        with(group(Gravity.BOTTOM or Gravity.START)) {
            lens=key(Glyph.LENS,"Switch camera") { switch() }
            fit=key(Glyph.SCREEN,"Fit or fill picture") { toggleFit() }
            rotate=key(Glyph.ROTATE,"Rotate camera 180 degrees") { flip() }
            lightButton=key(Glyph.LIGHT,"Toggle contrast boost") { light() }
            reticle=key(Glyph.HUD,"Toggle minimal HUD") { toggleHud() }
        }
        with(group(Gravity.BOTTOM or Gravity.END)) {
            lab=key(Glyph.HUD,"Experimental bench signals","Lab",78) { experiment() }
            enable=key(Glyph.GUIDE,"Set up flight controls","Enable controls",153,mint,bg) { setup() }
            confirm=key(Glyph.CHECK,"Confirm stationary motors","Motors off?",126) { confirm() }
            land=key(Glyph.CROSS,"Request landing","Land",85,0xe1192a42.toInt()) { requestLand() }
            stop=key(Glyph.STOP,"Emergency motor stop","STOP",89,0xfffc786d.toInt(),0xff270805.toInt()) { emergency() }
            // Emergency takes priority on initial contact, including during another action.
            stop.setOnTouchListener { v,e ->
                if (e.actionMasked==MotionEvent.ACTION_DOWN) v.performClick()
                true
            }
        }
        setContentView(root)
        offline()
        immerse()
        refresh()
    }

    @Suppress("DEPRECATION")
    private fun immerse() {
        if (Build.VERSION.SDK_INT>=30) window.insetsController?.apply {
            systemBarsBehavior=WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsets.Type.systemBars())
        } else window.decorView.systemUiVisibility=View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE
    }

    private fun resetInput() {
        precision=false
        pad=Pad()
        lastAxis=-1L
        verify=null
        extras=PracticeExtras()
        hintUntil=-1
    }
    private fun offline() {
        resetInput()
        pilot=FlightPilot().apply { enable(tuning) }
        previewAt=-1L
    }
    private fun tell(value:String,ms:Long=2400L) {
        hint=value
        hintUntil=now()+ms
    }

    private fun connect() {
        if (!active || online() || modal || writing || !hasWindowFocus()) return
        resetInput()
        pilot=FlightPilot()
        val session=FlightLink(this,pilot) { finished,result ->
            ui.post {
                if (link===finished) {
                    if (finished.pilot.enabled) savedTrace=finished.trace
                    link=null
                    offline()
                    if (!isDestroyed) {
                        if (quit) finish() else { tell(result,5200); refresh() }
                    }
                }
            }
        }
        link=session
        session.start()
        refresh()
    }

    private fun disconnect() {
        if (!online()) return
        val state=pilot.status.stage
        if (state.airbornePossible || state.emergency || state==FlightStage.PROBE) return
        link?.close()
    }
    private fun leave() {
        if (!online()) { finish(); return }
        val s=pilot.status.stage
        when {
            s.inControl -> requestLand()
            s==FlightStage.PROBE -> emergency()
            s.landing || s.emergency -> tell("Check motors before disconnecting")
            else -> { quit=true; disconnect() }
        }
    }
    @Deprecated("Use the in-app exit during an active flight")
    override fun onBackPressed() = leave()

    private fun emergency() {
        if (!pilot.enabled) return
        verify=null
        hintUntil=-1
        pilot.stop()
    }
    private fun requestLand() {
        verify=null
        hintUntil=-1
        pilot.land()
    }
    private fun confirm() {
        val shown = pilot.status
        if (!shown.stage.canConfirm) return
        val prior=verify
        if (prior==null || now()>verifyUntil) {
            verify=shown
            verifyUntil=now()+5000L
        } else {
            verify=null
            if (pilot.confirmStill(prior)) {
                resetInput()
                tell(if (prior.stage.emergency) "Stop checked · Control link unverified" else "Checked · Move and center a stick")
            } else tell("Center controls and check again")
        }
    }

    private fun switch() {
        if (pilot.experiment!=null) return
        val current=link
        if (current==null) { tell("R1 switches lenses with live video"); return }
        if (!pilot.status.stage.allowLens) return
        if (current.lens()) tell("Lens requested",1100) else tell("Wait for a fresh camera frame")
    }
    private fun toggleFit() {
        if (!online()) { tell("Fit and fill are available with live video"); return }
        fill=!fill
        prefs.edit().putBoolean("fill",fill).apply()
        tell(if (fill) "Fill · Cropped to screen" else "Fit · Full camera frame")
    }
    private fun light() {
        boost=!boost
        prefs.edit().putBoolean("boost",boost).apply()
        tell(if(boost) "Contrast boost" else "Natural color")
    }
    private fun flip() {
        if (!online()) { tell("Rotation is available with live video"); return }
        inverted=!inverted
        cameraInverted=inverted
        tell(if(inverted) "Camera rotated 180°" else "Original orientation")
    }
    private fun toggleHud() {
        compact=!compact
        tell(if(compact) "Minimal HUD" else "Input HUD",1000)
    }

    private fun box()=LinearLayout(this).apply {
        orientation=LinearLayout.VERTICAL
        setPadding(dp(22),dp(4),dp(22),dp(8))
    }
    private fun LinearLayout.copyLine(label:String,color:Int=light) {
        addView(TextView(context).apply {
            text=label
            textSize=14f
            setTextColor(color)
            setPadding(0,dp(4),0,dp(5))
        })
    }
    private fun dialog(title:String,content:LinearLayout)=AlertDialog.Builder(this).setTitle(title)
        .setView(ScrollView(this).apply { addView(content) })
        .setOnDismissListener { modal=false; immerse() }
    private fun guide() {
        if (authorized() || modal) return
        modal=true
        val body=box()
        with(body) {
            copyLine("Left stick   Move     /     Right stick   Turn     /     R2   Up     /     L2   Down",mint)
            copyLine("Hold Triangle to request takeoff. Cross requests landing. Circle cuts motor power and can cause a fall.",amber)
            copyLine("R1   Switch camera     /     Hold L1   Half sensitivity     /     Square   Minimal HUD")
            copyLine("D-pad   Up for fit or fill, down for rotation, right for contrast. Fill crops the frame.")
            copyLine("The pink ring follows movement. The scales show input, not measured speed or height. Camera age starts when a frame arrives.")
            copyLine("Offline only     /     L3   Headless example     /     R3 then left stick   Roll preview",mint)
            copyLine("Connect starts video only. Enable controls separately. This aircraft provides no reliable motor, altitude or battery feedback. Verify propeller positions against the arm labels with the battery disconnected.")
        }
        dialog("Flight controls",body).setPositiveButton("Done",null).show()
    }

    private fun setup() {
        val session=link ?: return
        if (authorized() || modal || session.closing || session.feed.fresh(now())==null) return
        if (validDevice(padId)==null) { tell("Move a stick on your DualSense first"); return }
        modal=true
        val body=box()
        body.copyLine("Experimental · Real motor control",amber)
        body.copyLine("Choose the lift channel. The other channel moves forward or back. Both mappings are unverified. A wrong choice can cause unintended movement.")
        val maps=RadioGroup(this).apply { orientation=RadioGroup.HORIZONTAL }
        fun choice(text:String)=RadioButton(this).apply {
            id=View.generateViewId()
            this.text=text
            maps.addView(this,RadioGroup.LayoutParams(0,-2,1f))
        }
        val heightB=choice("Lift B  /  Move C")
        val heightC=choice("Lift C  /  Move B")
        body.addView(maps)
        if (prefs.contains("heightC")) maps.check(if(tuning.swapVertical) heightC.id else heightB.id)
        body.copyLine("Cross can fail. Circle requests a motor cut. Video loss triggers a landing request immediately during takeoff or after 3 seconds in flight. Control interruptions also trigger a landing attempt. Delivery is never guaranteed.",amber)
        body.copyLine("Keep propellers off until the hardware and directions are verified. Close RCFPVPro and turn off the stock transmitter. Use a clear area and keep the drone in sight.")
        val consent=CheckBox(this).apply { text="I understand the risks and can stop the motors." }
        body.addView(consent)
        val chosenDevice=padId
        val alert=dialog("Enable controls",body).setNegativeButton("Cancel",null)
            .setPositiveButton("Enable") { _,_ ->
                if (!consent.isChecked || maps.checkedRadioButtonId == -1 || session !== link || !active ||
                    session.closing || session.feed.fresh(now())==null ||
                    validDevice(chosenDevice)==null || chosenDevice!=padId || !pad.axesCentered()) {
                    tell("Center controls and check the camera")
                } else {
                    tuning=tuning.copy(swapVertical=heightC.isChecked)
                    prefs.edit().putBoolean("heightC",heightC.isChecked).apply()
                    resetInput()
                    pilot.enable(tuning)
                }
            }.show()
        fun check() {
            alert.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled=
                consent.isChecked && maps.checkedRadioButtonId != -1
        }
        consent.setOnCheckedChangeListener { _,_->check() }
        maps.setOnCheckedChangeListener { _,_->check() }
        check()
        alert.window?.setLayout(min(resources.displayMetrics.widthPixels-dp(32),dp(600)),-2)
    }

    private fun experiment() {
        val session=link ?: return
        if (authorized() || modal || session.closing || session.feed.fresh(now())==null) return
        val chosen=padId
        if (validDevice(chosen)==null) { tell("Move a stick on your DualSense first"); return }
        modal=true
        val body=box()
        body.copyLine("Props off only · These signals could start motors.",amber)
        body.copyLine("Choose one recorded signal. The names are guesses. This session locks out takeoff and movement. Disconnect after the test.")
        val group=RadioGroup(this)
        val choices=BenchFlag.entries.associateBy { flag ->
            val option=RadioButton(this).apply {
                id=View.generateViewId()
                text=if(flag==BenchFlag.CORRECT) "80   Correct / level calibration" else "10   Headless mode"
            }
            group.addView(option)
            option.id
        }
        body.addView(group)
        val check=CheckBox(this).apply { text="All four props are removed and the drone is level." }
        body.addView(check)
        val alert=dialog("Signal lab",body).setNegativeButton("Cancel",null)
            .setPositiveButton("Set up test") { _,_ ->
                val flag=choices[group.checkedRadioButtonId]
                if (flag!=null && check.isChecked && session===link && !session.closing &&
                    active && padId==chosen && validDevice(chosen)!=null &&
                    session.feed.fresh(now())!=null && pad.axesCentered()) {
                    resetInput()
                    pilot.enable(tuning,flag)
                } else tell("Center controls and check the camera")
            }.show()
        fun update() {
            alert.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled=
                check.isChecked && group.checkedRadioButtonId in choices
        }
        group.setOnCheckedChangeListener { _,_->update() }
        check.setOnCheckedChangeListener { _,_->update() }
        update()
        alert.window?.setLayout(min(resources.displayMetrics.widthPixels-dp(32),dp(580)),-2)
    }

    private fun saveLog() {
        if (online() || writing || savedTrace?.hasData!=true) return
        writing=true
        try {
            startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type="text/csv"
                putExtra(Intent.EXTRA_TITLE,"Liftpad-flight.csv")
            },901)
        } catch (_: Exception) { writing=false; tell("No file picker available") }
    }
    @Deprecated("Framework document picker")
    override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?) {
        super.onActivityResult(requestCode,resultCode,data)
        if(requestCode!=901) return
        val uri=data?.data
        val log=savedTrace
        if(resultCode!=RESULT_OK || uri==null || log==null) { writing=false; return }
        thread(name="Flight log",isDaemon=true) {
            val ok=runCatching {
                requireNotNull(contentResolver.openOutputStream(uri,"wt")).use(log::writeCsv)
            }.isSuccess
            ui.post { writing=false; tell(if(ok) "Command log saved" else "Could not save log") }
        }
    }

    private fun Button.shown(show:Boolean,enabled:Boolean=true) {
        val target=if (show) View.VISIBLE else View.GONE
        if (visibility!=target) visibility=target
        if(isEnabled!=enabled) isEnabled=enabled
        alpha=if(enabled) 1f else .5f
    }
    private fun refresh() {
        val t=now()
        val live=link
        live?.uiAt=t
        if (live==null && t>=previewAt) {
            pilot.tick(t,true)
            previewAt=t+Wire.PERIOD_MS
        }
        val picture=live?.feed?.fresh(t)
        val mode=when {
            live==null -> FlightView.OFFLINE
            live.closing -> FlightView.CLOSING
            picture!=null -> FlightView.VIDEO
            live.feed.frames==0 -> FlightView.WAIT
            else -> FlightView.LOST
        }
        val state=pilot.status
        val stage=state.stage
        val closed=live?.closing==true
        val playing=stage.inControl || stage.landing || stage.emergency
        val online=live!=null
        val isLive=mode==FlightView.VIDEO
        val control=authorized()
        if (t>verifyUntil || verify?.stage!=stage || verify?.landCount!=state.landCount) verify=null
        val checking=verify!=null
        back.shown(!control || !playing)
        guide.shown(!control)
        save.shown(!online && savedTrace?.hasData==true,!writing)
        connect.shown(!online,!writing)
        end.shown(online && !playing && stage!=FlightStage.PROBE,!closed)
        lab.shown(online && !control,isLive)
        enable.shown(online && !control,isLive)
        lens.shown(online,isLive && stage.allowLens && pilot.experiment==null)
        fit.shown(online)
        rotate.shown(online)
        lightButton.shown(true)
        reticle.shown(true)
        land.shown(playing && !stage.emergency,!closed)
        stop.shown(control || playing)
        confirm.shown(stage.canConfirm && !closed)
        val text=if (checking) "Confirm off" else "Motors off?"
        if (confirm.text.toString()!=text) confirm.text=text
        val input=when {
            !online || !control || stage==FlightStage.READY ->
                flightMix(pad,tuning,precision)
            stage==FlightStage.PILOT && !state.expired && isLive -> flightMix(pad,tuning,precision)
            else -> Motion()
        }
        val hintText=when {
            closed -> "Closing · Check the motors"
            checking -> "Only confirm if all four motors are visibly still"
            stage==FlightStage.CUT -> "Motor cut requested"
            stage==FlightStage.STOPPED -> "Check all motors · Control link unverified"
            stage==FlightStage.CHECK -> "Check all motors · Cross retries landing"
            stage==FlightStage.LAND -> state.note
            stage==FlightStage.LAUNCH -> "Takeoff requested"
            stage==FlightStage.PROBE -> "Sending centered test · Keep clear"
            stage==FlightStage.REVIEW -> "Test ended · Check motors, then disconnect"
            pilot.experiment!=null && stage==FlightStage.HOLD -> "Keep holding Square"
            pilot.experiment!=null && stage==FlightStage.READY -> "Hold Square · "+pilot.experiment?.shortName+" test"
            stage==FlightStage.HOLD -> "Keep holding Triangle"
            online && !isLive -> if (stage.inControl) "Land request after 3 s of video loss" else "Check the drone Wi-Fi"
            t<hintUntil -> hint
            state.expired && online -> "No recent axis event · Output centered"
            state.precision -> "Precision  /  50%"
            !online && padId<0 -> "Move a stick to practice   /   Connect for live video"
            online && !control -> if (padId<0) "Camera only · Move a stick to select your controller" else "Camera only · Flight controls off"
            stage==FlightStage.CENTER -> if (lastAxis<0) "Move and center a stick" else "Center sticks and release triggers"
            stage==FlightStage.READY && !compact -> if (online) "Hold Triangle for takeoff   /   Lift "+(if(tuning.swapVertical) "C" else "B") else "Hold Triangle to practice takeoff"
            else -> ""
        }
        hud.data=HudData(mode,picture,input,state,padId>=0,live?.feed?.fps ?: 0,
            if (picture==null) 0 else ((t-picture.whenMs)/20*20).toInt(),
            if(state.launchAt<0) -1 else (t-state.launchAt)/1000,compact,fill,inverted,boost,hintText)
    }

    private val tick=object:Runnable {
        override fun run() {
            if (!active || isDestroyed) return
            refresh()
            ui.postDelayed(this,if(online()) 20L else 32L)
        }
    }
    private fun axes(value:Pad,at:Long) {
        if (at<lastAxis) return
        pad=if(value.validAxes()) value else Pad()
        lastAxis=at
        pilot.axes(value,at)
        if (!online() && extras.choosingFlip) {
            extras.move(pad)
            if (!extras.choosingFlip) tell(extras.message.substringBefore("."))
        }
        if (!online() && extras.showHeading && !pad.axesCentered()) tell(extras.heading(pad),1200)
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent):Boolean {
        if (!event.isFromSource(InputDevice.SOURCE_JOYSTICK)) return super.dispatchGenericMotionEvent(event)
        if (!active || modal || !hasWindowFocus() || event.action!=MotionEvent.ACTION_MOVE) return true
        val device=validDevice(event.deviceId) ?: return true
        if (padId>=0 && device.id!=padId) return true
        val age=SystemClock.uptimeMillis()-event.eventTime
        if (age !in 0L..160L) return true
        padId=device.id
        axes(AndroidPad.read(event,device,pad),now()-age)
        return true
    }

    override fun dispatchKeyEvent(event: KeyEvent):Boolean {
        if (!event.isFromSource(InputDevice.SOURCE_GAMEPAD) && !event.isFromSource(InputDevice.SOURCE_JOYSTICK) &&
            !(event.isFromSource(InputDevice.SOURCE_DPAD) && event.deviceId==padId && padId>=0))
            return super.dispatchKeyEvent(event)
        val down=event.action==KeyEvent.ACTION_DOWN
        val key=event.keyCode
        if (key==KeyEvent.KEYCODE_BUTTON_B) {
            if (down && event.repeatCount==0 && (online() || pilot.status.stage.airbornePossible || pilot.status.stage.emergency)) emergency()
            else if (down && !online()) offline()
            return true
        }
        if (!active || !hasWindowFocus() || modal || event.deviceId!=padId || (down && event.repeatCount!=0)) return true
        val device=validDevice(padId) ?: return true
        val age=SystemClock.uptimeMillis()-event.eventTime
        if (down && (event.isCanceled || age !in 0L..160L)) return true
        when(key) {
            KeyEvent.KEYCODE_BUTTON_A -> {
                if (down) { verify=null; hintUntil=-1 }
                pilot.cross(down)
            }
            KeyEvent.KEYCODE_BUTTON_Y -> pilot.triangle(down,now()-age)
            KeyEvent.KEYCODE_BUTTON_L1 -> { precision=down; pilot.fine(down) }
            KeyEvent.KEYCODE_BUTTON_R1 -> if (down) switch()
            KeyEvent.KEYCODE_BUTTON_X -> if (pilot.experiment!=null) pilot.square(down,now()-age)
                else if (down) toggleHud()
            KeyEvent.KEYCODE_DPAD_UP -> if(down) toggleFit()
            KeyEvent.KEYCODE_DPAD_DOWN -> if(down) flip()
            KeyEvent.KEYCODE_DPAD_RIGHT -> if(down) light()
            KeyEvent.KEYCODE_BUTTON_START -> if(down && !authorized()) guide()
            KeyEvent.KEYCODE_BUTTON_THUMBR,KeyEvent.KEYCODE_BUTTON_THUMBL -> if (down && !online()) {
                extras.press(if(key==KeyEvent.KEYCODE_BUTTON_THUMBR) PracticeExtras.Key.R3 else PracticeExtras.Key.L1,pad)
                tell(if(key==KeyEvent.KEYCODE_BUTTON_THUMBR) extras.message.substringBefore(".")
                    else if(extras.headless) "Headless example · Nose right" else "Headless example off")
            }
            KeyEvent.KEYCODE_BUTTON_L2,KeyEvent.KEYCODE_BUTTON_R2 -> {
                val left=key==KeyEvent.KEYCODE_BUTTON_L2
                val analog=if (left) listOf(MotionEvent.AXIS_LTRIGGER,MotionEvent.AXIS_BRAKE)
                    else listOf(MotionEvent.AXIS_RTRIGGER,MotionEvent.AXIS_GAS)
                if (analog.none { device.getMotionRange(it)!=null }) {
                    val v=if(down) 1f else 0f
                    axes(if(left) pad.copy(l2=v) else pad.copy(r2=v),now())
                }
            }
        }
        return true
    }
    override fun onInputDeviceAdded(id:Int)=Unit
    override fun onInputDeviceChanged(id:Int)=onInputDeviceRemoved(id)
    override fun onInputDeviceRemoved(id:Int) {
        if (id!=padId) return
        padId=-1
        if (authorized()) link?.close()
        if (!online()) offline() else resetInput()
        tell("Controller disconnected")
    }
    override fun onResume() {
        super.onResume()
        if (padId >= 0 && validDevice(padId) == null) onInputDeviceRemoved(padId)
        active=true
        inputs.registerInputDeviceListener(this,ui)
        ui.post(tick)
    }
    override fun onWindowFocusChanged(focus:Boolean) {
        super.onWindowFocusChanged(focus)
        if (focus) immerse()
        else if (authorized()) link?.close()
        else if (!online() && ::hud.isInitialized) offline()
    }
    override fun onPause() {
        active=false
        ui.removeCallbacks(tick)
        inputs.unregisterInputDeviceListener(this)
        link?.close()
        if (!online()) offline()
        super.onPause()
    }
    override fun onDestroy() {
        link?.close()
        ui.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
}

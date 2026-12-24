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
    private var layout = FlightLayout.GAME
    private val circleDown = mutableSetOf<Int>()
    private var stopTouch = false
    private val stopHeld get() = circleDown.isNotEmpty() || stopTouch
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
    private lateinit var stick: FlightButton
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
        layout = if (prefs.getBoolean("rc",false)) FlightLayout.RC else FlightLayout.GAME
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
            enable=key(Glyph.GUIDE,"Enable flight controls","Enable controls",153,mint,bg) { setup() }
            stick=key(Glyph.STICK,"Enable live right stick. Movement can start motors.","R3  Live stick",144,amber,bg) { selectStick() }
            land=key(Glyph.CROSS,"Request landing","Land",85,0xe1192a42.toInt()) { requestLand() }
            stop=key(Glyph.STOP,"Emergency motor stop","STOP",89,0xfffc786d.toInt(),0xff270805.toInt()) { emergency() }
            // Emergency takes priority on initial contact, including during another action.
            stop.setOnTouchListener { v,e ->
                when(e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { stopTouch=true; v.performClick() }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> stopTouch=false
                }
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
        extras=PracticeExtras()
        hintUntil=-1
    }
    private fun offline() {
        resetInput()
        pilot=FlightPilot().apply { enable(tuning,mapping=layout) }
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
        // Finish a completed burst without starting another one. An intervening
        // Circle or Cross always wins over an old tap on End.
        synchronized(pilot) {
            val shown=pilot.status
            val state=shown.stage
            if (state.canConfirm) {
                if (stopHeld || !pilot.confirmStill(shown)) {
                    tell("Release the controls before ending")
                    return
                }
            } else if (state.airbornePossible || state.emergency || state==FlightStage.PROBE ||
                state==FlightStage.HOLD || pilot.closingCommand()!=MotorCommand.NONE) return
            link?.close()
        }
    }
    private fun leave() {
        if (!online()) { finish(); return }
        val s=pilot.status.stage
        when {
            s.inControl || s==FlightStage.HOLD -> requestLand()
            s==FlightStage.PROBE -> emergency()
            s.canConfirm -> disconnect()
            s.landing || s.emergency -> tell("Finishing command")
            else -> { quit=true; disconnect() }
        }
    }
    @Deprecated("Use the in-app exit during an active flight")
    override fun onBackPressed() = leave()

    private fun emergency() {
        if (!pilot.enabled) return
        hintUntil=-1
        pilot.stop()
    }
    private fun requestLand() {
        hintUntil=-1
        pilot.land()
    }
    private fun selectStick() {
        if (!active || modal || !hasWindowFocus() || !pilot.enabled || pilot.experiment!=null ||
            validDevice(padId)==null || link?.closing==true || !pilot.status.stage.canSelectStick) return
        if (online() && link?.feed?.hasFreshPicture()!=true) { tell("Waiting for camera"); return }
        if (stopHeld || !pilot.selectStick(now())) {
            tell("Center sticks, release buttons and click R3 again")
            return
        }
        extras=PracticeExtras()
        hintUntil=-1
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
    private fun profile() = layout.title+"   /   Lift "+if(tuning.swapVertical) "C" else "B"

    private fun guide() {
        if (authorized() || modal) return
        modal=true
        val body=box()
        fun options(first:String,second:String,useSecond:Boolean):RadioButton {
            val group=RadioGroup(this).apply { orientation=RadioGroup.HORIZONTAL }
            body.addView(group)
            fun add(label:String)=RadioButton(this).apply {
                id=View.generateViewId()
                text=label
                group.addView(this,RadioGroup.LayoutParams(0,-2,1f))
            }
            val a=add(first)
            val b=add(second)
            group.check(if(useSecond) b.id else a.id)
            return b
        }
        val rc=options("Game","RC",layout==FlightLayout.RC)
        body.copyLine("Game   /   Move with left, turn with right. R2 climbs, L2 descends.")
        body.copyLine("RC   /   Move with right. Left turns and adjusts lift. Triggers override left stick lift.")
        val c=options("Lift B  /  Move C","Lift C  /  Move B",tuning.swapVertical)
        body.copyLine("Both vertical mappings are unverified. Use Tune for flight sensitivity.",amber)
        body.copyLine("R3   /   Live right stick",mint)
        body.copyLine("Before takeoff or after a stop, click R3 once for direct right stick input. It always uses A and C at the recorded range. Moving it can start motors. Circle stops output and requests a motor cut.",amber)
        body.copyLine("Hold Triangle to take off. Cross requests landing. Hold Cross for a second burst. Check the motors yourself.")
        body.copyLine("R1   Switch lens     /     L1   Half flight sensitivity     /     Square   Minimal HUD")
        body.copyLine("D-pad   Up for fit or fill, down for rotation, right for contrast. In practice use L3 for headless and D-pad left for a roll preview.")
        dialog("Flight controls",body).setPositiveButton("Save") { _,_ ->
            layout=if(rc.isChecked) FlightLayout.RC else FlightLayout.GAME
            tuning=tuning.copy(swapVertical=c.isChecked)
            prefs.edit().putBoolean("heightC",c.isChecked).putBoolean("rc",rc.isChecked).apply()
            if (!online()) offline()
            tell(profile())
        }.setNegativeButton("Cancel",null).show()
    }

    private fun setup() {
        val session=link ?: return
        if (authorized() || modal || !active || !hasWindowFocus() || session.closing ||
            !session.feed.hasFreshPicture()) return
        if (validDevice(padId)==null) { tell("Move a stick on your DualSense first"); return }
        if (stopHeld || !pad.axesCentered()) { tell("Center sticks and release the controls"); return }
        // Explicit activation starts neutral. No stored deflection or button
        // crosses from camera view to this new control session.
        resetInput()
        pilot.enable(tuning,mapping=layout)
        axes(Pad(),now())
        refresh()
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
        val alert=dialog("Signal lab",body).setNegativeButton("Cancel",null)
            .setPositiveButton("Set up test") { _,_ ->
                val flag=choices[group.checkedRadioButtonId]
                if (flag!=null && !stopHeld && session===link && !session.closing &&
                    active && padId==chosen && validDevice(chosen)!=null &&
                    session.feed.fresh(now())!=null && pad.axesCentered()) {
                    resetInput()
                    pilot.enable(tuning,flag)
                    axes(Pad(),now())
                } else tell("Center controls and check the camera")
            }.show()
        fun update() {
            alert.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled=
                group.checkedRadioButtonId in choices
        }
        group.setOnCheckedChangeListener { _,_->update() }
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
        val testing=pilot.experiment!=null
        val direct=stage==FlightStage.DIRECT
        val possible=playing || stage==FlightStage.HOLD
        back.shown(!control || !possible)
        guide.shown(!control)
        save.shown(!online && savedTrace?.hasData==true,!writing)
        connect.shown(!online,!writing)
        end.shown(online && (!possible || stage.canConfirm) && stage!=FlightStage.PROBE,!closed)
        val closeLabel=if (stage.canConfirm) "End" else "Disconnect"
        if (end.text.toString()!=closeLabel) end.text=closeLabel
        lab.shown(online && !control,isLive)
        enable.shown(online && !control,isLive)
        lens.shown(online,isLive && stage.allowLens && !testing)
        fit.shown(online)
        rotate.shown(online)
        lightButton.shown(true)
        reticle.shown(true)
        land.shown(possible && !stage.emergency && !testing,!closed)
        stop.shown(control || possible)
        stick.shown(stage.canSelectStick && !testing && !closed,(!online || isLive) && !stopHeld)
        val input=when {
            direct -> Motion(strafe=(state.axes.a-128)/42f,forward=(state.axes.c-128)/127f)
            stage.canConfirm -> Motion()
            !online || !control || stage==FlightStage.READY -> flightMix(pad,tuning,precision,layout)
            stage==FlightStage.PILOT && !state.expired && isLive -> flightMix(pad,tuning,precision,layout)
            else -> Motion()
        }
        val hintText=when {
            closed -> "Closing · Check the motors"
            stage==FlightStage.CUT -> "Stop requested · Release the controls"
            stage==FlightStage.LAND -> state.note
            stage==FlightStage.LAUNCH -> "Takeoff requested"
            stage==FlightStage.PROBE -> "Sending centered test · Keep clear"
            stage==FlightStage.REVIEW || (testing && stage.canConfirm) -> "Test ended · Check motors, then disconnect"
            testing && stage==FlightStage.HOLD -> "Keep holding Square"
            testing && stage==FlightStage.READY -> "Hold Square · "+pilot.experiment?.shortName+" test"
            stage==FlightStage.HOLD -> "Keep holding Triangle"
            online && !isLive -> if (stage.inControl) "Video lost · Check the drone" else "Check the drone Wi-Fi"
            t<hintUntil -> hint
            stage.canConfirm && stopHeld -> "Release Circle or STOP"
            stage.canConfirm && !pad.axesCentered() -> "Stick paused · Center, then click R3 to enable"
            stage==FlightStage.STOPPED -> "Motors still? R3 enables live stick · Movement can spin motors"
            stage==FlightStage.CHECK -> "Cross retries · If stopped, hold Triangle or click R3 for live stick"
            state.expired -> "Output centered · Release and move the stick"
            direct -> if (online) "Right stick can spin motors · Center and hold Triangle for flight"
                      else "Right stick practice · Center and hold Triangle for flight"
            state.precision -> "Precision  /  50%"
            !online && padId<0 -> "Move a stick to practice   /   Connect for live video"
            online && !control -> if (padId<0) "Camera only · Move a stick to select your controller" else
                profile()+"   /   Unverified · Change in Controls"
            stage==FlightStage.CENTER && !testing && !pad.axesCentered() -> "Center, then click R3 for live right stick"
            stage==FlightStage.CENTER -> if (lastAxis<0) "Move and center a stick" else "Center sticks and release triggers"
            stage==FlightStage.READY && !compact -> if (online) "Hold Triangle for takeoff · R3 enables stick that can spin motors" else "Hold Triangle for takeoff   /   R3 for stick practice"
            else -> ""
        }
        hud.data=HudData(mode,picture,input,state,padId>=0,live?.feed?.fps ?: 0,
            if (picture==null) 0 else ((t-picture.whenMs)/20*20).toInt(),
            if(state.launchAt<0) -1 else (t-state.launchAt)/1000,compact,fill,inverted,boost,hintText,pad.rightX,-pad.rightY,layout)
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
            if (!down) circleDown.remove(event.deviceId)
            else if (event.repeatCount==0) {
                circleDown.add(event.deviceId)
                if (online() || pilot.status.stage.airbornePossible || pilot.status.stage.emergency ||
                    pilot.status.stage==FlightStage.HOLD) emergency() else offline()
            }
            return true
        }
        if (!active || !hasWindowFocus() || modal || event.deviceId!=padId || (down && event.repeatCount!=0)) return true
        val device=validDevice(padId) ?: return true
        val age=SystemClock.uptimeMillis()-event.eventTime
        if (down && (event.isCanceled || age !in 0L..160L)) return true
        when(key) {
            KeyEvent.KEYCODE_BUTTON_A -> {
                if (down) hintUntil=-1
                pilot.cross(down)
            }
            KeyEvent.KEYCODE_BUTTON_Y -> if (!down || !stopHeld) pilot.triangle(down,now()-age)
            KeyEvent.KEYCODE_BUTTON_L1 -> { precision=down; pilot.fine(down) }
            KeyEvent.KEYCODE_BUTTON_R1 -> if (down) switch()
            KeyEvent.KEYCODE_BUTTON_X -> if (pilot.experiment!=null) pilot.square(down,now()-age)
                else if (down) toggleHud()
            KeyEvent.KEYCODE_DPAD_UP -> if(down) toggleFit()
            KeyEvent.KEYCODE_DPAD_DOWN -> if(down) flip()
            KeyEvent.KEYCODE_DPAD_RIGHT -> if(down) light()
            KeyEvent.KEYCODE_BUTTON_START -> if(down && !authorized()) guide()
            KeyEvent.KEYCODE_BUTTON_THUMBR -> if (down) selectStick()
            KeyEvent.KEYCODE_DPAD_LEFT,KeyEvent.KEYCODE_BUTTON_THUMBL -> if (down && !online()) {
                extras.press(if(key==KeyEvent.KEYCODE_DPAD_LEFT) PracticeExtras.Key.R3 else PracticeExtras.Key.L1,pad)
                tell(if(key==KeyEvent.KEYCODE_DPAD_LEFT) extras.message.substringBefore(".")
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
        circleDown.remove(id)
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
        circleDown.clear()
        stopTouch=false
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

package io.baxtor.liftpad

import kotlin.math.abs
import kotlin.math.roundToInt

/** Two *centered* candidates present in the stock app's 14-byte captures.
 * A bench flag session cannot transition to piloting or send any stick movement. */
internal enum class BenchFlag(val bit: Int, val shortName: String) {
    CORRECT(0x80,"Correct"), HEADLESS(0x10,"Headless")
}


/** These are transmitter states. No transition is an acknowledgement by the aircraft. */
internal enum class FlightStage {
    VIEW, CENTER, READY, DIRECT, HOLD, LAUNCH, PILOT, LAND, CHECK, CUT, STOPPED, PROBE, REVIEW;

    val inControl get() = this == LAUNCH || this == PILOT || this == DIRECT
    val landing get() = this == LAND || this == CHECK
    val emergency get() = this == CUT || this == STOPPED
    val airbornePossible get() = inControl || landing
    val canConfirm get() = this == CHECK || this == STOPPED
    val canSelectStick get() = canConfirm || this == READY
    val allowLens get() = this == VIEW || this == CENTER || this == READY || this == PILOT
}

internal data class FlightStatus(
    val stage: FlightStage = FlightStage.VIEW,
    val axes: Channels = Channels(),
    val action: MotorCommand = MotorCommand.NONE,
    val progress: Float = 0f,
    val launchAt: Long = -1,
    val requests: Int = 0,
    val landCount: Int = 0,
    val note: String = "",
    val precision: Boolean = false,
    val expired: Boolean = false,
    val experiment: BenchFlag? = null
) {
    fun bytes(): ByteArray {
        check(stage != FlightStage.VIEW)
        val expected = when (stage) {
            FlightStage.LAUNCH -> MotorCommand.TAKEOFF
            FlightStage.LAND -> MotorCommand.LAND
            FlightStage.CUT -> MotorCommand.STOP
            else -> MotorCommand.NONE
        }
        check(action == expected)
        if (stage == FlightStage.DIRECT) {
            check(experiment == null && axes.b == 128 && axes.d == 128)
            check(axes.a in 86..170 && axes.c in 1..255)
        } else check(axes == Channels() || stage == FlightStage.PILOT)
        if (experiment != null) {
            check(axes == Channels() && (action == MotorCommand.NONE || action == MotorCommand.STOP))
            if (stage == FlightStage.PROBE) return Wire.frame(Channels()).apply {
                this[10]=experiment.bit.toByte()
                this[11]=experiment.bit.toByte()
            }
        }
        check(stage != FlightStage.PROBE)
        return TriggerOutput(Phase.ACTIVE,action,axes).packet()
    }
}

internal fun Pad.validAxes() = listOf(leftX,leftY,rightX,rightY).all { it in -1f..1f } &&
    l2 in 0f..1f && r2 in 0f..1f

internal enum class FlightLayout(val title: String) { GAME("Game"), RC("RC") }

internal fun flightMix(input: Pad, tune: Tuning, precision: Boolean,
                       layout: FlightLayout = FlightLayout.GAME): Motion {
    if (!input.validAxes()) return Motion()
    val p = when (layout) {
        FlightLayout.GAME -> if (input.l2 > .05f && input.r2 > .05f) input.copy(l2=0f,r2=0f) else input
        FlightLayout.RC -> {
            // Stick layout from the vendor UI. Never sum two lift sources.
            val y = -input.leftY
            val lift = when {
                input.l2 > .05f && input.r2 > .05f -> 0f
                input.l2 > .05f || input.r2 > .05f -> input.r2-input.l2
                abs(y) <= tune.dead.coerceIn(0,30)/100f -> 0f
                else -> y
            }
            Pad(input.rightX,input.rightY,input.leftX,0f,(-lift).coerceAtLeast(0f),lift.coerceAtLeast(0f))
        }
    }
    val m = Mixer.map(p,tune)
    return if (precision) Motion(m.strafe*.5f,m.forward*.5f,m.turn*.5f,m.lift*.5f) else m
}

/** Two fields moved together in both recorded post-stop gestures. No physical
 * channel designation is assumed here. Movement alone may start a motor. */
internal fun directStick(p: Pad): Channels {
    if (!p.validAxes() || maxOf(abs(p.rightX),abs(p.rightY)) < .10f) return Channels()
    fun sample(v: Float, width: Int) = if (abs(v)<.04f) 128 else 128+(width*v).roundToInt()
    return Channels(a=sample(p.rightX,42),c=sample(-p.rightY,127))
}

/** Explicit user input selects each source of movement. No recorded sequence,
 * automatic rearm, startup request or generated takeoff is part of direct mode. */
internal class FlightPilot {
    companion object {
        const val HOLD_MS = 680L
        const val CENTER_TICKS = 25
        const val BURST = 25
        const val CUT_TICKS = 24
        const val VIDEO_MS = 600L
        const val LOSS_MS = 3000L
        const val AXIS_MS = 1000L
    }

    @Volatile var status = FlightStatus()
        private set
    @Volatile var enabled = false
        private set
    private var stage = FlightStage.VIEW
    private var tuning = Tuning()
    private var layout = FlightLayout.GAME
    private var directAt = -1L
    private var holdOrigin = FlightStage.CENTER
    private var lastVideo = false
    private var pad = Pad()
    private var lastAxis = -1L
    private var pressedAt = -1L
    private var holding = false
    private var precision = false
    private var neutralTicks = 0
    private var remaining = 0
    private var lastTick = -1L
    private var start = -1L
    private var launchCount = 0
    private var landCount = 0
    private var linkLost = -1L
    private var note = ""
    private var needCenter = false
    private var retry = false
    private var heldLand = false
    private var crossDown = false
    @Volatile var experiment: BenchFlag? = null
        private set

    @Synchronized fun enable(config: Tuning, trial: BenchFlag? = null,
                             mapping: FlightLayout = FlightLayout.GAME) {
        check(!enabled)
        tuning = config
        layout = mapping
        experiment = trial
        stage = FlightStage.CENTER
        enabled = true
    }

    @Synchronized fun axes(value: Pad, time: Long) {
        if (!enabled || time < lastAxis) return
        if (!value.validAxes()) {
            pad = Pad()
            lastAxis = -1L
            needCenter = true
            cancelHold()
            return
        }
        lastAxis = time
        pad = value
        if (!pad.axesCentered()) { cancelHold(); heldLand = false }
        else needCenter = false
    }

    @Synchronized fun fine(on: Boolean) { precision = on }

    /** New click only. A stick already displaced when the stop arrived cannot
     * escape the latch, even if Android delivers that motion after the click. */
    @Synchronized fun selectStick(now: Long): Boolean {
        if (!enabled || experiment != null || !stage.canSelectStick || stage != status.stage ||
            !lastVideo || now-lastTick !in 0L..160L || lastAxis < 0 || needCenter ||
            !pad.axesCentered() || holding || crossDown || retry || remaining != 0) return false
        directAt = now
        stage = FlightStage.DIRECT
        start = -1
        note = ""
        return true
    }

    private fun cancelHold() {
        pressedAt = -1L
        if (stage == FlightStage.HOLD) {
            stage = holdOrigin
            if (stage == FlightStage.DIRECT && !pad.axesCentered()) needCenter = true
        }
        if (stage == FlightStage.CENTER || stage == FlightStage.READY) {
            neutralTicks = 0
            stage = FlightStage.CENTER
        }
    }

    @Synchronized fun triangle(down: Boolean, now: Long) = hold(down,now,false)
    @Synchronized fun square(down: Boolean, now: Long) = hold(down,now,true)
    private fun hold(down: Boolean, now: Long, bench: Boolean) {
        if (!enabled || (experiment!=null) != bench) return
        if (!down) {
            holding = false
            if (stage == FlightStage.HOLD) cancelHold()
            return
        }
        if (holding) return
        holding = true
        if ((stage != FlightStage.READY && stage != FlightStage.DIRECT && stage != FlightStage.CHECK) ||
            crossDown || retry || !lastVideo || !pad.axesCentered() || lastAxis < 0 || needCenter ||
            now < lastTick - 140L || now - lastTick > 160L) return
        holdOrigin = if (stage == FlightStage.READY) FlightStage.CENTER else stage
        pressedAt = now
        stage = FlightStage.HOLD
    }

    private fun beginLand(reason: String) {
        stage = FlightStage.LAND
        note = reason
        remaining = BURST
        landCount++
        retry = false
        heldLand = false
    }

    @Synchronized fun cross(down: Boolean) {
        crossDown = down
        if (down) {
            val fresh = stage.inControl || stage==FlightStage.CHECK
            land()
            heldLand = fresh && pad.axesCentered()
        } else heldLand = false
    }

    @Synchronized fun land(reason: String = "Land requested") {
        if (stage == FlightStage.HOLD) cancelHold()
        when {
            stage.inControl -> beginLand(reason)
            stage == FlightStage.LAND -> retry = true
            stage == FlightStage.CHECK -> beginLand(reason)
            else -> cancelHold()
        }
    }

    @Synchronized fun stop() {
        if (!enabled) return
        stage = FlightStage.CUT
        remaining = CUT_TICKS
        pressedAt = -1
        retry = false
        heldLand = false
        note = "Emergency stop requested"
    }

    /** Input from a separate human observation. A stale button cannot unlock a newer run. */
    @Synchronized fun confirmStill(shown: FlightStatus): Boolean {
        if (!stage.canConfirm || stage != shown.stage || shown.requests != launchCount ||
            shown.landCount != landCount || retry || !pad.axesCentered() || holding || crossDown) return false
        stage = if (experiment == null) FlightStage.CENTER else FlightStage.REVIEW
        neutralTicks = 0
        lastAxis = -1
        pressedAt = -1
        precision = false
        start = -1
        note = ""
        return true
    }

    @Synchronized fun closingCommand(): MotorCommand = when {
        stage.emergency || stage == FlightStage.PROBE -> MotorCommand.STOP
        stage.airbornePossible || (stage == FlightStage.HOLD && holdOrigin.airbornePossible) -> MotorCommand.LAND
        else -> MotorCommand.NONE
    }

    /** Called by the sender at the captured 40 ms cadence. One emission per tick, no catch-up. */
    @Synchronized fun tick(now: Long, hasVideo: Boolean): FlightStatus {
        if (!enabled) return status
        val skipped = lastTick >= 0 && now - lastTick !in 0L..200L
        lastTick = now
        lastVideo = hasVideo
        if (!hasVideo) {
            if (linkLost < 0L) linkLost = now
            cancelHold()
            if (stage.inControl && !pad.axesCentered()) needCenter = true
            if (stage == FlightStage.LAUNCH || stage == FlightStage.DIRECT ||
                (stage.inControl && now-linkLost >= LOSS_MS))
                beginLand("Video lost · Land requested")
        } else linkLost = -1L
        if (skipped) {
            cancelHold()
            if (stage.inControl) beginLand("Input delayed · Land requested")
        }
        if (stage == FlightStage.PROBE && (!hasVideo || skipped || !pad.axesCentered())) stop()
        if (stage == FlightStage.CENTER || stage == FlightStage.READY) {
            if (hasVideo && lastAxis >= 0 && pad.axesCentered() && !holding && !crossDown && !needCenter) {
                if (++neutralTicks >= CENTER_TICKS) stage = FlightStage.READY
            } else cancelHold()
        }
        if (stage == FlightStage.HOLD) {
            if (!holding || !pad.axesCentered() || !hasVideo || pressedAt !in 0L..now) cancelHold()
            else if (now - pressedAt >= HOLD_MS) {
                stage = if (experiment==null) FlightStage.LAUNCH else FlightStage.PROBE
                remaining = BURST
                if (experiment==null) launchCount++
                landCount = 0
                note = ""
                start = now
            }
        }
        if (remaining == 0) {
            when (stage) {
                FlightStage.LAUNCH -> stage = FlightStage.PILOT
                FlightStage.CUT -> stage = FlightStage.STOPPED
                FlightStage.PROBE -> stage = FlightStage.REVIEW
                FlightStage.LAND -> {
                    stage = FlightStage.CHECK
                    if (heldLand) retry = true
                    heldLand = false
                }
                FlightStage.CHECK -> if (retry) beginLand("Land requested again")
                else -> Unit
            }
        }
        val command = when (stage) {
            FlightStage.LAUNCH -> MotorCommand.TAKEOFF
            FlightStage.LAND -> MotorCommand.LAND
            FlightStage.CUT -> MotorCommand.STOP
            else -> MotorCommand.NONE
        }
        if (remaining > 0) remaining--
        val expired = now-lastAxis !in 0L until AXIS_MS || lastAxis < 0
        val axes = when {
            expired || needCenter || !hasVideo -> Channels()
            stage == FlightStage.DIRECT && lastAxis > directAt -> directStick(pad)
            stage == FlightStage.PILOT -> flightMix(pad,tuning,precision,layout).encode(tuning.swapVertical)
            else -> Channels()
        }
        val progress = when (stage) {
            FlightStage.HOLD -> (now-pressedAt).toFloat()/HOLD_MS
            FlightStage.CENTER -> neutralTicks.toFloat()/CENTER_TICKS
            FlightStage.LAUNCH, FlightStage.LAND, FlightStage.PROBE -> 1f-remaining.toFloat()/BURST
            FlightStage.CUT -> 1f-remaining.toFloat()/CUT_TICKS
            else -> 0f
        }
        return FlightStatus(stage,axes,command,progress.coerceIn(0f,1f),start,launchCount,landCount,
            note,precision,(stage == FlightStage.PILOT || stage == FlightStage.DIRECT) &&
                (expired || needCenter) && !pad.axesCentered(),experiment).also { status = it }
    }
}

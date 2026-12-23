package io.baxtor.liftpad

import kotlin.math.abs

/** One discrete action per frame. The existing stick encoder always has a zero action byte.
 * The action bytes match the labeled RCFPVPro capture. Physical response is unverified. */
internal enum class MotorCommand(val code: Int) {
    NONE(0), TAKEOFF(1), LAND(2), STOP(4)
}

internal enum class Phase { WAITING, CAMERA, NEUTRAL, CHECK_STICK, RECENTER, CENTER, READY, HOLD_R2, START, ACTIVE, HOLD_L2, LAND, SETTLE, VERIFY, STANDBY, STOP, DONE }

internal enum class LandCause(val label: String) {
    L2("L2 hold"), TIMER("6 s timer"), BOTH("L2 and timer together")
}

internal enum class LandStep { SINGLE, HOLD_FOR_SECOND, SECOND }

internal data class TriggerOutput(
    val phase: Phase,
    val command: MotorCommand = MotorCommand.NONE,
    val channels: Channels = Channels(),
    val progress: Float = 0f,
    val remainingMs: Long = 0L,
    val landCause: LandCause? = null,
    val round: Int = 0,
    val landStep: LandStep = LandStep.SINGLE
) {
    fun packet(): ByteArray {
        require(command == MotorCommand.NONE || channels == Channels())
        return Wire.frame(channels).apply {
            this[10] = command.code.toByte()
            this[11] = (this[11].toInt() xor command.code).toByte()
        }
    }
}

/** Controller intent only. Does not infer a takeoff, hover, ground contact or successful landing.
 * One cycle, with an independent deadline for the landing request. All times are uptime ms. */
internal class TriggerCycle(private val tuning: Tuning, private val practiceOnly: Boolean = false) {
    companion object {
        const val HOLD = 600L
        const val ACTION = 1000L
        const val ACTIVE_LIMIT = 6000L
        const val SETTLE = 800L // Offline animation only
        const val BACKUP_MS = 5000L // From the first landing request, including both bursts.
        private const val BURST_PACKETS = 25
        private const val FULL = .85f
        private const val RELEASED = .05f
    }
    var phase = Phase.WAITING
        private set
    private var since = 0L
    private var started = -1L
    private var last = -1L
    private var released = false
    private var lowering = -1L
    private var lastNeutral = -1L
    private var holding = -1L
    private var landCause: LandCause? = null
    private var firstLand = -1L
    private var step = LandStep.SINGLE
    private var takeoffCount = 0
    private var burstCount = 0
    private var separated = false

    private fun enter(next: Phase, now: Long) {
        if (phase != next) { phase = next; since = now }
    }

    private fun command(now: Long, action: MotorCommand) =
        TriggerOutput(phase, action, progress = ((now - since) / ACTION.toFloat()).coerceIn(0f,1f),
            remainingMs = if (action == MotorCommand.TAKEOFF) timeLeft(now) else 0L)

    // The reference capture has 25 land frames, one centered frame and 25 land frames.
    // This is a deliberate controller gesture. The capture doesn't identify touch duration.
    private fun landing(now: Long, s: Sample): TriggerOutput {
        val remaining = BACKUP_MS - (now - firstLand)
        if (!practiceOnly && remaining <= 0L) {
            enter(Phase.STOP,now)
            return command(now,MotorCommand.STOP)
        }
        if (phase == Phase.LAND) {
            // A release, combined input or expired event permanently cancels the option.
            // A steady Android trigger may report only its initial press.
            val pad = s.raw
            if (step == LandStep.HOLD_FOR_SECOND && (pad.l2 < FULL || pad.r2 > RELEASED ||
                    !pad.copy(l2=0f).centered() || now - s.lastEvent !in 0L..1800L ||
                    now - firstLand > 1200L)) step = LandStep.SINGLE
            if (separated && step == LandStep.HOLD_FOR_SECOND) {
                step = LandStep.SECOND
                since = now
                burstCount = 0
            }
            if (burstCount < BURST_PACKETS && now - since < ACTION) {
                burstCount++
                return TriggerOutput(phase,MotorCommand.LAND,progress=burstCount/BURST_PACKETS.toFloat(),
                    remainingMs=remaining,landCause=landCause,landStep=step)
            }
            if (step == LandStep.HOLD_FOR_SECOND) {
                separated = true
                return TriggerOutput(phase,progress=1f,remainingMs=remaining,landCause=landCause,landStep=step)
            }
            enter(if (practiceOnly) Phase.SETTLE else Phase.VERIFY, now)
        }
        return TriggerOutput(phase,remainingMs=remaining,landCause=landCause,landStep=step)
    }

    private fun timeLeft(now: Long) =
        if (practiceOnly) 0L else (ACTIVE_LIMIT - (now-started)).coerceAtLeast(0L)

    fun next(now: Long, s: Sample, ready: Boolean = true): TriggerOutput {
        require(now >= 0 && now >= last)
        last = now
        if (phase == Phase.DONE) return TriggerOutput(phase)
        val pad = s.raw
        val age = now - s.lastEvent
        val valid = pad.l2 in 0f..1f && pad.r2 in 0f..1f &&
            pad.leftX in -1f..1f && pad.leftY in -1f..1f &&
            pad.rightX in -1f..1f && pad.rightY in -1f..1f
        if (started < 0) {
            val centered = valid && pad.centered()
            val straight = valid && abs(pad.leftX) < .1f && abs(pad.leftY) < .1f &&
                abs(pad.rightX) < .1f && abs(pad.rightY) < .1f && pad.l2 <= RELEASED
            if (!ready || !straight) {
                lastNeutral = -1
                holding = -1
                enter(if (ready) Phase.CENTER else Phase.WAITING, now)
                return TriggerOutput(phase)
            }
            if (centered) {
                lastNeutral = now
                holding = -1
                enter(Phase.READY, now)
                return TriggerOutput(phase)
            }
            // A pull that began before the link became ready cannot start the motors.
            if (lastNeutral < 0 || s.lastEvent <= lastNeutral || s.lastEvent < 0 ||
                age !in 0L..780L || (holding < 0 && now - lastNeutral > 1600)) {
                lastNeutral = -1
                holding = -1
                enter(Phase.CENTER, now)
                return TriggerOutput(phase)
            }
            if (pad.r2 < FULL) {
                if (holding >= 0) lastNeutral = -1
                holding = -1
                enter(if (lastNeutral < 0) Phase.CENTER else Phase.READY, now)
                return TriggerOutput(phase)
            }
            if (holding < 0) {
                if (age > 160L) {
                    lastNeutral = -1
                    enter(Phase.CENTER, now)
                    return TriggerOutput(phase)
                }
                holding = now
                enter(Phase.HOLD_R2, now)
            }
            if (now - holding < HOLD) return TriggerOutput(phase, progress = (now-holding)/HOLD.toFloat())
            started = now
            enter(Phase.START, now)
        }

        // Loss of readiness after the takeoff request is terminal. Never try to relaunch.
        if (!ready || !valid) enter(Phase.STOP, now)
        if (phase == Phase.STOP) return command(now, MotorCommand.STOP)
        if (phase == Phase.LAND || phase == Phase.VERIFY) return landing(now,s)
        if (phase == Phase.SETTLE && now - since >= SETTLE) enter(Phase.STOP, now)
        if (phase == Phase.STOP) return command(now, MotorCommand.STOP)
        if (phase == Phase.SETTLE) return TriggerOutput(phase)

        val left = pad.l2 >= FULL && pad.r2 <= RELEASED && s.lastEvent > started
        if (!left) lowering = -1
        if (left && lowering < 0) lowering = now
        val timer = !practiceOnly && now - started >= ACTIVE_LIMIT
        val held = lowering >= 0 && now - lowering >= HOLD
        if (timer || held) {
            landCause = when {
                timer && held -> LandCause.BOTH
                held -> LandCause.L2
                else -> LandCause.TIMER
            }
            firstLand = now
            if (landCause == LandCause.L2) step = LandStep.HOLD_FOR_SECOND
            enter(Phase.LAND, now)
            return landing(now,s)
        }
        if (pad.r2 <= RELEASED && s.lastEvent > started) released = true
        if (phase == Phase.START && now - started < ACTION && !left) {
            // A late first tick can put a 26th send just inside one second. Keep
            // any spare ticks centered without opening the analog input gate early.
            if (takeoffCount < BURST_PACKETS) {
                takeoffCount++
                return command(now,MotorCommand.TAKEOFF)
            }
            return TriggerOutput(phase,progress=1f,remainingMs=timeLeft(now))
        }
        enter(if (left) Phase.HOLD_L2 else Phase.ACTIVE, now)
        // The launch squeeze cannot also give a climb command. No lateral or yaw output.
        val lift = if (released && age in 0L..399L && !left && !(pad.l2 > RELEASED && pad.r2 > RELEASED))
            Mixer.map(pad,tuning).lift else 0f
        val ch = Motion(0f,0f,0f,lift).encode(tuning.swapVertical,limit=12)
        return TriggerOutput(phase,channels=ch,progress=if (left) (now-lowering)/HOLD.toFloat() else 0f,
            remainingMs=timeLeft(now))
    }
}

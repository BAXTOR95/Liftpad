package io.baxtor.liftpad

/** One discrete action per frame. The existing stick encoder always has a zero action byte.
 * The action bytes match the labeled RCFPVPro capture. Physical response is unverified. */
internal enum class MotorCommand(val code: Int) {
    NONE(0), TAKEOFF(1), LAND(2), STOP(4)
}

internal enum class CycleMode { MANUAL, TIMED, PRACTICE }

internal enum class Phase {
    WAITING, CAMERA, NEUTRAL, CHECK_STICK, RECENTER, CENTER, READY, HOLD_TRIANGLE,
    START, ACTIVE, LAND, VERIFY, STANDBY, STOPPING, CHECK_STOP, CHECK_LINK,
    RECONNECTING, RECHECK_LINK, STOP, DONE;

    val linkChoice get() = this == CHECK_LINK || this == RECHECK_LINK
    val idleExit get() = linkChoice || this == RECONNECTING || this == STANDBY
}

internal enum class StopOrigin(val label: String) { CIRCLE("Circle"), BUTTON("Stop button") }

internal enum class LandCause(val label: String) {
    CROSS("Cross"), TIMER("6 s timer"), BOTH("Cross and timer together")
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
    val elapsedMs: Long = 0L,
    val landAttempt: Int = 0,
    val landStep: LandStep = LandStep.SINGLE,
    val stopId: Int = 0,
    val stopOrigin: StopOrigin? = null,
    val handshakeSent: Boolean = false,
    val autoPending: Boolean = false,
    val reconnectWaitMs: Long = 0
) {
    // A manual handshake requires a fresh stationary check.
    val canTryRecovery get() = phase.linkChoice && !handshakeSent && !autoPending

    // Final check at the live sender. An ordinary action byte alone is insufficient:
    // a deflected channel can spin a motor even with action 00.
    fun sessionPacket(inRun: Boolean): ByteArray {
        if (!inRun) {
            check(command == MotorCommand.NONE || command == MotorCommand.STOP)
            check(channels == Channels())
        }
        if (channels != Channels()) {
            check(phase == Phase.ACTIVE && channels.a == 128 && channels.d == 128)
            check(channels.b in 116..140 && channels.c in 116..140)
            check(channels.b == 128 || channels.c == 128)
        }
        check(command != MotorCommand.TAKEOFF || phase == Phase.START)
        return packet()
    }

    fun packet(): ByteArray {
        require(command == MotorCommand.NONE || channels == Channels())
        return Wire.frame(channels).apply {
            this[10] = command.code.toByte()
            this[11] = (this[11].toInt() xor command.code).toByte()
        }
    }
}

/** Controller intent only. Does not infer a takeoff, hover, ground contact or successful landing.
 * Only the optional timed mode requests landing or emergency stop by elapsed time. */
internal class TriggerCycle(private val tuning: Tuning, mode: CycleMode = CycleMode.MANUAL) {
    private val practiceOnly = mode == CycleMode.PRACTICE
    private val timed = mode == CycleMode.TIMED

    companion object {
        const val HOLD = 600L
        const val ACTION = 1000L
        const val ACTIVE_LIMIT = 6000L
        const val BACKUP_MS = 5000L // Timed mode only. Retries never extend this.
        private const val BURST_PACKETS = 25
        private const val RELEASED = .05f
    }
    var phase = Phase.WAITING
        private set
    private var since = 0L
    private var started = -1L
    private var last = -1L
    private var released = false
    private var lastNeutral = -1L
    private var holding = -1L
    private var landCause: LandCause? = null
    private var firstLand = -1L
    private var attempt = 0
    private var takeoffCount = 0
    private var burstCount = 0
    private var step = LandStep.SINGLE
    private var landingPress = -1L
    private var separated = false

    private fun enter(next: Phase, now: Long) {
        if (phase != next) { phase = next; since = now }
    }

    private fun command(now: Long, action: MotorCommand) =
        TriggerOutput(phase, action, progress = ((now - since) / ACTION.toFloat()).coerceIn(0f,1f),
            remainingMs = if (action == MotorCommand.TAKEOFF) timeLeft(now) else 0L)

    private fun beginLanding(now: Long, cause: LandCause, pressedAt: Long) {
        if (firstLand < 0L) firstLand = now
        attempt++
        landCause = cause
        landingPress = pressedAt
        step = if (cause == LandCause.CROSS) LandStep.HOLD_FOR_SECOND else LandStep.SINGLE
        separated = false
        burstCount = 0
        // Account for a press between sender ticks, without shortening the action
        // by more than one normal tick if Android delivered the input late.
        val start = if (cause == LandCause.CROSS) maxOf(pressedAt,now-Wire.PERIOD_MS+1) else now
        enter(Phase.LAND, start)
    }

    // A single stock Land request lasts about one second (24 or 25 frames).
    // The older capture also has 25 Land, one neutral, 25 Land. Only an
    // uninterrupted hold through that neutral tick enables this second group.
    private fun landing(now: Long, s: Sample): TriggerOutput {
        val remaining = if (timed) BACKUP_MS - (now - firstLand) else 0L
        if (timed && remaining <= 0L) {
            enter(Phase.STOP,now)
            return command(now,MotorCommand.STOP)
        }
        val pad = s.raw
        // The input layer timestamps a real down edge and retains even short taps.
        // A held key or a press during a burst must never queue another request.
        if (phase == Phase.VERIFY && pad.crossAt > since && now-pad.crossAt in 0L..160L)
            beginLanding(now,LandCause.CROSS,pad.crossAt)
        if (phase == Phase.LAND) {
            // Only the uninterrupted press for this request can add a second burst.
            if (step == LandStep.HOLD_FOR_SECOND && (!pad.crossHeld || pad.crossAt != landingPress ||
                    !pad.axesCentered() || pad.triangleAt >= 0 || now - since > 1200L))
                step = LandStep.SINGLE
            if (separated && step == LandStep.HOLD_FOR_SECOND) {
                step = LandStep.SECOND
                since = now
                burstCount = 0
            }
            if (burstCount < BURST_PACKETS && now - since < ACTION) {
                burstCount++
                return TriggerOutput(phase,MotorCommand.LAND,progress=burstCount/BURST_PACKETS.toFloat(),
                    remainingMs=remaining,landCause=landCause,landStep=step,landAttempt=attempt)
            }
            if (step == LandStep.HOLD_FOR_SECOND) {
                separated = true
                return TriggerOutput(phase,progress=1f,remainingMs=remaining,landCause=landCause,landStep=step,landAttempt=attempt)
            }
            enter(Phase.VERIFY, now)
        }
        return TriggerOutput(phase,remainingMs=remaining,landCause=landCause,landStep=step,landAttempt=attempt)
    }

    private fun timeLeft(now: Long) =
        if (!timed) 0L else (ACTIVE_LIMIT - (now-started)).coerceAtLeast(0L)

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
            val press = pad.triangleAt
            if (!ready || !valid || !pad.axesCentered() || pad.crossHeld) {
                lastNeutral = -1
                holding = -1
                enter(if (ready) Phase.CENTER else Phase.WAITING, now)
                return TriggerOutput(phase)
            }
            if (press < 0) {
                lastNeutral = now
                holding = -1
                enter(Phase.READY,now)
                return TriggerOutput(phase)
            }
            // Only accept a fresh Triangle edge after a centered ready tick.
            // A release and re-press between samples cannot continue a hold.
            if (lastNeutral < 0 || press <= lastNeutral || now-press !in 0L..780L ||
                (holding < 0 && now-press > 160L) || (holding >= 0 && holding != press)) {
                lastNeutral = -1
                holding = -1
                enter(Phase.CENTER,now)
                return TriggerOutput(phase)
            }
            if (holding < 0) {
                holding = press
                enter(Phase.HOLD_TRIANGLE,now)
            }
            if (now-since < HOLD) return TriggerOutput(phase,progress=(now-since)/HOLD.toFloat())
            started = now
            enter(Phase.START, now)
        }

        // Loss of readiness after the takeoff request is terminal. Never try to relaunch.
        if (!ready || !valid) enter(Phase.STOP, now)
        if (phase == Phase.STOP) return command(now, MotorCommand.STOP)
        if (phase == Phase.LAND || phase == Phase.VERIFY) return landing(now,s)

        // Retain quick taps between two sends. Landing also overrides an
        // unfinished takeoff burst or a trigger that has not been released.
        val cross = pad.crossAt > started && now-pad.crossAt in 0L..160L
        val timer = timed && now - started >= ACTIVE_LIMIT
        if (timer || cross) {
            val cause = when {
                timer && cross -> LandCause.BOTH
                cross -> LandCause.CROSS
                else -> LandCause.TIMER
            }
            beginLanding(now,cause,pad.crossAt)
            return landing(now,s)
        }
        if (pad.triangleAt < 0 && pad.r2 <= RELEASED && pad.l2 <= RELEASED) released = true
        if (phase == Phase.START && now - started < ACTION) {
            // A late first tick can put a 26th send just inside one second. Keep
            // any spare ticks centered without opening the analog input gate early.
            if (takeoffCount < BURST_PACKETS) {
                takeoffCount++
                return command(now,MotorCommand.TAKEOFF)
            }
            return TriggerOutput(phase,progress=1f,remainingMs=timeLeft(now))
        }
        enter(Phase.ACTIVE, now)
        // Offline practice can display a steady squeeze indefinitely. Keep
        // the live motion watchdog independent of all button activity.
        val recent = age >= 0 && (practiceOnly || age < 400L)
        val lift = if (released && recent && s.lastEvent > started &&
            !(pad.l2 > RELEASED && pad.r2 > RELEASED)) Mixer.map(pad,tuning).lift else 0f
        // Spread the default 30% travel over all 12 bench steps instead of
        // saturating the channel before the trigger reaches halfway.
        val scaled = lift * (12f / (127f * .30f))
        val ch = Motion(0f,0f,0f,scaled).encode(tuning.swapVertical,limit=12)
        return TriggerOutput(phase,channels=ch,remainingMs=timeLeft(now))
    }
}

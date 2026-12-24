package io.baxtor.liftpad

import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

internal enum class PilotChoice { CHECK_OR_END, NEVER_SPUN, RAPID_BLINK, NO_RAPID_BLINK, RECONNECT, DIRECTION, STOPPED_DIRECTION }

/** One foreground Wi-Fi connection. Only a human can observe the light and the motors.
 * The sender owns all state transitions. UI responses are tied to the displayed cycle. */
internal class TriggerSession(
    private val tuning: Tuning,
    val mode: CycleMode = CycleMode.MANUAL,
    val autoReconnect: Boolean = false
) {
    init {
        require(mode != CycleMode.PRACTICE)
        require(!autoReconnect || mode == CycleMode.MANUAL)
    }
    private val timed = mode == CycleMode.TIMED

    companion object {
        const val CAMERA_TIMEOUT = 10_000L
        const val CENTER_MS = 1000L
        const val CENTER_PACKETS = 25
        const val IDLE_MS = 30_000L
        const val STOP_PACKETS = 24
        // e88pilot sends a single handshake burst 1.7 s after a one-shot stop.
        // Our stop lasts 24 packets. Measure from the last successful send.
        const val RECONNECT_DELAY = 1700L
        const val RECONNECT_COPIES = 3
        // Only the timed test has a maximum run length. Fault checks apply in both modes.
        const val MAX_TIMED_CYCLE_MS = TriggerCycle.ACTIVE_LIMIT + TriggerCycle.BACKUP_MS + 500L
    }
    private data class Reply(val shown: TriggerOutput, val choice: PilotChoice)
    private val reply = AtomicReference<Reply?>(null)
    private val pendingStop = AtomicReference<StopOrigin?>(null)
    val stopPending get() = pendingStop.get() != null
    private val started = AtomicBoolean(false)
    val log = MotorLog()
    @Volatile var latest = TriggerOutput(Phase.WAITING)
        private set
    @Volatile var sent = 0
        private set
    @Volatile var requested = false
        private set
    @Volatile var takeoffSends = 0
        private set
    @Volatile var landing = false
        private set
    @Volatile var stopSends = 0
        private set
    @Volatile var stopAttempted = false
        private set
    @Volatile var terminalStopSends = 0
        private set
    @Volatile var confirmed = 0
        private set
    @Volatile var reason = ""
        private set

    // Only an explicit pilot stop on a live manual session can keep its sockets.
    // Return false to use the terminal cancellation path, including before first takeoff.
    fun requestStop(origin: StopOrigin): Boolean {
        if (timed || !requested || stopAttempted || latest.phase == Phase.DONE) return false
        if (latest.phase != Phase.STOPPING) pendingStop.compareAndSet(null,origin)
        return true
    }

    // A stop can happen between runs, when the round number does not change.
    private fun TriggerOutput.matches(other: TriggerOutput) =
        phase == other.phase && round == other.round && landAttempt == other.landAttempt &&
            stopId == other.stopId && directionChecked == other.directionChecked &&
            directionAttempt == other.directionAttempt && handshakeSent == other.handshakeSent &&
            autoPending == other.autoPending

    // The two motor observations require all four to be still. Neither requests motion.
    // A blink report only applies after a separate emergency motor check.
    fun respond(shown: TriggerOutput, choice: PilotChoice = PilotChoice.CHECK_OR_END): Boolean {
        val current = latest
        if (stopPending || shown.round <= 0 || !shown.matches(current)) return false
        val allowed = when (choice) {
            PilotChoice.CHECK_OR_END -> shown.phase == Phase.VERIFY || shown.phase == Phase.CHECK_STOP ||
                shown.phase == Phase.VERIFY_DIRECTION || shown.phase.idleExit
            PilotChoice.NEVER_SPUN -> shown.round > confirmed &&
                (shown.phase == Phase.VERIFY || shown.phase == Phase.CHECK_STOP)
            PilotChoice.RAPID_BLINK, PilotChoice.NO_RAPID_BLINK -> shown.phase.linkChoice
            PilotChoice.STOPPED_DIRECTION -> !timed && !autoReconnect && current.phase == Phase.CHECK_STOP
            PilotChoice.DIRECTION -> !timed && current.phase.linkChoice && !current.autoPending &&
                current.remainingMs > DirectionCheck.MIN_TIME_LEFT
            PilotChoice.RECONNECT -> !timed && current.canTryRecovery &&
                shown.reconnectWaitMs == 0L && current.reconnectWaitMs == 0L && current.remainingMs > CENTER_MS
        }
        return allowed && reply.compareAndSet(null, Reply(shown,choice))
    }

    fun run(
        clock: () -> Long, pause: (Long) -> Unit, closed: () -> Boolean,
        routeOk: () -> Boolean, videoOk: (Long) -> Boolean, uiOk: (Long) -> Boolean,
        input: () -> Sample, write: (ByteArray) -> Unit,
        writeHello: (ByteArray) -> Unit = { error("No video socket for reconnect") }
    ) {
        check(started.compareAndSet(false,true))
        val start = clock()
        var next = start
        var checkRoute = start
        var idleDeadline = start + CAMERA_TIMEOUT
        var activeDeadline = Long.MAX_VALUE
        var elapsedFrom = 0L
        var firstControl = -1L
        var stableAt = -1L
        var warmPackets = 0
        var active = false
        var cleanExit = false
        var stopId = 0
        var stopOrigin: StopOrigin? = null
        var stopRemaining = 0
        var checkingLink = false
        var reconnectAllowedAt = Long.MAX_VALUE
        var autoPending = false
        var direction: DirectionCheck? = null
        var directionChecked = false
        var directionAttempt = 0
        var gesture = emptyList<Channels>()
        var reconnectedAt = -1L
        var cycle = TriggerCycle(tuning,mode)
        val stick = StickCheck()
        try {
            while (!closed()) {
                val now = clock()
                if (now < start || now - next > 120L) { reason = "Timing gap"; break }
                if (!uiOk(now)) { reason = "Controller or app unavailable"; break }
                if (now >= checkRoute) {
                    if (!routeOk()) { reason = "Wi-Fi changed"; break }
                    checkRoute = now + 360L
                }
                val video = videoOk(now)
                if (requested && !video) { reason = "Camera link stalled"; break }
                if (active && now >= activeDeadline) { reason = "Motor test time limit"; break }
                if (!active && !stopPending && now >= idleDeadline) {
                    if (direction?.started == true) { reason = "Direction check expired"; break }
                    cleanExit = confirmed > 0
                    reason = when {
                        cleanExit -> "Idle session ended"
                        firstControl < 0 || !video -> "No fresh camera link"
                        latest.phase == Phase.NEUTRAL -> "Setup ended during centered controls"
                        latest.phase == Phase.RECENTER -> "Right stick did not return to center in time"
                        stick.centeredAt < 0 -> "No stick confirmation"
                        latest.phase == Phase.HOLD_TRIANGLE -> "Setup ended during the Triangle hold"
                        else -> "Setup ended without a full Triangle hold"
                    }
                    break
                }
                if (firstControl < 0) {
                    if (!video) {
                        latest = TriggerOutput(Phase.CAMERA, remainingMs = idleDeadline-now)
                        next = minOf(idleDeadline, now+Wire.PERIOD_MS)
                        pause((next-clock()).coerceAtLeast(1L))
                        continue
                    }
                    firstControl = now
                    next = now
                    idleDeadline = now + IDLE_MS
                }
                val controls = input()
                val response = reply.getAndSet(null)?.takeIf { it.shown.matches(latest) }
                val emergency = pendingStop.getAndSet(null)
                if (emergency != null) {
                    // Never run the old cycle again, even if the pilot was already between runs.
                    stopOrigin = emergency
                    checkingLink = false
                    reconnectAllowedAt = Long.MAX_VALUE
                    autoPending = false
                    direction = null
                    directionChecked = false
                    directionAttempt = 0
                    gesture = emptyList()
                    reconnectedAt = -1L
                    stopRemaining = STOP_PACKETS
                    stopId++
                    idleDeadline = Long.MAX_VALUE
                    stick.reset()
                    cycle = TriggerCycle(tuning,mode)
                    landing = false
                }
                var manualHello = false
                if (stopOrigin == null && !active && confirmed > 0 && response != null && !stopPending) {
                    when (response.choice) {
                        PilotChoice.CHECK_OR_END -> if (response.shown.phase == Phase.VERIFY_DIRECTION) {
                            if (direction?.verifying == true && controls.raw.centered()) {
                                if (!routeOk()) { reason = "Wi-Fi changed"; break }
                                direction = null
                                directionChecked = true
                                log.noteDirectionCheck()
                                idleDeadline = now + IDLE_MS
                            }
                        } else {
                            cleanExit = true
                            reason = "Session ended"
                            break
                        }
                        PilotChoice.RAPID_BLINK -> {
                            cleanExit = true
                            reason = "Rapid blinking reported after stop"
                            break
                        }
                        PilotChoice.DIRECTION -> if (checkingLink && !timed && !autoPending &&
                            now + DirectionCheck.MIN_TIME_LEFT < idleDeadline &&
                            controls.raw.centered()) {
                            directionAttempt++
                            gesture = emptyList()
                            directionChecked = false
                            direction = DirectionCheck(now)
                            idleDeadline = now + IDLE_MS
                            stick.reset()
                        }
                        PilotChoice.RECONNECT -> if (checkingLink && !timed && reconnectedAt < 0 &&
                            now >= reconnectAllowedAt && now + CENTER_MS < idleDeadline && controls.raw.centered()) {
                            manualHello = true
                        }
                        PilotChoice.NO_RAPID_BLINK -> if (checkingLink && controls.raw.centered()) {
                            // A light observation cannot restore control. Require the entire
                            // local stick and Triangle sequence again, with no extra time.
                            checkingLink = false
                            if (directionChecked) log.noteDirectionLight()
                            else if (reconnectedAt >= 0) log.noteLightCheck()
                            stick.reset()
                        }
                        PilotChoice.NEVER_SPUN, PilotChoice.STOPPED_DIRECTION -> Unit
                    }
                }
                // Optional e88pilot experiment. On the first tick at or after the
                // deadline, either send one handshake or discard the pending request.
                // No delayed callbacks, movement, takeoff, or change to motor checks.
                val due = autoPending && now >= reconnectAllowedAt
                if (due) autoPending = false
                if ((manualHello || due) && response?.choice != PilotChoice.NEVER_SPUN &&
                    !stopPending && controls.raw.centered() &&
                    direction == null && reconnectedAt < 0 && (stopOrigin != null || checkingLink)) {
                    if (!routeOk()) { reason = "Wi-Fi changed"; break }
                    stick.reset()
                    cycle = TriggerCycle(tuning,mode)
                    log.noteReconnect(now,automatic=due)
                    for (i in 1..RECONNECT_COPIES) {
                        val at = clock()
                        if (closed() || stopPending || at - now !in 0L..100L ||
                            !uiOk(at) || !videoOk(at) || !input().raw.centered()) break
                        writeHello(Wire.hello())
                        if (i == RECONNECT_COPIES) reconnectedAt = clock()
                    }
                    if (stopPending) continue
                    if (reconnectedAt < 0) { reason = "Reconnect interrupted"; break }
                    directionChecked = false
                    stableAt = reconnectedAt
                    warmPackets = 0
                }
                if (!video) {
                    stableAt = -1L
                    warmPackets = 0
                    stick.reset()
                    log.stickCenteredAt = -1L
                    cycle = TriggerCycle(tuning,mode)
                } else if (stableAt < 0) stableAt = now
                val stable = now-stableAt
                var output = when {
                    stopRemaining > 0 -> TriggerOutput(Phase.STOPPING,MotorCommand.STOP,
                        progress=(STOP_PACKETS-stopRemaining+1)/STOP_PACKETS.toFloat(),stopOrigin=stopOrigin)
                    stopOrigin != null -> TriggerOutput(Phase.CHECK_STOP,stopOrigin=stopOrigin)
                    direction != null -> direction.next(now,controls)
                    checkingLink && autoPending -> TriggerOutput(Phase.RECONNECTING)
                    checkingLink && directionChecked -> TriggerOutput(Phase.RECHECK_LINK,directionChecked=true,
                        reconnectWaitMs=(reconnectAllowedAt-now).coerceAtLeast(0))
                    checkingLink && reconnectedAt < 0 -> TriggerOutput(Phase.CHECK_LINK,
                        reconnectWaitMs = (reconnectAllowedAt - now).coerceAtLeast(0))
                    checkingLink && (stable < CENTER_MS || warmPackets < CENTER_PACKETS) ->
                        TriggerOutput(Phase.RECONNECTING)
                    checkingLink -> TriggerOutput(Phase.RECHECK_LINK)
                    !video -> TriggerOutput(Phase.WAITING, remainingMs = idleDeadline-now)
                    stable < CENTER_MS || warmPackets < CENTER_PACKETS -> TriggerOutput(Phase.NEUTRAL,
                        progress = minOf(stable/CENTER_MS.toFloat(), warmPackets/CENTER_PACKETS.toFloat()),
                        remainingMs = maxOf(CENTER_MS-stable,(CENTER_PACKETS-warmPackets)*Wire.PERIOD_MS))
                    !active && stick.centeredAt < 0 -> {
                        val gate = stick.waitPhase(now, controls)
                        when {
                            gate == null -> {
                                if (!requested) log.stickCenteredAt = stick.centeredAt
                                cycle.next(now,controls)
                            }
                            gate == Phase.CHECK_STICK && confirmed > 0 -> TriggerOutput(Phase.STANDBY)
                            else -> TriggerOutput(gate)
                        }
                    }
                    else -> cycle.next(now,controls)
                }
                if (output.phase == Phase.STOP) {
                    reason = if (timed && latest.phase == Phase.VERIFY && latest.remainingMs <= Wire.PERIOD_MS+120)
                        "Motor stop unconfirmed" else "Input interrupted"
                    break
                }
                // Check the timer and fault paths BEFORE accepting the pilot's observation.
                if ((output.phase == Phase.VERIFY || output.phase == Phase.CHECK_STOP) &&
                    response?.shown?.phase == output.phase && response.shown.stopId == stopId && !stopPending &&
                    controls.raw.centered() && (!timed || output.remainingMs > clock()-now)) {
                    if (!routeOk()) { reason = "Wi-Fi changed"; break }
                    if (active && response.choice == PilotChoice.NEVER_SPUN) {
                        log.noSpin(now)
                        active = false
                        landing = false
                        stopOrigin = null
                        cleanExit = true
                        reason = "No motor start observed"
                        break
                    }
                    if (active) confirmed++
                    checkingLink = output.phase == Phase.CHECK_STOP
                    if (checkingLink) log.confirmEmergency(now)
                    else log.confirmStationary(now)
                    stopOrigin = null
                    active = false
                    landing = false
                    activeDeadline = Long.MAX_VALUE
                    idleDeadline = now + IDLE_MS
                    stick.reset()
                    cycle = TriggerCycle(tuning,mode)
                    output = when {
                        !checkingLink -> TriggerOutput(Phase.STANDBY)
                        response.choice == PilotChoice.STOPPED_DIRECTION && !autoReconnect && !timed -> {
                            // A single explicit stationary observation can also open the
                            // right stick check. This tick must still be neutral.
                            directionAttempt++
                            gesture = emptyList()
                            direction = DirectionCheck(now)
                            direction.next(now,controls)
                        }
                        autoPending || reconnectedAt >= 0 -> TriggerOutput(Phase.RECONNECTING)
                        else -> TriggerOutput(Phase.CHECK_LINK,
                            reconnectWaitMs = (reconnectAllowedAt - now).coerceAtLeast(0))
                    }
                }
                val directionSend = output.phase == Phase.DIRECTION && output.channels != Channels()
                if (directionSend) {
                    if (!routeOk()) { reason = "Wi-Fi changed"; break }
                    val at = clock()
                    if (!uiOk(at) || !videoOk(at)) { reason = "Direction check interrupted"; break }
                }
                val takeoff = output.command == MotorCommand.TAKEOFF
                if (!active && !takeoff && stopOrigin == null && output.phase !in listOf(Phase.NEUTRAL,Phase.WAITING))
                    output = output.copy(remainingMs = idleDeadline-now)
                if (takeoff && !active) {
                    // Do not rely on the periodic route check for a new takeoff.
                    if (!routeOk()) { reason = "Wi-Fi changed"; break }
                    val finalCheck = clock()
                    if (!videoOk(finalCheck) || !uiOk(finalCheck)) {
                        reason = "Link interrupted before takeoff"
                        break
                    }
                }
                val beforeSend = clock()
                if (closed() || beforeSend-now > 100L || beforeSend >= activeDeadline ||
                    (!active && beforeSend >= idleDeadline)) { reason = "Test interrupted"; break }
                // A pilot stop arriving during input processing beats a pending launch or movement.
                if (stopPending) continue
                if (directionSend) {
                    val channels = checkNotNull(direction).recheck(beforeSend,input())
                    if (channels == null) {
                        output = TriggerOutput(Phase.VERIFY_DIRECTION,remainingMs=idleDeadline-now)
                    } else {
                        if (latest.phase != Phase.DIRECTION) {
                            log.noteDirection()
                            idleDeadline = beforeSend + IDLE_MS
                        }
                        output = output.copy(channels=channels,remainingMs=idleDeadline-beforeSend)
                    }
                    if (stopPending || closed()) continue
                }
                if (takeoff && !active) {
                    // A send can fail after transmission. Always attempt a stop on error.
                    requested = true
                    active = true
                    elapsedFrom = now
                    if (timed) activeDeadline = now + MAX_TIMED_CYCLE_MS
                }
                val round = if (active) confirmed+1 else confirmed
                write(output.packet())
                if (output.phase == Phase.DIRECTION) gesture = gesture + output.channels
                if (output.command == MotorCommand.STOP) {
                    if (stopRemaining == STOP_PACKETS) log.noteEmergency(checkNotNull(stopOrigin))
                    stopRemaining--
                    if (stopRemaining == 0) {
                        reconnectAllowedAt = clock() + RECONNECT_DELAY
                        autoPending = autoReconnect
                    }
                    stopSends++
                }
                if (output.phase == Phase.VERIFY_DIRECTION) log.endGesture()
                if (video && warmPackets < CENTER_PACKETS) warmPackets++
                if (takeoff) takeoffSends++
                if (output.command == MotorCommand.LAND && output.landAttempt != latest.landAttempt) {
                    landing = true
                    elapsedFrom = now
                    log.noteLandingRequest(output.landAttempt,output.landCause)
                }
                latest = output.copy(round = round, stopId = stopId, directionAttempt = directionAttempt,
                    handshakeSent = reconnectedAt >= 0, autoPending = autoPending,
                    gesture = gesture, lastGesture = if (gesture.isNotEmpty()) log.lastGesture else "",
                    elapsedMs = if (active) now-elapsedFrom else 0L)
                sent++
                next = maxOf(next + Wire.PERIOD_MS, clock()+15L)
                next = minOf(next, if (active) activeDeadline else idleDeadline)
                pause((next-clock()).coerceAtLeast(1L))
            }
        } finally {
            // Only deliberate exits from confirmed idle or idle expiry can omit the cut.
            // Any cancellation, failure or unconfirmed landing ends the whole connection.
            if (requested && (!cleanExit || active || direction?.started == true || closed() || stopPending || stopOrigin != null)) {
                stopAttempted = true
                val cut = TriggerOutput(Phase.STOP,MotorCommand.STOP,round=if (active) confirmed+1 else confirmed)
                latest = cut
                val bytes = cut.packet()
                repeat(STOP_PACKETS) { i ->
                    if (i > 0) try { pause(Wire.PERIOD_MS) } catch (_: InterruptedException) { }
                    try { write(bytes); stopSends++; terminalStopSends++; sent++ } catch (_: Exception) { }
                }
            }
            if (reason.isEmpty()) reason = if (requested) "Test interrupted" else "Setup cancelled"
            latest = TriggerOutput(Phase.DONE)
        }
    }
}

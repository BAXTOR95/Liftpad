package io.baxtor.liftpad

/** Only used by the explicitly enabled, propellers-off test. Its clock and output sink can
 * be replaced by a simulated link. No acknowledgment or motor state is provided by the drone. */
internal class TriggerSession(private val cycle: TriggerCycle) {
    // Approximate the startup seen in the labeled capture. Delays are an experiment,
    // never a substitute for the camera, neutral-input and fresh R2 requirements.
    companion object {
        const val CAMERA_MS = 7060L
        const val CENTER_MS = 5000L
        const val PRESTART_MS = CAMERA_MS + 30_000L
    }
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
    @Volatile var reason = ""
        private set

    fun run(
        clock: () -> Long, pause: (Long) -> Unit, closed: () -> Boolean,
        routeOk: () -> Boolean, videoOk: (Long) -> Boolean, uiOk: (Long) -> Boolean,
        input: () -> Sample, write: (ByteArray) -> Unit
    ) {
        check(sent == 0 && latest.phase == Phase.WAITING)
        val start = clock()
        val idleDeadline = start + PRESTART_MS
        val absoluteDeadline = idleDeadline + 10_000L
        var next = start
        var check = start
        val lights = LedCheck()
        var firstControl = -1L
        try {
            while (!closed()) {
                val now = clock()
                if (now < start || now - next > 120L) { reason = "Timing gap"; break }
                if (now >= absoluteDeadline || (!requested && now >= idleDeadline)) {
                    reason = when {
                        firstControl < 0 -> "No fresh camera link"
                        lights.markedAt < 0 -> "LED check timed out"
                        else -> "Time limit reached"
                    }
                    break
                }
                if (!uiOk(now)) { reason = "Controller or app unavailable"; break }
                if (now >= check) {
                    if (!routeOk()) { reason = "Wi-Fi changed"; break }
                    check = now + 360L
                }
                val video = videoOk(now)
                if (requested && !video) { reason = "Camera link stalled"; break }
                val controls = input()
                if (firstControl < 0) {
                    val remaining = CAMERA_MS - (now - start)
                    if (remaining > 0L || !video) {
                        latest = if (remaining > 0L) TriggerOutput(Phase.CAMERA,
                            progress = (now-start)/CAMERA_MS.toFloat(), remainingMs = remaining)
                        else TriggerOutput(Phase.WAITING)
                        val wait = if (remaining > 0) minOf(Wire.PERIOD_MS,remaining) else Wire.PERIOD_MS
                        next = minOf(idleDeadline,now+wait)
                        pause((next-clock()).coerceAtLeast(1L))
                        continue
                    }
                    firstControl = now
                    next = now
                }
                val elapsed = now - firstControl
                val output = when {
                    elapsed < CENTER_MS || sent < 125 -> TriggerOutput(Phase.NEUTRAL,
                        progress = minOf(elapsed/CENTER_MS.toFloat(),sent/125f),
                        remainingMs = maxOf(CENTER_MS-elapsed,(125L-sent)*Wire.PERIOD_MS))
                    !requested && !video -> {
                        lights.reset()
                        log.ledMarkedAt = -1L
                        cycle.next(now,controls,false)
                    }
                    !requested && lights.markedAt < 0L -> {
                        val wait = lights.waitPhase(now, controls)
                        if (wait != null) TriggerOutput(wait, remainingMs = idleDeadline-now)
                        else {
                            log.ledMarkedAt = lights.markedAt
                            cycle.next(now,controls,true)
                        }
                    }
                    else -> cycle.next(now,controls,video)
                }
                if (output.command == MotorCommand.STOP) {
                    reason = if (landing) "Cycle complete" else "Input interrupted"
                    break
                }
                val beforeSend = clock()
                if (closed() || beforeSend - now > 100L || beforeSend >= absoluteDeadline ||
                    (!requested && beforeSend >= idleDeadline)) { reason = "Test interrupted"; break }
                // Set before the send, so a send that throws still causes a stop attempt.
                if (output.command == MotorCommand.TAKEOFF) requested = true
                write(output.packet())
                if (output.command == MotorCommand.TAKEOFF) takeoffSends++
                if (output.command == MotorCommand.LAND && !landing) {
                    landing = true
                    log.landCause = output.landCause
                }
                latest = output
                sent++
                next = maxOf(next + Wire.PERIOD_MS, clock()+15L)
                next = minOf(next, if (requested) absoluteDeadline else idleDeadline)
                pause((next-clock()).coerceAtLeast(1L))
            }
        } finally {
            // The bench run is strictly one-shot. No reconnect, no retry of takeoff,
            // and never send neutral, takeoff or landing after the first motor stop.
            if (requested) {
                val cut = TriggerOutput(Phase.STOP,MotorCommand.STOP)
                latest = cut
                val bytes = cut.packet()
                repeat(24) { i ->
                    if (i > 0) try { pause(Wire.PERIOD_MS) } catch (_: InterruptedException) { }
                    try { write(bytes); stopSends++; sent++ } catch (_: Exception) { }
                }
            }
            if (reason.isEmpty()) reason = "Test ended"
            latest = TriggerOutput(Phase.DONE)
        }
    }
}

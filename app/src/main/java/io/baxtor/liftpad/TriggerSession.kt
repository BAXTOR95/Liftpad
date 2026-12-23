package io.baxtor.liftpad

/** Only used by the explicitly enabled, propellers-off test. Its clock and output sink can
 * be replaced by a simulated link. No acknowledgment or motor state is provided by the drone. */
internal class TriggerSession(private val cycle: TriggerCycle) {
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
        var next = start
        var check = start
        var neutralSeen = false
        try {
            while (!closed()) {
                val now = clock()
                if (now < start || now - next > 120L) { reason = "Timing gap"; break }
                if (now - start >= 30_000L || (!requested && now - start >= 20_000L)) {
                    reason = "Time limit reached"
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
                if (controls.lastEvent in start..now && controls.raw.centered()) neutralSeen = true
                val ready = video && now-start >= 1200L
                val output = if (ready && !neutralSeen) TriggerOutput(Phase.CENTER)
                    else cycle.next(now,controls,ready)
                if (output.command == MotorCommand.STOP) {
                    reason = if (landing) "Cycle complete" else "Input interrupted"
                    break
                }
                if (closed() || clock() - now > 100L) { reason = "Test interrupted"; break }
                // Set before the send, so a send that throws still causes a stop attempt.
                if (output.command == MotorCommand.TAKEOFF) requested = true
                write(output.packet())
                if (output.command == MotorCommand.TAKEOFF) takeoffSends++
                if (output.command == MotorCommand.LAND) landing = true
                latest = output
                sent++
                next = maxOf(next + Wire.PERIOD_MS, clock()+15L)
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

package io.baxtor.liftpad

import kotlin.math.abs

/** Local input only. The app cannot sense the drone's light. Require center, a fresh
 * right stick movement and a fresh release. Keep sending neutral throughout. */
internal class StickCheck {
    private var prompted = -1L
    private var moved = -1L
    private var atRest = false
    var centeredAt = -1L
        private set

    fun reset() {
        prompted = -1L
        moved = -1L
        atRest = false
        centeredAt = -1L
    }

    /** Null allows evaluation of a separate fresh Triangle press. */
    fun waitPhase(now: Long, sample: Sample): Phase? {
        if (centeredAt >= 0L) return null
        if (prompted < 0L) prompted = now
        val pad = sample.raw
        val fresh = sample.lastEvent > prompted && now - sample.lastEvent in 0L..160L
        if (pad.triangleAt >= 0 || pad.crossHeld || pad.r2 !in 0f..0.05f || pad.l2 !in 0f..0.05f ||
            abs(pad.leftX) !in 0f..<0.1f || abs(pad.leftY) !in 0f..<0.1f) {
            moved = -1L
            atRest = false
            prompted = now
            return Phase.CHECK_STICK
        }
        if (pad.centered()) atRest = true
        if (atRest && moved < 0L && fresh &&
            (abs(pad.rightX) in 0.45f..1f || abs(pad.rightY) in 0.45f..1f)) {
            moved = sample.lastEvent
        }
        if (moved < 0L) return Phase.CHECK_STICK
        if (fresh && sample.lastEvent > moved && pad.centered()) {
            centeredAt = now
            return null
        }
        return Phase.RECENTER
    }
}

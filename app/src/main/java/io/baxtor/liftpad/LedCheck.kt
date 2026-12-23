package io.baxtor.liftpad

import kotlin.math.abs

/** Human observation only. The video feed carries no verified LED status.
 * A stick movement and release here never leave the phone as stick commands. */
internal class LedCheck {
    private var prompted = -1L
    private var moved = -1L
    var markedAt = -1L
        private set

    fun reset() {
        prompted = -1L
        moved = -1L
        markedAt = -1L
    }

    /** Null allows evaluation of a separate fresh R2 gesture. */
    fun waitPhase(now: Long, sample: Sample): Phase? {
        if (markedAt >= 0L) return null
        if (prompted < 0L) prompted = now
        val pad = sample.raw
        val fresh = sample.lastEvent > prompted && now - sample.lastEvent in 0L..160L
        if (pad.r2 !in 0f..0.05f || pad.l2 !in 0f..0.05f) {
            moved = -1L
            prompted = now
            return Phase.LED
        }
        if (moved < 0L && fresh && listOf(pad.leftX,pad.leftY,pad.rightX,pad.rightY)
                .any { abs(it) in 0.45f..1f }) {
            moved = sample.lastEvent
        }
        if (moved < 0L) return Phase.LED
        if (fresh && sample.lastEvent > moved && pad.centered()) {
            markedAt = now
            return null
        }
        return Phase.RECENTER
    }
}

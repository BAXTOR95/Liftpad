package io.baxtor.liftpad

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * A single, pilot-controlled bench observation after an emergency stop.
 * The two recorded movements varied A and C. Their physical effects are unknown.
 * Never replay a recording, infer a motor state or generate movement from a timer.
 */
internal class DirectionCheck(opened: Long) {
    companion object {
        const val MIN_TIME_LEFT = 10_000L
        const val LIMIT = 12
        const val MAX_FRAMES = 22
    }

    private var held = -1L
    private var lastPress = opened
    private var first = -1L
    private var frames = 0
    val started get() = frames > 0
    var verifying = false
        private set

    private fun heldAt(now: Long, s: Sample): Boolean {
        val p = s.raw
        return held >= 0 && s.downAt == held && now-held in 0L..1999L &&
            p.copy(leftX=0f,leftY=0f).centered() && p.crossAt < held &&
            p.leftX in -1f..1f && p.leftY in -1f..1f &&
            (first < 0 || now-first < MAX_FRAMES*Wire.PERIOD_MS)
    }

    // Re-read after the network check. A release, change of direction or stale
    // sample during that check must never send the earlier deflection.
    fun recheck(now: Long, s: Sample): Channels? {
        fun axis(v: Float) = 128 + if (abs(v) <= .2f) 0 else (v*LIMIT).roundToInt()
        if (!verifying && heldAt(now,s) && s.lastEvent > held && now-s.lastEvent in 0L..399L) {
            val channels = Channels(a=axis(s.raw.leftX),c=axis(-s.raw.leftY))
            if (channels != Channels()) return channels
        }
        verifying = true
        return null
    }

    fun next(now: Long, s: Sample): TriggerOutput {
        fun neutral(): TriggerOutput {
            held = -1
            if (frames > 0) verifying = true
            return TriggerOutput(if (verifying) Phase.VERIFY_DIRECTION else Phase.WAIT_DIRECTION)
        }
        if (verifying) return neutral()
        val p = s.raw
        if (s.downAt > lastPress) {
            lastPress = s.downAt
            // The sender must see L1 at center before a later deflection.
            if (frames > 0 || now-s.downAt !in 0L..150L || !p.centered()) return neutral()
            held = s.downAt
        }
        if (!heldAt(now,s) || frames >= MAX_FRAMES) return neutral()
        if (maxOf(abs(p.leftX),abs(p.leftY)) <= .2f) {
            if (frames > 0) return neutral()
            return TriggerOutput(Phase.WAIT_DIRECTION,directionReady=true)
        }
        if (s.lastEvent <= held || now-s.lastEvent !in 0L..399L) return neutral()
        val channels = recheck(now,s) ?: return neutral()
        if (first < 0) first = now
        frames++
        return TriggerOutput(Phase.DIRECTION, channels=channels)
    }
}

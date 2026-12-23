package io.baxtor.liftpad

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * One explicit right-stick gesture after the pilot has seen all four motors stop.
 * Only the recovery screen can reach this class. Never synthesize a deflection.
 */
internal class DirectionCheck(private val opened: Long) {
    companion object {
        const val MIN_TIME_LEFT = 3000L
        const val MAX_FRAMES = 22
        const val A_LIMIT = 42
        // C may be throttle on this firmware. Do not send full throttle to test a theory.
        const val C_LIMIT = 12
        private const val FRESH_MS = 160L
    }

    private var centeredAt = -1L
    private var first = -1L
    private var frames = 0
    val started get() = frames > 0
    var verifying = false
        private set

    private fun valid(s: Sample): Boolean {
        val p = s.raw
        return p.copy(rightX=0f,rightY=0f).centered() &&
            p.rightX in -1f..1f && p.rightY in -1f..1f
    }

    private fun movement(now: Long, s: Sample): Channels? {
        if (verifying || centeredAt < 0 || !valid(s) || s.lastEvent <= centeredAt ||
            maxOf(s.raw.crossAt,s.conflictAt) > centeredAt ||
            now-s.lastEvent !in 0L..FRESH_MS || (started && now-first >= MAX_FRAMES*Wire.PERIOD_MS))
            return null
        val p = s.raw
        val magnitude = maxOf(abs(p.rightX),abs(p.rightY))
        if (magnitude < (if (started) .10f else .20f)) return null
        fun axis(v: Float, limit: Int) = if (abs(v) < .10f) 128 else 128 + (v*limit).roundToInt()
        return Channels(a=axis(p.rightX,A_LIMIT),c=axis(-p.rightY,C_LIMIT))
    }

    // A release or conflicting input during the route check wins over the old sample.
    fun recheck(now: Long, s: Sample): Channels? {
        if (!started) return null
        val current = movement(now,s)
        if (current == null) verifying = true
        return current
    }

    fun next(now: Long, s: Sample): TriggerOutput {
        if (!started) {
            if (!valid(s)) centeredAt = -1L
            else if (s.raw.centered()) centeredAt = maxOf(now,opened)
        }
        val channels = if (frames < MAX_FRAMES) movement(now,s) else null
        if (channels == null) {
            if (started) verifying = true
            if (verifying) return TriggerOutput(Phase.VERIFY_DIRECTION)
            return TriggerOutput(Phase.WAIT_DIRECTION,directionReady=centeredAt >= 0)
        }
        if (!started) first = now
        frames++
        return TriggerOutput(Phase.DIRECTION,channels=channels)
    }
}

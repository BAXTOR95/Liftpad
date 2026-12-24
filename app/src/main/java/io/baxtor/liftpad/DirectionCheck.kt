package io.baxtor.liftpad

import kotlin.math.abs
import kotlin.math.roundToInt

/** Display coordinates only. No packet encoder, command or live session references. */
internal data class PreviewPoint(val a: Int, val c: Int)

internal class DirectionCheck(private val opened: Long) {
    companion object {
        const val MAX_FRAMES = 40
        const val A_LIMIT = 42
        const val C_LIMIT = 127
        private const val FRESH_MS = 160L
    }

    private var centeredAt = -1L
    private var first = -1L
    private var frames = 0
    val started get() = frames > 0
    private var finished = false

    private fun valid(s: Sample): Boolean {
        val p = s.raw
        return p.copy(rightX=0f,rightY=0f).centered() &&
            p.rightX in -1f..1f && p.rightY in -1f..1f
    }

    private fun movement(now: Long, s: Sample): PreviewPoint? {
        if (finished || centeredAt < 0 || !valid(s) || s.lastEvent <= centeredAt ||
            maxOf(s.raw.crossAt,s.conflictAt) > centeredAt ||
            now-s.lastEvent !in 0L..FRESH_MS || (started && now-first >= MAX_FRAMES*Wire.PERIOD_MS))
            return null
        val p = s.raw
        val magnitude = maxOf(abs(p.rightX),abs(p.rightY))
        if (magnitude < (if (started) .10f else .20f)) return null
        // During a circle one component can be small while the other is
        // near its limit. Preserve these components outside the drift band.
        fun axis(v: Float, limit: Int) = if (abs(v) < .04f) 128 else 128 + (v*limit).roundToInt()
        return PreviewPoint(a=axis(p.rightX,A_LIMIT),c=axis(-p.rightY,C_LIMIT))
    }

    fun next(now: Long, s: Sample): PreviewPoint? {
        if (!started) {
            if (!valid(s)) centeredAt = -1L
            else if (s.raw.centered()) centeredAt = maxOf(now,opened)
        }
        val point = if (frames < MAX_FRAMES) movement(now,s) else null
        if (point == null) {
            if (started) finished = true
            return null
        }
        if (!started) first = now
        frames++
        return point
    }
}

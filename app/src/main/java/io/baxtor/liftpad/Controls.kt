package io.baxtor.liftpad

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign

/** Android axes. Stick Y is negative when pushed forward. */
data class Pad(
    val leftX: Float = 0f, val leftY: Float = 0f,
    val rightX: Float = 0f, val rightY: Float = 0f,
    val l2: Float = 0f, val r2: Float = 0f,
    // Uptime of the original key down. Axis updates never refresh button edges.
    val triangleAt: Long = -1L, val crossAt: Long = -1L, val crossHeld: Boolean = false
) {
    fun centered() = axesCentered() && triangleAt < 0 && !crossHeld
    fun axesCentered() = listOf(leftX, leftY, rightX, rightY).all { abs(it) < .10f } &&
        l2 in 0f..0.05f && r2 in 0f..0.05f
}

data class Tuning(
    val strafe: Int = 30, val forward: Int = 30, val turn: Int = 30, val lift: Int = 30,
    val dead: Int = 10, val swapVertical: Boolean = false
)

/** Signs refer to the pilot's desired motion in body coordinates. */
data class Motion(val strafe: Float = 0f, val forward: Float = 0f, val turn: Float = 0f, val lift: Float = 0f) {
    fun values() = listOf(strafe, forward, turn, lift)
    fun encode(swapVertical: Boolean, limit: Int = 127): Channels {
        fun byteFor(x: Float, ceiling: Int): Int {
            val maxDelta = minOf(ceiling, limit.coerceIn(0, 127))
            val delta = (x.coerceIn(-1f, 1f) * 127).roundToInt().coerceIn(-maxDelta, maxDelta)
            return 128 + delta
        }
        // Ordered test: A right X, B left vertical, C right vertical, D left X.
        // Historical labels for B and C conflict, so defer physical assignment.
        return Channels(
            byteFor(strafe, 42), byteFor(if (swapVertical) forward else lift, 42),
            byteFor(if (swapVertical) lift else forward, 127), byteFor(turn, 127)
        )
    }
}

object Mixer {
    private fun axis(value: Float, dead: Float, rate: Int): Float {
        if (!value.isFinite() || abs(value) <= dead || rate <= 0) return 0f
        val scaled = ((abs(value) - dead) / (1f - dead)).coerceIn(0f, 1f)
        val curve = scaled * (.75f + .25f * scaled * scaled)
        return sign(value) * curve * rate.coerceIn(0, 100) / 100f
    }

    fun map(pad: Pad, tuning: Tuning): Motion {
        val dead = tuning.dead.coerceIn(0, 30) / 100f
        return Motion(
            axis(pad.leftX, dead, tuning.strafe),
            axis(-pad.leftY, dead, tuning.forward),
            axis(pad.rightX, dead, tuning.turn),
            axis(pad.r2.coerceIn(0f, 1f) - pad.l2.coerceIn(0f, 1f), .04f, tuning.lift)
        )
    }
}

data class Channels(val a: Int = 128, val b: Int = 128, val c: Int = 128, val d: Int = 128) {
    init { require(listOf(a, b, c, d).all { it in 0..255 }) }
}

object Wire {
    const val HOST = "192.168.28.1"
    const val DEST = 7080
    const val HELLO_PORT = 7070
    const val DATA_PORT = 7060
    const val PERIOD_MS = 40L
    fun hello() = byteArrayOf(0xcc.toByte(), 0x5a, 1, 0x82.toByte(), 2, 0x36, 0xb7.toByte())
    // Candidate from six standalone requests on the camera socket. No lens ID or acknowledgement.
    fun switchCamera() = byteArrayOf(0xcc.toByte(), 0x5a, 1, 0x82.toByte(), 2, 0x38, 0xb9.toByte())
    // The original bench mode can only produce ordinary stick messages.
    fun frame(ch: Channels): ByteArray = byteArrayOf(
        0xcc.toByte(), 0x5a, 1, 0x83.toByte(), 9, 0x66,
        ch.a.toByte(), ch.b.toByte(), ch.c.toByte(), ch.d.toByte(),
        0, (ch.a xor ch.b xor ch.c xor ch.d).toByte(), 0x99.toByte(), 0x74
    )

    fun valid(p: ByteArray): Boolean {
        if (p.size != 14) return false
        val template = frame(Channels())
        if ((0..5).any { template[it] != p[it] } || p[12] != template[12] || p[13] != template[13]) return false
        return (6..11).fold(0) { acc, i -> acc xor p[i].toInt() } == 0
    }
}

data class Sample(val raw: Pad = Pad(), val lastEvent: Long = -1, val downAt: Long = -1, val conflictAt: Long = -1)

/** A press starts from center. Timeout, stale input or loss of focus latches back
 * to neutral until a new press. All times use Android's uptime clock. */
class BenchGate(private val tuning: Tuning, private val allowAxes: Boolean) {
    enum class Mode { NEUTRAL, READY, HELD, RESET }
    var mode = if (allowAxes) Mode.READY else Mode.NEUTRAL
        private set
    private var lastPress = -1L

    fun next(s: Sample, now: Long): Channels {
        if (!allowAxes) return Channels()
        if (s.downAt < 0) {
            mode = Mode.READY
            return Channels()
        }
        if (s.downAt > lastPress) {
            lastPress = s.downAt
            mode = if (s.raw.centered() && now - s.downAt in 0L..150L) Mode.HELD else Mode.RESET
        }
        if (now - s.downAt !in 0L..1999L || now - s.lastEvent !in 0L..399L) mode = Mode.RESET
        if (mode != Mode.HELD) return Channels()
        return Mixer.map(s.raw, tuning).encode(tuning.swapVertical, limit = 12)
    }
}

package io.baxtor.liftpad

import java.io.ByteArrayOutputStream

/** Experimental receiver for a four-byte JPEG fragment header. Ignore packets
 * outside the expected sequence and never cache more than a single partial frame. */
class Camera {
    private val bytes = ByteArrayOutputStream(64 * 1024)
    private var frame = -1
    private var expected = 1
    private var firstAt = 0L
    private fun clear() {
        bytes.reset()
        frame = -1
        expected = 1
    }

    fun accept(packet: ByteArray, size: Int, now: Long): ByteArray? {
        if (size !in 5..packet.size || packet[3].toInt() != 12) return null
        val id = packet[0].toInt() and 255
        val end = packet[1].toInt()
        val seq = packet[2].toInt() and 255
        if (seq == 1) {
            clear()
            if (size < 6 || packet[4] != 0xff.toByte() || packet[5] != 0xd8.toByte()) return null
            frame = id
            firstAt = now
        }
        if (id != frame) return null
        if (seq != expected || end !in 0..1 || now - firstAt !in 0L..350L || bytes.size() + size - 4 > 524288) {
            clear()
            return null
        }
        bytes.write(packet, 4, size - 4)
        expected++
        if (end == 0) return null
        val jpeg = bytes.toByteArray()
        clear()
        return jpeg.takeIf {
            it.size > 4 && it[it.size - 2] == 0xff.toByte() && it.last() == 0xd9.toByte()
        }
    }
}

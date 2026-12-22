package io.baxtor.liftpad

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream

/** Ordered JPEG fragments with four header bytes. Bench mode keeps the original strict parser.
 * Camera check can infer a different type byte and 0-based numbering from a JPEG start. */
class Camera(private val diagnostic: Boolean = false) {
    private val bytes = ByteArrayOutputStream(64 * 1024)
    private var frame = -1
    private var type = 12
    private var expected = 1
    private var firstAt = 0L
    private fun clear() {
        bytes.reset()
        frame = -1
        expected = 1
    }

    fun accept(packet: ByteArray, size: Int, now: Long): ByteArray? {
        if (size !in 5..packet.size || (!diagnostic && packet[3].toInt() != 12)) return null
        val id = packet[0].toInt() and 255
        val end = packet[1].toInt()
        val seq = packet[2].toInt() and 255
        val tag = packet[3].toInt()
        val starts = size >= 6 && packet[4] == 0xff.toByte() && packet[5] == 0xd8.toByte()
        if ((!diagnostic && seq == 1) || (diagnostic && starts && seq in 0..1)) {
            clear()
            if (!starts) return null
            frame = id
            type = tag
            expected = seq
            firstAt = now
        }
        if (id != frame) return null
        if (tag != type || seq != expected || end !in 0..1 || now - firstAt !in 0L..350L ||
            bytes.size() + size - 4 > 524288) {
            clear()
            return null
        }
        bytes.write(packet, 4, size - 4)
        expected++
        if (end == 0) return null
        val jpeg = bytes.toByteArray()
        clear()
        if (diagnostic) {
            for (i in jpeg.size - 2 downTo maxOf(3, jpeg.size - 66)) {
                if (jpeg[i] == 0xff.toByte() && jpeg[i+1] == 0xd9.toByte()) return jpeg.copyOf(i+2)
            }
            return null
        }
        return jpeg.takeIf {
            it.size > 4 && it[it.size - 2] == 0xff.toByte() && it.last() == 0xd9.toByte()
        }
    }
}

internal fun decodePreview(jpg: ByteArray): Bitmap? {
    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(jpg, 0, jpg.size, o)
    if (o.outWidth !in 1..4096 || o.outHeight !in 1..3072 || o.outMimeType != "image/jpeg") return null
    o.inJustDecodeBounds = false
    o.inSampleSize = 1
    while (o.outWidth / o.inSampleSize > 1280 || o.outHeight / o.inSampleSize > 720) o.inSampleSize *= 2
    return BitmapFactory.decodeByteArray(jpg, 0, jpg.size, o)
}

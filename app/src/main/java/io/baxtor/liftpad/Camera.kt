package io.baxtor.liftpad

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream

/** WiFiUFO sends a four-byte header (frame, final, fragment, type). The captured 0x04
 * stream sometimes interleaves fragments from several numbered images. Keep each independent.
 * Missing or late data can only invalidate its own frame. The 0x0c profile remains supported. */
class Camera(private val diagnostic: Boolean = false) {
    private class Partial(val tag: Int, var expected: Int, val firstAt: Long) {
        val bytes = ByteArrayOutputStream(16 * 1024)
    }
    private val pending = LinkedHashMap<Int, Partial>()

    fun accept(packet: ByteArray, size: Int, now: Long): ByteArray? {
        if (size !in 5..packet.size) return null
        val id = packet[0].toInt() and 255
        val end = packet[1].toInt()
        val seq = packet[2].toInt() and 255
        val tag = packet[3].toInt() and 255
        if (!diagnostic && tag != 4 && tag != 12) return null
        val start = size >= 6 && packet[4] == 0xff.toByte() && packet[5] == 0xd8.toByte()
        if (start && (seq == 1 || (diagnostic && seq == 0))) {
            pending.remove(id)
            if (pending.size >= 4) pending.remove(pending.keys.first())
            pending[id] = Partial(tag, seq, now)
        }
        val frame = pending[id] ?: return null
        if (tag != frame.tag || seq != frame.expected || end !in 0..1 ||
            now - frame.firstAt !in 0L..350L || frame.bytes.size() + size - 4 > 524288) {
            pending.remove(id)
            return null
        }
        frame.bytes.write(packet, 4, size - 4)
        frame.expected++
        if (end == 0) return null
        pending.remove(id)
        val jpeg = frame.bytes.toByteArray()
        val last = jpeg.size - 2
        val min = maxOf(3, if (diagnostic) last - 64 else last)
        for (i in last downTo min) {
            if (jpeg[i] == 0xff.toByte() && jpeg[i+1] == 0xd9.toByte()) {
                return if (i == last) jpeg else jpeg.copyOf(i+2)
            }
        }
        return null
    }
}

/** Bound decoder work while allowing consecutive frames from the same network burst. */
internal class DecodeBudget {
    private var since = -1L
    private var attempts = 0
    fun allow(nowMs: Long): Boolean {
        if (since < 0L || nowMs - since >= 1000L) {
            since = nowMs
            attempts = 0
        }
        if (attempts >= 30) return false
        attempts++
        return true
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

/** Some otherwise complete images have one inconsistent byte in a repeated JPEG header.
 * Learn the header from two matching successful decodes. Retry a failed decode (or one
 * anomalous odd dimension) only on a single header difference. Never change scan data,
 * original datagrams, or the diagnostic ZIP. State is private to one viewing session. */
internal class PreviewDecoder {
    private var previous: ByteArray? = null
    private var confirmed: ByteArray? = null

    private fun headerLength(jpg: ByteArray): Int {
        fun u(i: Int) = jpg[i].toInt() and 255
        var pos = 2
        val limit = minOf(4096, jpg.size)
        while (pos + 4 <= limit && u(pos) == 255) {
            val marker = u(pos + 1)
            val length = u(pos+2) * 256 + u(pos+3)
            if (length < 2 || pos + 2 + length > limit) break
            pos += 2 + length
            if (marker == 0xda) return pos
        }
        return 0
    }

    fun decode(jpg: ByteArray): Bitmap? {
        val direct = decodePreview(jpg)
        val n = headerLength(jpg)
        if (n == 0) return direct
        if (direct?.width == 640 && direct.height == 480) {
            val header = jpg.copyOf(n)
            if (header.contentEquals(previous)) confirmed = header
            previous = header
            return direct
        }
        val known = confirmed ?: return direct
        if (known.size != n || (direct != null && direct.width % 2 == 0 && direct.height % 2 == 0)) return direct
        var changed = -1
        for (i in known.indices) {
            if (jpg[i] == known[i]) continue
            if (changed != -1) return direct
            changed = i
        }
        if (changed < 0) return direct
        val retry = jpg.copyOf()
        retry[changed] = known[changed]
        return decodePreview(retry) ?: direct
    }
}

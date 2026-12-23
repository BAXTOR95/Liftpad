package io.baxtor.liftpad

import java.io.DataInputStream
import java.io.InputStream
import java.util.Locale

/** Read only the classic raw IPv4 PCAP layout used by the original PCAPdroid recordings.
 * Keep counts and relative times. There is no playback, command binding or packet export. */
internal object ControlRecording {
    private const val MAX_BYTES = 16 * 1024 * 1024
    private const val MAX_RECORDS = 100_000

    private class Counts {
        var valid = 0
        var rejected = 0
        var first = -1L
        val flags = IntArray(256)
        val times = LongArray(256)
        val min = IntArray(4) { 255 }
        val max = IntArray(4)

        fun add(at: Long, frame: ByteArray) {
            if (!Wire.valid(frame)) { rejected++; return }
            if (first < 0L) first = at
            valid++
            val action = frame[10].toInt() and 255
            if (flags[action]++ == 0) times[action] = at - first
            for (i in 0..3) {
                val value = frame[i+6].toInt() and 255
                min[i] = minOf(min[i],value)
                max[i] = maxOf(max[i],value)
            }
        }

        fun report(): String = buildString {
            if (valid == 0) {
                append("No valid Liftpad controls found. Check for a 14 byte RCFPVPro recording.")
                if (rejected > 0) append(" Skipped $rejected frames.")
                return@buildString
            }
            append("$valid valid controls   ·   $rejected skipped\n")
            append("First appearance from the first valid control\n")
            val seen = flags.indices.filter { flags[it] > 0 }.sortedBy { times[it] }
            for (code in seen.take(16)) {
                val label = when (code) {
                    0 -> "Axes only"
                    1 -> "Takeoff"
                    2 -> "Land"
                    3 -> "Overlap"
                    4 -> "Emergency stop"
                    else -> "Unmapped"
                }
                append(String.format(Locale.US,"\n%02X   %s   ×%d   ·   %.2f s",code,label,flags[code],times[code]/1e6))
            }
            if (seen.size > 16) append("\nMore codes omitted.")
            append("\n\nChannel ranges\n")
            append((0..3).joinToString("   ") { "${'A'+it} ${min[it]}–${max[it]}" })
            append("\n\n")
            append(if (seen.any { it > 4 }) "Unmapped bytes need a labeled recording to identify their purpose."
                else "No new action bytes found.")
            append(" Packet counts cannot verify motor response.")
        }
    }

    fun inspect(source: InputStream): String {
        val input = DataInputStream(source.buffered())
        val packet = ByteArray(65535)
        fun u(i: Int) = packet[i].toInt() and 255
        fun word(i: Int) = u(i) * 256 + u(i+1)
        fun little(i: Int) = (0..3).sumOf { u(i+it).toLong() shl (it*8) }
        input.readFully(packet,0,24)
        require(little(0)==0xa1b2c3d4L && little(4)==0x00040002L && little(20)==101L)
        val counts = Counts()
        var bytes = 24
        var records = 0
        while (true) {
            val first = input.read()
            if (first == -1) break
            packet[0] = first.toByte()
            input.readFully(packet,1,15)
            val length = little(8)
            require(length <= packet.size && length <= little(12) && little(4) < 1_000_000L)
            val size = length.toInt()
            bytes += 16 + size
            require(++records <= MAX_RECORDS && bytes <= MAX_BYTES)
            val at = little(0)*1_000_000 + little(4)
            input.readFully(packet,0,size)
            if (size < 28 || u(0) shr 4 != 4 || u(9) != 17 || word(6) and 0x3fff != 0) continue
            if (word(16) != 0xc0a8 || word(18) != 0x1c01) continue // 192.168.28.1
            val h = (u(0) and 15) * 4
            if (h < 20 || h+8 > size || word(h) != Wire.DATA_PORT || word(h+2) != Wire.DEST) continue
            if (size != h+8+14 || word(2) != size || word(h+4) != size-h) {
                counts.rejected++
                continue
            }
            counts.add(at,packet.copyOfRange(h+8,size))
        }
        return counts.report()
    }
}

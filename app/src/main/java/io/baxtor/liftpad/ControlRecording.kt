package io.baxtor.liftpad

import java.io.DataInputStream
import java.io.InputStream
import java.util.Locale

/** Read only the classic raw IPv4 PCAP layout used by the original PCAPdroid recordings.
 * Keep counts and relative times. There is no playback, command binding or packet export. */
internal object ControlRecording {
    private const val MAX_BYTES = 16 * 1024 * 1024
    private const val MAX_RECORDS = 100_000

    // A short, isolated stick recording can identify the changing channel.
    // Require two clean sweeps of opposite sign, separated and surrounded by rest.
    // Never infer which physical stick the pilot touched or change Tune from a file.
    private class AxisCheck {
        private var stage = 0
        private var samples = 0
        private var axis = -1
        private var sign = 0
        private var last = -1L
        private var mixed = false

        fun add(at: Long, frame: ByteArray) {
            if (last >= 0 && at-last !in 1L..200_000L) mixed = true
            last = at
            if (frame[10].toInt() != 0) mixed = true
            if (mixed) return
            var moving = -1
            var delta = 0
            for (i in 0..3) {
                val d = (frame[6+i].toInt() and 255)-128
                if (kotlin.math.abs(d) <= 10) continue
                if (moving >= 0 || (axis >= 0 && axis != i)) { mixed = true; return }
                moving = i
                delta = d
            }
            val rest = moving < 0
            if (rest != (stage % 2 == 0)) {
                if (samples < 4 || stage == 4) { mixed = true; return }
                stage++
                samples = 0
            }
            if (!rest) {
                if (axis == -1) {
                    axis = moving
                    sign = if (delta > 0) 1 else -1
                }
                if ((stage == 1) != (delta*sign > 0)) mixed = true
            }
            samples++
        }

        fun result(rejected: Int): String {
            if (mixed || stage != 4 || samples < 4 || rejected > 0)
                return "No isolated axis. Use only up, center, down, center with a pause at the start and each position."
            val name = 'A'+axis
            val order = if (sign > 0) "increased then decreased" else "decreased then increased"
            val match = if (axis in 1..2 && sign > 0)
                "If you used only the stock left stick up then down, this matches Height $name."
                else "This sequence does not match either height preset for up then down."
            return "Only $name $order. $match Tune is unchanged."
        }
    }

    // Count the first uninterrupted movement after each stop, ending at any
    // other action, gap, invalid frame or fresh camera startup.
    private class AfterStop {
        private var watching = false
        private var last = -1L
        private var movement = 0
        private var axes = 0
        private var rest = 0
        private var results = ArrayDeque<String>()

        fun finish(next: String) {
            if (!watching) return
            val names = (0..3).filter { (axes and (1 shl it)) != 0 }.joinToString("+") { ('A'+it).toString() }
            val observed = if (movement == 0) "no movement" else "$movement $names frames"
            if (results.size == 5) results.removeFirst()
            results.addLast("$rest centered, $observed, $next")
            watching = false
        }

        fun add(at: Long, frame: ByteArray) {
            val code = frame[10].toInt() and 255
            if (watching && at-last !in 1L..200_000L) finish("gap")
            last = at
            if (code == 4) {
                if (rest > 0 || movement > 0) finish("stop")
                watching = true
                movement = 0
                axes = 0
                rest = 0
            } else if (watching) {
                if (code != 0) { finish(if (code == 1) "takeoff request" else "another action"); return }
                var changed = 0
                for (i in 0..3) if (frame[6+i] != 128.toByte()) changed = changed or (1 shl i)
                if (changed == 0) {
                    if (movement > 0) finish("centered") else rest++
                } else {
                    axes = axes or changed
                    movement++
                }
            }
        }

        fun report(): String {
            finish("file ended")
            return if (results.isEmpty()) "" else "\n\nAfter stop (up to five)\n" + results.joinToString("\n")
        }
    }

    private class Counts {
        val axis = AxisCheck()
        val stops = AfterStop()
        var startups = 0
        var switches = 0
        fun reject() { rejected++; stops.finish("invalid frame") }
        var valid = 0
        var rejected = 0
        var first = -1L
        val flags = IntArray(256)
        val times = LongArray(256)
        val min = IntArray(4) { 255 }
        val max = IntArray(4)

        fun add(at: Long, frame: ByteArray) {
            if (!Wire.valid(frame)) { reject(); return }
            axis.add(at,frame)
            stops.add(at,frame)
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
            val camera = if (startups+switches > 0)
                "Camera starts  $startups   ·   Possible switches  $switches\n" else ""
            if (valid == 0) {
                append(camera)
                append("No valid Liftpad controls found. Check for a 14 byte RCFPVPro recording.")
                if (rejected > 0) append(" Skipped $rejected frames.")
                return@buildString
            }
            append("$valid valid controls   ·   $rejected skipped\n")
            append(camera)
            append("\nAxis check\n${axis.result(rejected)}")
            append(stops.report())
            append("\n\nFirst appearance from the first valid control\n")
            val seen = flags.indices.filter { flags[it] > 0 }.sortedBy { times[it] }
            for (code in seen.take(16)) {
                val label = when (code) {
                    0 -> "Axes only"
                    1 -> "Takeoff"
                    2 -> "Land"
                    3 -> "Overlap"
                    4 -> "Emergency stop"
                    0x08 -> "Possible roll"
                    0x10 -> "Possible headless"
                    0x80 -> "Possible calibration"
                    else -> "Unmapped"
                }
                append(String.format(Locale.US,"\n%02X   %s   ×%d   ·   %.2f s",code,label,flags[code],times[code]/1e6))
            }
            if (seen.size > 16) append("\nMore codes omitted.")
            append("\n\nChannel ranges\n")
            append((0..3).joinToString("   ") { "${'A'+it} ${min[it]}–${max[it]}" })
            append("\n\n")
            append(when {
                seen.any { it > 4 && it !in listOf(8,16,128) } -> "Unmapped bytes need a labeled recording."
                seen.any { it > 4 } -> "Extra action labels are tentative."
                else -> "No new action bytes found."
            })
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
            if (h < 20 || h+8 > size || word(h+2) != Wire.DEST) continue
            if (word(h) == Wire.HELLO_PORT && size == h+8+7 && word(2) == size && word(h+4) == size-h) {
                val request = packet.copyOfRange(h+8,size)
                when {
                    request.contentEquals(Wire.hello()) -> { counts.startups++; counts.stops.finish("startup") }
                    request.contentEquals(Wire.switchCamera()) -> counts.switches++
                }
            }
            if (word(h) != Wire.DATA_PORT) continue
            if (size != h+8+14 || word(2) != size || word(h+4) != size-h) {
                counts.reject()
                continue
            }
            counts.add(at,packet.copyOfRange(h+8,size))
        }
        return counts.report()
    }
}

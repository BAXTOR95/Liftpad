package io.baxtor.liftpad

import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal const val CHECK_MS = 10_000L
internal const val BIN_MS = 250L

internal data class FeedStats(
    val elapsedMs: Long = 0, val count: Int = 0, val bytes: Int = 0, val smallest: Int = 0,
    val largest: Int = 0, val jpegStarts: Int = 0, val jpegEnds: Int = 0, val annexB: Int = 0,
    val assembled: Int = 0, val decoded: Int = 0, val bins: IntArray = IntArray((CHECK_MS / BIN_MS).toInt())
) {
    val hint: String get() = when {
        decoded > 0 -> "JPEG video decoded"
        assembled > 0 -> "JPEG candidates found. No image decoded."
        jpegStarts > 0 -> "JPEG markers found. No complete image yet."
        annexB >= 3 -> "Possible Annex B video. Format unconfirmed."
        count > 0 -> "Data received. Format unknown."
        else -> "No data received"
    }
}

/** RAM only. Written by the receiver, frozen before export. No system-wide capture. */
internal class FeedTrace(
    private val byteLimit: Int = 6 * 1024 * 1024, private val packetLimit: Int = 4096
) {
    private data class Entry(val us: Long, val port: Int, val data: ByteArray, val soi: Int, val eoi: Int)
    private val entries = ArrayList<Entry>()
    private val bins = IntArray((CHECK_MS / BIN_MS).toInt())
    private var total = 0
    private var min = 0
    private var max = 0
    private var starts = 0
    private var ends = 0
    private var annex = 0
    private var assembled = 0
    private var decoded = 0
    private var header4 = 0
    private var header12 = 0
    private val jpeg = Camera(diagnostic = true)
    var full = false
        private set

    /** Copy before the UDP receive buffer is reused. Diagnostic matching never edits the saved bytes. */
    fun record(data: ByteArray, size: Int, port: Int, us: Long): ByteArray? {
        require(size in 0..data.size && port in 0..65535 && us >= 0)
        if (full || total + size > byteLimit) {
            full = true
            return null
        }
        val copy = data.copyOf(size)
        fun byte(i: Int) = copy[i].toInt() and 255
        var soi = -1
        var eoi = -1
        var hasAnnex = false
        for (i in 0..minOf(64, size - 3)) {
            if (soi < 0 && byte(i) == 255 && byte(i + 1) == 216 && byte(i + 2) == 255) soi = i
            if (i + 3 < size && byte(i) == 0 && byte(i+1) == 0 && byte(i+2) == 1 &&
                byte(i+3) in 1..127 && (byte(i+3) and 31) in 1..12) hasAnnex = true
        }
        for (i in size-2 downTo maxOf(0, size-66)) {
            if (byte(i) == 255 && byte(i+1) == 217) { eoi = i; break }
        }
        if (soi >= 0) starts++
        if (eoi >= 0) ends++
        if (hasAnnex) annex++
        if (size > 3 && byte(3) == 4) header4++
        if (size > 3 && byte(3) == 12) header12++
        if (entries.isEmpty() || size < min) min = size
        max = maxOf(max, size)
        entries.add(Entry(us, port, copy, soi, eoi))
        total += size
        val bin = (us / (BIN_MS * 1000)).coerceAtMost(bins.lastIndex.toLong()).toInt()
        bins[bin] += size
        full = entries.size >= packetLimit || total == byteLimit
        val candidate = if (soi >= 0 && eoi > soi + 2 && !WifiUfoVga.matches(copy, size)) copy.copyOfRange(soi, eoi + 2)
            else jpeg.accept(copy, size, us / 1000)
        if (candidate != null) assembled++
        return candidate
    }

    fun decoded() { decoded++ }

    fun stats(ms: Long) = FeedStats(ms, entries.size, total, min, max, starts, ends, annex,
        assembled, decoded, bins.copyOf())

    /** Off the UI thread, only after the socket is closed and the user has chosen a destination. */
    fun writeZip(out: OutputStream, elapsedMs: Long, end: ProbeEnd) {
        ZipOutputStream(out.buffered()).use { zip ->
            fun textFile(name: String, body: String) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(body.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            zip.setLevel(1)
            textFile("summary.json", """
                {
                  "schema": 1, "app": "Liftpad Lab 0.12.0", "mode": "camera_only",
                  "request": "cc5a01820236b7", "control_packets": 0,
                  "source_filter": "${Wire.HOST}", "local_udp_port": ${Wire.HELLO_PORT},
                  "elapsed_ms": $elapsedMs, "stop_reason": "${end.name}",
                  "packets": ${entries.size}, "payload_bytes": $total, "min_size": $min, "max_size": $max,
                  "byte_3_is_04": $header4, "byte_3_is_0c": $header12, "jpeg_start_markers": $starts, "jpeg_end_markers": $ends,
                  "possible_annex_b_packets": $annex, "jpeg_candidates": $assembled, "decoded_frames": $decoded
                }
            """.trimIndent() + "\n")
            textFile("packets.csv", buildString {
                append("elapsed_us,source_port,offset,length,jpeg_start,jpeg_end\n")
                var offset = 0
                for (entry in entries) {
                    append("${entry.us},${entry.port},$offset,${entry.data.size},${entry.soi},${entry.eoi}\n")
                    offset += entry.data.size
                }
            })
            zip.putNextEntry(ZipEntry("payloads.bin"))
            for (entry in entries) zip.write(entry.data)
            zip.closeEntry()
            textFile("README.txt", """
                Liftpad Lab camera check. Treat this archive as camera footage.
                payloads.bin contains the exact UDP payloads received on the camera socket, in arrival order.
                packets.csv indexes that file. Each offset is in bytes from the beginning of payloads.bin.
                elapsed_us is relative to the startup request. No wall clock or device identifier is needed.
                jpeg_start and jpeg_end are candidate marker positions within each datagram, or -1 if absent.
                Format hints are heuristic. A marker cannot prove a valid frame or a working control link.
            """.trimIndent())
        }
    }
}

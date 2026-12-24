package io.baxtor.liftpad

import java.io.OutputStream

/** On-device record of completed sends. Keep RAM bounded and format only after
 * the session has ended. No camera frames, device names, IPs or absolute times. */
internal class CommandTrace(private val capacity: Int = 16_384) {
    init { require(capacity > 0) }
    private data class Send(val number: Long, val ms: Long, val port: Int, val bytes: ByteArray)
    private val rows = ArrayDeque<Send>()
    private var first = -1L
    private var number = 0L
    val hasData get() = rows.isNotEmpty()

    fun add(at: Long, source: Int, bytes: ByteArray) {
        if (source == Wire.HELLO_PORT) {
            if (!bytes.contentEquals(Wire.hello()) && !bytes.contentEquals(Wire.switchCamera())) return
        } else if (source != Wire.DATA_PORT || !Wire.valid(bytes)) return
        if (first < 0) first = at
        if (rows.size == capacity) rows.removeFirst()
        rows.addLast(Send(++number,at-first,source,bytes.copyOf()))
    }

    fun writeCsv(stream: OutputStream) {
        val hex = Array(256) { it.toString(16).padStart(2,'0') }
        stream.bufferedWriter(Charsets.UTF_8).use { writer ->
            writer.appendLine("send,elapsed_ms,source_port,action,A,B,C,D,payload_hex")
            for (row in rows) {
                val data = row.bytes
                fun byte(i: Int) = data[i].toInt() and 255
                val columns = if (row.port == Wire.HELLO_PORT) {
                    if (data.contentEquals(Wire.hello())) "hello,,,," else "lens,,,,"
                } else
                    "${hex[byte(10)]},${byte(6)},${byte(7)},${byte(8)},${byte(9)}"
                val payload = data.joinToString("") { hex[it.toInt() and 255] }
                writer.appendLine("${row.number},${row.ms},${row.port},$columns,$payload")
            }
        }
    }
}

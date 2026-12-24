package io.baxtor.liftpad

import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Test

class CommandTraceTest {
    @Test fun csvHasRelativeTimesAndIndependentPayloadCopiesWithoutCameraContents() {
        val log = MotorLog()
        val bytes = Wire.frame(Channels(a=170,c=255))
        log.record(2345678,7070,7080,Wire.hello())
        log.record(2345718,7060,7080,bytes)
        val payload = bytes.joinToString("") { "%02x".format(it) }
        bytes.fill(0)
        log.trace.add(2345758,7070,ByteArray(1400){1})
        val output = ByteArrayOutputStream()
        log.trace.writeCsv(output)
        val lines = output.toString("UTF-8").trim().lines()
        assertEquals(3,lines.size)
        assertEquals("1,0,7070,hello,,,,,cc5a01820236b7",lines[1])
        assertEquals("2,40,7060,00,170,128,255,128,$payload",lines[2])
        assertTrue(lines.all { it.split(',').size==9 })
    }

    @Test fun boundedExportKeepsTheOriginalPacketNumberAndTime() {
        val trace = CommandTrace(2)
        assertFalse(trace.hasData)
        repeat(4) { trace.add(300L+40L*it,7060,Wire.frame(Channels())) }
        val out = ByteArrayOutputStream()
        trace.writeCsv(out)
        val lines = out.toString("UTF-8").trim().lines()
        assertEquals(3,lines.size)
        assertTrue(lines[1].startsWith("3,80,7060,"))
        assertTrue(lines[2].startsWith("4,120,7060,"))
    }
}

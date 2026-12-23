package io.baxtor.liftpad

import org.junit.Assert.*
import org.junit.Test
import java.io.EOFException
import java.nio.ByteBuffer
import java.nio.ByteOrder

class PracticeExtrasTest {
    @Test fun calibrationToggleAndDirectionalFlipsStayLocal() {
        val keys = PracticeExtras()
        keys.press(PracticeExtras.Key.SQUARE,Pad(l2=.2f))
        assertTrue(keys.message.startsWith("Center the sticks"))
        keys.press(PracticeExtras.Key.SQUARE,Pad())
        assertTrue(keys.message.startsWith("Gyro calibration"))
        keys.press(PracticeExtras.Key.L1,Pad())
        assertTrue(keys.headless)
        assertTrue(keys.heading(Pad(leftY=-1f)).endsWith("Travel ↑"))
        assertTrue(keys.heading(Pad(leftX=-1f)).endsWith("Travel ←"))
        keys.press(PracticeExtras.Key.L1,Pad())
        assertFalse(keys.headless)
        assertTrue(keys.heading(Pad(leftY=-1f)).endsWith("Travel →"))
        assertTrue(keys.heading(Pad(leftX=-1f)).endsWith("Travel ↑"))
        assertTrue(keys.heading(Pad(leftX=-1f,leftY=-1f)).endsWith("Travel ↗"))
        keys.press(PracticeExtras.Key.R3,Pad(leftX=.75f))
        assertFalse(keys.choosingFlip)
        for ((pad,dir) in listOf(Pad(leftX=.7f) to "right",Pad(leftY=-.7f) to "forward",
            Pad(leftX=-.8f) to "left",Pad(leftY=.95f) to "backward")) {
            keys.press(PracticeExtras.Key.R3,Pad())
            keys.move(Pad(leftX=.1f, rightX=1f))
            assertTrue(keys.choosingFlip)
            keys.move(pad)
            keys.move(Pad(leftY=.8f))
            assertTrue("360° $dir." in keys.message)
            assertFalse(keys.choosingFlip)
        }
        keys.press(PracticeExtras.Key.R3,Pad())
        keys.press(PracticeExtras.Key.R3,Pad())
        assertFalse(keys.choosingFlip)
        assertEquals(listOf(0,1,2,4),MotorCommand.entries.map { it.code })
    }

    private fun capture(vararg frames: ByteArray): ByteArray {
        val data = ByteBuffer.allocate(4096).order(ByteOrder.LITTLE_ENDIAN)
        data.putInt(0xa1b2c3d4.toInt()).putInt(0x00040002).putLong(0).putInt(65535).putInt(101)
        for ((i,frame) in frames.withIndex()) {
            val length = 28+frame.size
            data.putInt(1234).putInt(i*40000).putInt(length).putInt(length)
            data.order(ByteOrder.BIG_ENDIAN).putShort(0x4500).putShort(length.toShort()).putInt(0)
            data.putShort(0x4011).putShort(0).putInt(0xc0a81c02.toInt()).putInt(0xc0a81c01.toInt())
            data.putShort(7060).putShort(7080).putShort((frame.size+8).toShort()).putShort(0)
            data.put(frame).order(ByteOrder.LITTLE_ENDIAN)
        }
        return data.array().copyOf(data.position())
    }

    @Test fun unknownBytesStayUnmappedAndOtherEndpointsAreIgnored() {
        val center = Wire.frame(Channels())
        val changed = Wire.frame(Channels(c=148)).apply {
            this[10] = 0x40.toByte()
            this[11] = (this[11].toInt() xor 0x40).toByte()
        }
        val file = capture(center,changed,changed,center.clone().apply { this[11]=1 },ByteArray(26))
        val result = ControlRecording.inspect(file.inputStream())
        for (s in listOf("3 valid controls","2 skipped","40   Unmapped   ×2   ·   0.04 s","C 128–148"))
            assertTrue(result,s in result)
        for (i in listOf(9,16,19,20,23,6)) {
            val other = capture(center).apply { this[40+i] = (this[40+i].toInt() xor 1).toByte() }
            assertTrue("Changed byte $i",ControlRecording.inspect(other.inputStream()).startsWith("No valid"))
        }
    }

    @Test fun malformedFilesNeverReturnPartialResults() {
        val bytes = capture(Wire.frame(Channels()))
        for (cut in listOf(0,16,25,bytes.size-1)) {
            assertThrows(EOFException::class.java) { ControlRecording.inspect(bytes.copyOf(cut).inputStream()) }
        }
        for (index in listOf(0,20,35)) {
            val file = bytes.clone().apply { this[index]=0xff.toByte() }
            assertThrows(IllegalArgumentException::class.java) { ControlRecording.inspect(file.inputStream()) }
        }
    }

    @Test fun isolatedVerticalSweepRequiresActionsToBeAbsentAndTwoSeparateDirections() {
        fun inspect(vararg sections: Channels): String {
            val bytes = capture(*sections.flatMap { c -> List(4) { Wire.frame(c) } }.toTypedArray())
            return ControlRecording.inspect(bytes.inputStream())
        }
        val z = Channels()
        val up = Channels(b=150)
        val down = Channels(b=90)
        val clean = inspect(z,up,z,down,z)
        assertTrue(clean,"matches Height B" in clean)
        assertTrue("matches Height C" in inspect(z,Channels(a=134,c=179),z,Channels(c=78),z))
        for (bad in listOf(inspect(z,down,z,up,z),inspect(z,up,z,up,z),
            inspect(up,z,down,z),inspect(z,up,down,z),inspect(z,up,z,down),
            inspect(z,up,z,Channels(c=76),z),inspect(z,up,z,down.copy(a=90),z))) {
            assertFalse(bad,"matches Height" in bad)
        }
        val landing = TriggerOutput(Phase.LAND,MotorCommand.LAND).packet()
        val frames = listOf(z,up,z,down,z).flatMap { c -> List(4){ Wire.frame(c) } }
        for (extra in listOf(landing,landing.clone().apply { this[11]=0 })) {
            val result = ControlRecording.inspect(capture(*(frames+listOf(extra)).toTypedArray()).inputStream())
            assertTrue("No isolated axis" in result)
        }
    }
}

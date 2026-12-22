package io.baxtor.liftpad

import org.junit.Assert.*
import org.junit.Test

class VgaTransportTest {
    // Synthetic marker layout with a uniform scan. No footage is packaged in the tests.
    private fun first(id: Int, tag: Int = 4): ByteArray {
        val packet = ByteArray(1472) { 0x32 }
        byteArrayOf(id.toByte(),0,1,tag.toByte()).copyInto(packet)
        fun put(offset: Int, hex: String) {
            hex.chunked(2).forEachIndexed { i,s -> packet[4+offset+i] = s.toInt(16).toByte() }
        }
        put(0,"ffd8ffe000104a464946")
        put(20,"ffdb")
        put(89,"ffdb")
        put(158,"ffc000110801e00280030122")
        put(609,"ffda000c")
        return packet
    }

    private fun last(id: Int, tag: Int = 4) =
        byteArrayOf(id.toByte(),1,2,tag.toByte()) + ByteArray(27){ 0x51 } + byteArrayOf(-1,-39)

    @Test fun headerAndScanVectorsIncludeUnsignedIdsAndShortTail() {
        val camera = Camera()
        for ((id,firstPos,tailPos) in listOf(Triple(37,8,21), Triple(39,164,10),
            Triple(81,512,4), Triple(128,518,8), Triple(255,908,22), Triple(0,782,12))) {
            val a = first(id)
            val b = last(id)
            val original = a.copyOfRange(4,a.size) + b.copyOfRange(4,b.size)
            a[4+firstPos] = a[4+firstPos].toInt().inv().toByte()
            b[4+tailPos] = b[4+tailPos].toInt().inv().toByte()
            val copyA = a.copyOf()
            val copyB = b.copyOf()
            assertTrue(WifiUfoVga.matches(a,a.size))
            assertNull(camera.accept(a,a.size,0))
            assertArrayEquals(original,camera.accept(b.copyOf(65535),b.size,10))
            assertArrayEquals(copyA,a)
            assertArrayEquals(copyB,b)
        }
    }

    @Test fun unrelatedStreamsAreUntouched() {
        val camera = Camera()
        for (tag in listOf(4,12)) {
            val a = first(81,tag)
            if (tag == 4) a[4+165] = 1  // different resolution
            val b = last(81,tag)
            assertFalse(WifiUfoVga.matches(a,a.size))
            assertNull(camera.accept(a,a.size,10))
            assertArrayEquals(a.copyOfRange(4,a.size) + b.copyOfRange(4,b.size),camera.accept(b,b.size,30))
        }
    }

    @Test fun brokenScanIsDroppedWithoutAffectingNextFrame() {
        val camera = Camera()
        for (marker in listOf(0x51,0)) {
            val a = first(81)
            a[900] = -1
            a[901] = marker.toByte()
            assertNull(camera.accept(a,a.size,0))
            val b = last(81)
            val jpeg = camera.accept(b,b.size,20)
            if (marker == 0) assertNotNull(jpeg) else assertNull(jpeg)
        }
    }
}

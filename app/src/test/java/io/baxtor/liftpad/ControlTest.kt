package io.baxtor.liftpad

import org.junit.Assert.*
import org.junit.Test

class ControlTest {
    private val full = Tuning(100,100,100,100)
    private fun bytes(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test fun exactCapturedFrames() {
        assertArrayEquals(bytes("cc5a01820236b7"), Wire.hello())
        val vectors = mapOf(
            Channels() to "cc5a018309668080808000009974",
            Channels(128,170,128,131) to "cc5a0183096680aa808300299974",
            Channels(128,86,128,121) to "cc5a0183096680568079002f9974",
            Channels(128,129,128,0) to "cc5a018309668081800000819974",
            Channels(128,129,128,255) to "cc5a01830966808180ff007e9974",
            Channels(128,128,255,128) to "cc5a018309668080ff80007f9974",
            Channels(127,128,0,128) to "cc5a018309667f800080007f9974",
            Channels(86,128,121,128) to "cc5a0183096656807980002f9974",
            Channels(170,128,130,128) to "cc5a01830966aa80828000289974"
        )
        for ((channels, recorded) in vectors) {
            assertArrayEquals(bytes(recorded), Wire.frame(channels))
            assertTrue(Wire.valid(bytes(recorded)))
        }
    }

    @Test fun rejectsAnomaliesAndBrokenFrames() {
        for (s in listOf("cc5a0183096680aa807000c59974", "cc5a018309665e80b88000d99974",
            "cc5a01830966aa808a8000229974", "cc5a018309668080808000009975", "cc5a"))
            assertFalse(Wire.valid(bytes(s)))
        assertTrue(Wire.valid(bytes("cc5a018309668080808001019974")))
    }
    @Test fun randomPacketsStayBoundedAndContainNoAction() {
        val random = kotlin.random.Random(17)
        fun centered() = random.nextFloat()*2 - 1
        repeat(10000) {
            val axes = Mixer.map(Pad(centered(), centered(), centered(), centered(),
                random.nextFloat(), random.nextFloat()), full)
            val p = Wire.frame(axes.encode(it % 2 == 0, limit = 12))
            assertTrue(Wire.valid(p))
            assertEquals(0, p[10].toInt())
            assertTrue((6..9).all { i -> (p[i].toInt() and 255) in 116..140 })
        }
    }
    @Test fun movementAndTurnUseDifferentSticks() {
        assertEquals(Motion(1f,1f,-1f,0f), Mixer.map(Pad(1f,-1f,-1f,1f), full))
        assertEquals(Motion(), Mixer.map(Pad(rightY = -1f), full))
        assertEquals(Motion(), Mixer.map(Pad(.08f,.08f,.08f), full))
        assertEquals(Motion(), Mixer.map(Pad(leftX = Float.NaN), full))
        assertEquals(-1f, Mixer.map(Pad(leftY=1f),full).forward,0f)
    }
    @Test fun liftIsProportionalAndBalanced() {
        val altitudes = (0..100).map { Mixer.map(Pad(r2=it/100f),full).lift }
        assertTrue(altitudes.zipWithNext().all { (a,b) -> a <= b })
        assertTrue(altitudes[50] in .25f.. .6f)
        assertEquals(1f, altitudes.last(), 0f)
        assertEquals(-1f, Mixer.map(Pad(l2=1f),full).lift,0f)
        assertEquals(0f, Mixer.map(Pad(l2=.8f,r2=.8f),full).lift,0f)
    }
    @Test fun mappingAndRateSettings() {
        val a = Mixer.map(Pad(1f, -1f, 1f, 0f, 1f), Tuning(10,20,30,40))
        assertEquals(Motion(.1f,.2f,.3f,-.4f), a)
        assertEquals(Channels(141,86,153,166), a.encode(false))
        assertEquals(Channels(141,153,77,166), a.encode(true))
    }
    @Test fun neutralOnlyModeIgnoresInput() {
        val g = BenchGate(full, false)
        g.next(Sample(Pad(),1,1),1)
        assertEquals(Channels(),g.next(Sample(Pad(r2=1f),5,1),5))
    }
    @Test fun holdStartsAtCenterAndReleaseReturnsToNeutral() {
        val g = BenchGate(full, true)
        val moving = Pad(leftX = 1f)
        assertEquals(Channels(),g.next(Sample(moving,1,1),1))
        assertEquals(Channels(),g.next(Sample(Pad(),5,1),5))
        assertEquals(Channels(),g.next(Sample(moving,10,1),10))
        g.next(Sample(Pad(),20,-1),20)
        g.next(Sample(Pad(),50,50),50)
        assertEquals(140,g.next(Sample(moving,90,50),90).a)
        assertEquals(Channels(),g.next(Sample(moving,120,-1),120))
    }
    @Test fun staleEventsLockUntilNextPress() {
        val g = BenchGate(full, true)
        g.next(Sample(Pad(),1,1),1)
        val sample = Sample(Pad(r2=1f),80,1)
        assertEquals(140,g.next(sample,100).b)
        assertEquals(Channels(),g.next(sample,480))
        assertEquals(Channels(),g.next(sample.copy(lastEvent=510),510))
        g.next(Sample(Pad(),600,600),600)
        assertEquals(140,g.next(sample.copy(lastEvent=620,downAt=600),620).b)
        assertEquals(Channels(),g.next(sample.copy(lastEvent=2600,downAt=600),2600))
    }
    @Test fun partialOrLateVideoIsDropped() {
        val c = Camera()
        val a = bytes("0100010cffd811")
        val b = bytes("0101020c22ffd9")
        assertNull(c.accept(b,b.size,0))
        assertNull(c.accept(a,a.size,10))
        assertNull(c.accept(b,b.size,400))
        assertNull(c.accept(a,a.size,500))
        assertNull(c.accept(bytes("0101030c22ffd9"),7,510))
        assertNull(c.accept(a,a.size,600))
        assertArrayEquals(bytes("ffd81122ffd9"), c.accept(b,b.size,610))
        assertNull(c.accept(b,b.size,615))
    }

    @Test fun cameraSeparatesInterleavedIdsAndChecksTag() {
        val c = Camera()
        fun send(hex: String, now: Long) = bytes(hex).let { c.accept(it,it.size,now) }
        assertNull(send("ff000104ffd801",0))
        assertNull(send("00000104ffd802",1))
        assertArrayEquals(bytes("ffd80103ffd9"),send("ff01020403ffd9",2))
        assertArrayEquals(bytes("ffd80204ffd9"),send("0001020404ffd9",3))
        assertNull(send("00000104ffd802",4))
        assertNull(send("0001020c01ffd9",5))
        assertNull(send("00000104ffd802",6))
        assertNull(send("0001020404ffd9",500))
        assertNull(send("00010109ffd802ffd9",510))
    }
    @Test fun maximumDecodeRate() {
        val budget = DecodeBudget()
        repeat(30) { assertTrue(budget.allow(50L + it)) }
        assertFalse(budget.allow(1049))
        assertTrue(budget.allow(1050))
    }
}

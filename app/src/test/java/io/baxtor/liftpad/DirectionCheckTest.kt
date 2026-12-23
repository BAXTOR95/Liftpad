package io.baxtor.liftpad

import org.junit.Assert.*
import org.junit.Test

class DirectionCheckTest {
    private val move = Pad(rightX=1f,rightY=.5f)
    private fun arm() = DirectionCheck(10).apply {
        assertTrue(next(80,Sample(Pad(),0)).directionReady)
    }

    @Test fun onlyAFreshRightStickGestureAfterCenterEnablesMovement() {
        val gate = DirectionCheck(10)
        assertFalse(gate.next(80,Sample(move,75)).directionReady)
        assertEquals(Channels(),gate.next(120,Sample(move,120)).channels)
        assertEquals(Channels(),gate.next(160,Sample(Pad(),160)).channels)
        for (s in listOf(Sample(move,125),Sample(move,650),Sample(move,50),Sample(move,400),
            Sample(move,600,conflictAt=575),Sample(Pad(leftX=1f),600,550),
            Sample(Pad(rightX=.19f),600))) {
            assertEquals(Channels(),arm().next(600,s).channels)
        }
        assertEquals(Channels(a=170,c=122),gate.next(200,Sample(move,200)).channels)
        assertEquals(Channels(a=86),arm().next(200,Sample(Pad(rightX=-1f,rightY=.08f),200)).channels)
        assertEquals(Channels(c=140),arm().next(200,Sample(Pad(rightY=-1f),200)).channels)
    }

    @Test fun boundedChannelsAndNoReentryEvenWithANewGesture() {
        val gate = arm()
        repeat(22) {
            val now = 120L+it*40L
            val output = gate.next(now,Sample(move,now))
            assertEquals(Phase.DIRECTION,output.phase)
            assertEquals(Channels(a=170,c=122),output.channels)
            assertEquals(MotorCommand.NONE,output.command)
            assertTrue(Wire.valid(output.packet()))
        }
        val idle = gate.next(1000,Sample(move,1000))
        assertEquals(Phase.VERIFY_DIRECTION,idle.phase)
        assertEquals(Channels(),idle.channels)
        gate.next(1040,Sample(Pad(),1040))
        assertEquals(Channels(),gate.next(1080,Sample(move,1080)).channels)
    }

    @Test fun releaseTimeoutAndConflictsLatchUntilAnotherSessionCheck() {
        for (bad in listOf(Sample(move,160,conflictAt=150),Sample(Pad(),160),
            Sample(move.copy(l2=.1f),160),Sample(move.copy(r2=1f),160),
            Sample(move.copy(leftX=-.4f),160),Sample(move.copy(crossAt=140),160),
            Sample(move.copy(rightX=Float.NaN),160),Sample(move.copy(rightY=1.1f),160),
            Sample(move.copy(triangleAt=141),160),Sample(move,0))) {
            val gate = arm()
            assertEquals(Phase.DIRECTION,gate.next(120,Sample(move,120)).phase)
            assertEquals(Phase.VERIFY_DIRECTION,gate.next(160,bad).phase)
            assertEquals(Channels(),gate.next(200,Sample(move,200)).channels)
        }
        val gate = arm()
        gate.next(120,Sample(move,120))
        assertEquals(Phase.VERIFY_DIRECTION,gate.next(1000,Sample(move,1000)).phase)
    }

    @Test fun finalCheckResamplesStickAndRejectsReleaseOrStaleMotionDuringWifiCheck() {
        for (s in listOf(Sample(move,135,conflictAt=130),Sample(Pad(),135),Sample(move.copy(l2=1f),135),
            Sample(move,120),Sample(move.copy(leftX=Float.NaN),135))) {
            val gate=arm()
            gate.next(120,Sample(move,120))
            assertNull(gate.recheck(if (s.lastEvent==120L) 520L else 140L,s))
            assertTrue(gate.verifying)
            assertNull(gate.recheck(560,Sample(move,560)))
        }
        val gate = arm()
        gate.next(120,Sample(move,120))
        assertEquals(Channels(a=86,c=122),gate.recheck(140,Sample(move.copy(rightX=-1f),135)))
    }
}

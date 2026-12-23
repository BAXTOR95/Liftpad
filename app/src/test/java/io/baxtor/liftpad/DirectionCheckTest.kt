package io.baxtor.liftpad

import org.junit.Assert.*
import org.junit.Test

class DirectionCheckTest {
    private val move = Pad(leftX=1f,leftY=.5f)
    private fun arm() = DirectionCheck(10).apply {
        assertEquals(Phase.WAIT_DIRECTION,next(80,Sample(Pad(),0,60)).phase)
    }

    @Test fun staleEarlyOrUnheldMovementStaysCentered() {
        for (s in listOf(Sample(move,120),Sample(move,120,5),Sample(move,120,110),
            Sample(move,120,140),Sample(move,120,10))) {
            val gate = DirectionCheck(10)
            assertEquals(Channels(),gate.next(120,s).channels)
            assertEquals(Channels(),gate.next(160,s.copy(raw=Pad())).channels)
            assertEquals(Channels(),gate.next(200,s.copy(lastEvent=200)).channels)
        }
        for (s in listOf(Sample(move,125,60),Sample(move,650,60),Sample(move,50,60)))
            assertEquals(Channels(),arm().next(600,s).channels)
        assertEquals(Channels(),arm().next(2060,Sample(move,2060,60)).channels)
    }

    @Test fun boundedChannelsAndNoReentryEvenWithANewPress() {
        val gate = arm()
        repeat(22) {
            val now = 120L+it*40L
            val output = gate.next(now,Sample(move,now,60))
            assertEquals(Phase.DIRECTION,output.phase)
            assertEquals(Channels(a=140,c=122),output.channels)
            assertEquals(MotorCommand.NONE,output.command)
            assertTrue(Wire.valid(output.packet()))
        }
        val idle = gate.next(1000,Sample(move,1000,60))
        assertEquals(Phase.VERIFY_DIRECTION,idle.phase)
        assertEquals(Channels(),idle.channels)
        gate.next(1040,Sample(Pad(),1040,1020))
        assertEquals(Channels(),gate.next(1080,Sample(move,1080,1020)).channels)
    }

    @Test fun releaseTimeoutAndConflictsLatchUntilAnotherSessionCheck() {
        for (bad in listOf(Sample(move,160),Sample(Pad(),160,60),Sample(move,160,155),
            Sample(move.copy(l2=.1f),160,60),Sample(move.copy(r2=1f),160,60),
            Sample(move.copy(rightX=-.4f),160,60),Sample(move.copy(crossAt=140),160,60),
            Sample(move.copy(leftX=Float.NaN),160,60),Sample(move.copy(leftY=1.1f),160,60),
            Sample(move.copy(triangleAt=141),160,60),Sample(move,160,60))) {
            val gate = arm()
            assertEquals(Phase.DIRECTION,gate.next(120,Sample(move,120,60)).phase)
            val now = if (bad.raw == move && bad.downAt == 60L) 560L else 160L
            assertEquals(Phase.VERIFY_DIRECTION,gate.next(now,bad).phase)
            assertEquals(Channels(),gate.next(now+40,Sample(move,now+40,60)).channels)
        }
        val gate = arm()
        gate.next(120,Sample(move,120,60))
        assertEquals(Phase.VERIFY_DIRECTION,gate.next(1000,Sample(move,1000,60)).phase)
    }

    @Test fun finalCheckResamplesStickAndRejectsReleaseOrStaleMotionDuringWifiCheck() {
        for (s in listOf(Sample(move,135),Sample(Pad(),135,60),Sample(move.copy(l2=1f),135,60),
            Sample(move,120,60),Sample(move.copy(leftX=Float.NaN),135,60))) {
            val gate=arm()
            gate.next(120,Sample(move,120,60))
            assertNull(gate.recheck(if (s.lastEvent==120L) 520L else 140L,s))
            assertTrue(gate.verifying)
            assertNull(gate.recheck(560,Sample(move,560,60)))
        }
        val gate = arm()
        gate.next(120,Sample(move,120,60))
        assertEquals(Channels(a=116,c=122),gate.recheck(140,Sample(move.copy(leftX=-1f),135,60)))
    }
}

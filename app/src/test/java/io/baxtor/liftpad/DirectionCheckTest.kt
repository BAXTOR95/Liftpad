package io.baxtor.liftpad

import org.junit.Assert.*
import org.junit.Test

class DirectionCheckTest {
    private val move = Pad(rightX=1f,rightY=.5f)
    private fun arm() = DirectionCheck(10).apply {
        assertNull(next(80,Sample(Pad(),0)))
    }

    @Test fun onlyAFreshRightStickGestureAfterCenterDrawsAPoint() {
        val gate = DirectionCheck(10)
        assertNull(gate.next(80,Sample(move,75)))
        assertNull(gate.next(120,Sample(move,120)))
        assertNull(gate.next(160,Sample(Pad(),160)))
        for (s in listOf(Sample(move,125),Sample(move,650),Sample(move,50),Sample(move,400),
            Sample(move,600,conflictAt=575),Sample(Pad(leftX=1f),600,550),
            Sample(Pad(rightX=.19f),600))) {
            assertNull(arm().next(600,s))
        }
        assertEquals(PreviewPoint(170,65),gate.next(200,Sample(move,200)))
        assertEquals(PreviewPoint(86,128),arm().next(200,Sample(Pad(rightX=-1f,rightY=.03f),200)))
        assertEquals(PreviewPoint(128,255),arm().next(200,Sample(Pad(rightY=-1f),200)))
    }

    @Test fun boundedChannelsAndNoReentryEvenWithANewGesture() {
        val gate = arm()
        repeat(40) {
            val now = 120L+it*40L
            val output = gate.next(now,Sample(move,now))
            assertEquals(PreviewPoint(170,65),output)
        }
        val idle = gate.next(1720,Sample(move,1720))
        assertNull(idle)
        gate.next(1760,Sample(Pad(),1760))
        assertNull(gate.next(1800,Sample(move,1800)))
    }

    @Test fun releaseTimeoutAndConflictsEndThePreview() {
        for (bad in listOf(Sample(move,160,conflictAt=150),Sample(Pad(),160),
            Sample(move.copy(l2=.1f),160),Sample(move.copy(r2=1f),160),
            Sample(move.copy(leftX=-.4f),160),Sample(move.copy(crossAt=140),160),
            Sample(move.copy(rightX=Float.NaN),160),Sample(move.copy(rightY=1.1f),160),
            Sample(move.copy(triangleAt=141),160),Sample(move,0))) {
            val gate = arm()
            assertNotNull(gate.next(120,Sample(move,120)))
            assertNull(gate.next(160,bad))
            assertNull(gate.next(200,Sample(move,200)))
        }
        val gate = arm()
        gate.next(120,Sample(move,120))
        assertNull(gate.next(1720,Sample(move,1720)))
    }

    @Test fun senderRejectsDeflectionsOutsideAnActiveRunAndAnyUnboundedInput() {
        fun rejected(out: TriggerOutput, inRun: Boolean) {
            assertThrows(IllegalStateException::class.java) { out.sessionPacket(inRun) }
        }
        for (phase in Phase.entries) {
            val out=TriggerOutput(phase,channels=Channels(c=129))
            rejected(out,false)
            if (phase!=Phase.ACTIVE) rejected(out,true)
            for (p in listOf(Channels(a=170,c=249),Channels(d=129),Channels(b=115),Channels(c=141),Channels(b=127,c=127)))
                rejected(out.copy(channels=p),true)
            rejected(TriggerOutput(phase,MotorCommand.TAKEOFF),false)
            rejected(TriggerOutput(phase,MotorCommand.LAND),false)
            if (phase!=Phase.START) rejected(TriggerOutput(phase,MotorCommand.TAKEOFF),true)
        }
        assertArrayEquals(Wire.frame(Channels()),TriggerOutput(Phase.CHECK_LINK).sessionPacket(false))
        val stop=TriggerOutput(Phase.STOPPING,MotorCommand.STOP)
        assertArrayEquals(stop.packet(),stop.sessionPacket(false))
    }
}

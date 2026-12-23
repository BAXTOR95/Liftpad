package io.baxtor.liftpad

import org.junit.Assert.*
import org.junit.Test

class TriggerTest {
    private val up = Pad(r2=1f)
    private val down = Pad(l2=1f)
    private val neutral = Pad()
    private val center = Sample(neutral,0)
    private val take = Sample(up,100)
    private fun started(swap: Boolean = false): TriggerCycle {
        val c = TriggerCycle(Tuning(swapVertical=swap))
        assertEquals(Phase.READY,c.next(0,center).phase)
        assertEquals(Phase.HOLD_R2,c.next(100,take).phase)
        assertEquals(MotorCommand.NONE,c.next(699,take).command)
        assertEquals(MotorCommand.TAKEOFF,c.next(700,take).command)
        return c
    }

    @Test fun packetVectorsAreCenteredAndExclusive() {
        fun bytes(text:String)=text.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        for ((flag,hex) in listOf(MotorCommand.NONE to "0000",MotorCommand.TAKEOFF to "0101",
            MotorCommand.LAND to "0202",MotorCommand.STOP to "0404")) {
            val data = TriggerOutput(Phase.READY,flag).packet()
            assertTrue(Wire.valid(data))
            assertArrayEquals(bytes("cc5a0183096680808080"+hex+"9974"),data)
        }
        assertThrows(IllegalArgumentException::class.java) {
            TriggerOutput(Phase.START, MotorCommand.TAKEOFF,Channels(b=140)).packet()
        }
    }

    @Test fun cannotStartFromCachedInputStalePressOrLostVideo() {
        val c=TriggerCycle(Tuning())
        for (t in 0L..3000L step 40)
            assertEquals(MotorCommand.NONE,c.next(t,Sample(up,t),t>1000).command)
        c.next(3100,Sample(neutral,3100))
        assertEquals(Phase.CENTER,c.next(3500,Sample(up,3150)).phase)
        c.next(3600,Sample(neutral,3600))
        c.next(3700,Sample(up,3700))
        c.next(4220,Sample(up,4220),false)
        assertEquals(Phase.CENTER,c.next(4400,Sample(up,4400)).phase)
        assertEquals(MotorCommand.NONE,c.next(6000,Sample(up,6000)).command)
    }
    @Test fun opposingTriggersStickDriftAndEarlyReleaseCancelHold() {
        for (p in listOf(Pad(l2=1f,r2=1f),Pad(leftX=.25f,r2=1f),Pad(r2=.5f),
            Pad(leftY=Float.NaN,r2=1f),Pad(r2=1.1f),Pad(l2=Float.NaN,r2=1f),neutral)) {
            val c=TriggerCycle(Tuning())
            c.next(0,center)
            c.next(100,take)
            assertEquals(MotorCommand.NONE,c.next(650,Sample(p,650)).command)
            assertEquals(MotorCommand.NONE,c.next(700,Sample(up,700)).command)
        }
    }
    @Test fun proportionalInputRequiresReleaseAndIsLimitedToOneChannel() {
        for (swap in listOf(false,true)) {
            val c=started(swap)
            val held = c.next(1750,Sample(up,1750))
            assertEquals(Channels(),held.channels)
            assertEquals(Phase.ACTIVE,held.phase)
            c.next(1780,Sample(neutral,1780))
            val small=c.next(1850,Sample(Pad(leftX=1f,rightX=1f,r2=.25f),1850)).channels
            assertEquals(128,small.a)
            assertEquals(128,small.d)
            assertTrue((if(swap) small.c else small.b) in 129..139)
            assertEquals(128,if(swap) small.b else small.c)
            val full=c.next(1900,Sample(up,1900)).channels
            assertEquals(if(swap) Channels(c=140) else Channels(b=140),full)
            assertEquals(Channels(),c.next(2300,Sample(up,1900)).channels)
            val descend=c.next(2400,Sample(Pad(l2=.6f),2400)).channels
            assertEquals(if(swap) Channels(c=116) else Channels(b=116),descend)
            assertEquals(Channels(),c.next(2500,Sample(neutral,2500)).channels)
        }
    }
    @Test fun spareTicksStayCenteredAndAllowAnImmediateL2OrStop() {
        for (exit in listOf("partial","land","stop")) {
            val c = started()
            for (t in 740L..1660L step 40)
                assertEquals(MotorCommand.TAKEOFF,c.next(t,Sample(neutral,t)).command)
            val partial = c.next(1676,Sample(Pad(r2=.65f),1676))
            assertEquals(Phase.START,partial.phase)
            assertArrayEquals(Wire.frame(Channels()),partial.packet())
            when (exit) {
                "partial" -> {
                    assertArrayEquals(Wire.frame(Channels()),c.next(1693,Sample(Pad(l2=.65f),1693)).packet())
                    assertTrue(c.next(1710,Sample(Pad(l2=.65f),1710)).channels.b < 128)
                }
                "land" -> {
                    assertEquals(Phase.HOLD_L2,c.next(1693,Sample(down,1693)).phase)
                    assertEquals(MotorCommand.LAND,c.next(2293,Sample(down,2293)).command)
                }
                "stop" -> assertEquals(MotorCommand.STOP,c.next(1693,center,false).command)
            }
        }
    }

    @Test fun earlyL2CancelsTakeoffAndCannotRetriggerIt() {
        val c = started()
        assertEquals(Phase.HOLD_L2,c.next(810,Sample(down,810)).phase)
        assertEquals(Phase.ACTIVE,c.next(900,Sample(neutral,900)).phase)
        assertEquals(MotorCommand.NONE,c.next(910,Sample(up,910)).command)
        c.next(1010,Sample(down,1010))
        assertEquals(MotorCommand.LAND,c.next(1610,Sample(down,1010)).command)
        assertEquals(Phase.VERIFY,c.next(2610,Sample(up,2610)).phase)
        assertEquals(MotorCommand.NONE,c.next(3410,Sample(up,3410)).command)
        assertEquals(MotorCommand.STOP,c.next(6610,Sample(up,6610)).command)
    }

    @Test fun unchangedAnalogPressCanRepeatOnceWithoutNewMotionEvents() {
        val c = started()
        c.next(1800,Sample(neutral,1800))
        val held=Sample(down,2000)
        val outputs=(0..145).map { c.next(2000L+it*40L,held) }
        assertEquals(50,outputs.count { it.command==MotorCommand.LAND })
        assertEquals(25,outputs.count { it.landStep==LandStep.SECOND && it.command==MotorCommand.LAND })
        assertEquals(140,outputs.indexOfFirst { it.phase==Phase.STOP })
        assertTrue(outputs.takeLast(6).all { it.command==MotorCommand.STOP })
    }

    private class Rig {
        var now=20L
        var closed=false
        val data=mutableListOf<ByteArray>()
        val session=TriggerSession(Tuning())
        // Simulate the historical first video readiness on a 40 ms polling grid.
        fun run(
            route:(Long)->Boolean={true}, video:(Long)->Boolean={it>=7060L}, ui:(Long)->Boolean={true},
            read:(Long)->Pad={when { it in 12100L..12220L -> Pad(rightX=.65f); it<12460 -> Pad(); else -> Pad(r2=1f) }},
            onSend:(ByteArray)->Unit={}
        ) {
            session.run({now},{now+=it},{closed},{route(now)},video,ui,
                { Sample(read(now),now) },{ data.add(it); onSend(it) })
        }
        fun flags()=data.map { it[10].toInt() }
    }
    @Test fun explicitLandOrDeadlineThenMotorStopWithNoRearming() {
        for (manual in listOf(false,true)) {
            val r=Rig()
            r.run(read={when {
                it in 12100L..12220L -> Pad(rightY=-.6f)
                it<12460 -> neutral
                manual && it in 14660L..15460L -> down
                else -> up
            }})
            val f=r.flags()
            assertEquals(if(manual) LandCause.L2 else LandCause.TIMER, r.session.log.landCause)
            assertEquals(25,f.count {it==1})
            assertEquals(25,f.count {it==2})
            assertEquals(24,f.count {it==4})
            assertTrue(f.takeLast(24).all{it==4})
            assertEquals(if(manual)15260 else 19060,7060+f.indexOf(2)*40)
            assertTrue(r.data.all { Wire.valid(it) && it[10].toInt() in setOf(0,1,2,4) })
            assertEquals(Phase.DONE,r.session.latest.phase)
            assertThrows(IllegalStateException::class.java) {r.run()}
        }
    }
    @Test fun stopWinsOnDisconnectCameraLossRouteChangeAndUiTimeout() {
        for (mode in 0..3) {
            val r=Rig()
            r.run(route={mode!=0 || it<13220}, video={it>=7060L && (mode!=1 || it<13220)},
                ui={mode!=2 || it<13220}, onSend={if(mode==3 && r.now>=13180) r.closed=true})
            assertTrue(r.session.requested)
            assertFalse(r.session.landing)
            assertEquals(24,r.session.stopSends)
            assertTrue(r.flags().dropWhile { it!=4 }.all { it==4 })
        }
    }
    @Test fun unsentOrFailedStartCannotLeakAnotherTakeoff() {
        val before=Rig()
        before.run(video={false})
        assertTrue(before.data.isEmpty())
        assertFalse(before.session.requested)
        val r=Rig()
        assertThrows(java.io.IOException::class.java) {
            r.run(onSend={ if (it[10].toInt()!=0) throw java.io.IOException() })
        }
        assertEquals(1,r.flags().count{it==1})
        assertEquals(24,r.flags().count{it==4})
        assertEquals(0,r.session.stopSends)
    }
    @Test fun stopDuringHoldAndNoInputTimeoutDoNotSendActions() {
        val r=Rig()
        r.run(onSend={ if (r.now>=12860) r.closed=true })
        assertTrue(r.flags().all{it==0})
        val idle=Rig()
        idle.run(read={neutral})
        assertEquals(37060L,idle.now)
        assertTrue(idle.flags().all{it==0})
    }
    @Test fun requiresANewNeutralReportAfterConsent() {
        var now = 20000L
        val session = TriggerSession(Tuning())
        session.run({now},{now+=it},{false},{true},{true},{true},
            { if (now<32460) Sample(neutral,19500) else Sample(up,now) },
            { assertEquals(0,it[10].toInt()) })
        assertFalse(session.requested)
        assertEquals(0,session.stopSends)
    }

    @Test fun schedulerStallTerminatesWithStopOnly() {
        var now=20L
        val session=TriggerSession(Tuning())
        val flags=mutableListOf<Int>()
        session.run({now},{now+=it; if(now==13260L) now+=1000L},{false},{true},{true},{true},
            { Sample(when { now in 12100L..12220L -> Pad(rightX=.7f); now>=12460L -> up; else -> neutral },now) },{ flags.add(it[10].toInt()) })
        assertEquals("Timing gap",session.reason)
        assertTrue(session.takeoffSends in 1..24)
        assertEquals(List(24){4},flags.takeLast(24))
        assertFalse(2 in flags)
    }

    @Test fun cameraThenCenteredControlsAndNoQueuedLaunch() {
        val r = Rig()
        val sends = mutableListOf<Long>()
        r.run(read = { when { it in 1000L..14800L || it>=15700L -> up; it in 15000L..15200L -> Pad(rightX=.6f); else -> neutral } },
            onSend = { sends.add(r.now) })
        assertEquals(7060L, sends.first())
        val first = r.flags().indexOf(1)
        assertEquals(16300L, sends[first])
        assertTrue(r.data.take(first).all { it.contentEquals(Wire.frame(Channels())) })
        assertEquals(25,r.session.takeoffSends)
        assertEquals(24,r.session.stopSends)
        val early = Rig()
        early.run(read = { if (it >= 11000L) up else neutral })
        assertFalse(early.session.requested)
        assertTrue(early.flags().all { it==0 })
    }

    @Test fun cameraOnlyPhaseIsInterruptibleAndSendsNoControls() {
        val closed = Rig()
        closed.run(ui = { it<5800L })
        assertTrue(closed.data.isEmpty())
        assertFalse(closed.session.requested)
        val lost = Rig()
        lost.run(route = { it<5100L })
        assertTrue(lost.data.isEmpty())
        val late = Rig()
        var first = -1L
        late.run(video = { it>=8800L }, read = { neutral }, onSend = { if(first<0) first=late.now })
        assertTrue(first in 8800L..8840L)
        assertTrue(late.flags().all{it==0})
    }

    @Test fun finishImmediatelyIfLinkDropsDuringNewCountdown() {
        val r=Rig()
        r.run(onSend={ if (r.now>=8700L) r.closed=true })
        assertTrue(r.data.isNotEmpty())
        assertFalse(r.session.requested)
        assertTrue(r.flags().all {it==0})
        assertEquals(0,r.session.stopSends)
        assertTrue(r.now < 9000L)
    }

    @Test fun rightStickNeedsMovementAfterPromptWithTriggersReleased() {
        for (mode in 0..3) {
            val rig=Rig()
            rig.run(read={ when {
                it<11500L && mode==0 -> Pad(rightX=.9f)
                it in 12100L..12400L && mode==1 -> Pad(rightX=.15f)
                it in 12100L..12400L && mode==2 -> Pad(rightY=.95f,l2=.6f)
                it >= 13200L -> up
                else -> neutral
            }})
            assertFalse(rig.session.requested)
            assertEquals("No stick confirmation",rig.session.reason)
            assertTrue(rig.data.all { it.contentEquals(Wire.frame(Channels())) })
        }
    }

    @Test fun videoGapBeforeLaunchRevokesCheckAndCancelsHold() {
        val r=Rig()
        r.run(video={ it !in 12620L..12940L })
        assertFalse(r.session.requested)
        assertEquals(-1L,r.session.log.stickCenteredAt)
        assertTrue(r.flags().all { it==0 })
    }

    @Test fun aLateLightStillRequiresReleaseAndANewR2Hold() {
        val r=Rig()
        r.run(read={when{
            it in 12800L..19000L -> up
            it in 26300L..26600L -> Pad(rightX=-.9f)
            it in 27500L..29000L -> up
            else -> neutral
        }})
        assertTrue(r.session.log.stickCenteredAt in 26600L..26640L)
        assertTrue(r.flags().indexOf(1)*40+7060>=28100)
        assertEquals(25,r.session.takeoffSends)
        assertEquals(24,r.session.stopSends)
        assertEquals(LandCause.TIMER,r.session.log.landCause)
    }

    @Test fun coincidentDeadlineAndHoldAreReportedWithoutChoosingOne() {
        val rig=Rig()
        rig.run(read={when{
            it in 12100L..12220L -> Pad(rightX=.6f)
            it in 12460L..14000L -> up
            it in 18460L..19460L -> down
            else -> neutral
        }})
        assertEquals(LandCause.BOTH,rig.session.log.landCause)
        assertEquals(25,rig.flags().count { it==2 })
    }
}

package io.baxtor.liftpad

import org.junit.Assert.*
import org.junit.Test

class TriggerTest {
    private val up = Pad(r2=1f)
    private val down = Pad(l2=1f)
    private val neutral = Pad()
    private val center = Sample(neutral,0)
    private val take = Sample(Pad(triangleAt=100),0)
    private fun started(swap: Boolean = false): TriggerCycle {
        val c = TriggerCycle(Tuning(swapVertical=swap),CycleMode.TIMED)
        assertEquals(Phase.READY,c.next(0,center).phase)
        assertEquals(Phase.HOLD_TRIANGLE,c.next(100,take).phase)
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
            assertEquals(MotorCommand.NONE,c.next(t,Sample(Pad(triangleAt=0),t),t>1000).command)
        c.next(3100,Sample(neutral,3100))
        assertEquals(Phase.CENTER,c.next(3500,Sample(Pad(triangleAt=3150),3150)).phase)
        c.next(3600,Sample(neutral,3600))
        c.next(3700,Sample(Pad(triangleAt=3700),3700))
        c.next(4220,Sample(Pad(triangleAt=3700),4220),false)
        assertEquals(Phase.CENTER,c.next(4400,Sample(Pad(triangleAt=3700),4400)).phase)
        assertEquals(MotorCommand.NONE,c.next(6000,Sample(Pad(triangleAt=3700),6000)).command)
    }
    @Test fun opposingTriggersStickDriftAndEarlyReleaseCancelHold() {
        for (p in listOf(Pad(l2=1f,r2=1f),Pad(leftX=.25f,r2=1f),Pad(r2=.5f),
            Pad(leftY=Float.NaN,r2=1f),Pad(r2=1.1f),Pad(l2=Float.NaN,r2=1f),neutral)) {
            val c=TriggerCycle(Tuning())
            c.next(0,center)
            c.next(100,take)
            assertEquals(MotorCommand.NONE,c.next(650,Sample(if (p==neutral) p else p.copy(triangleAt=100),650)).command)
            assertEquals(MotorCommand.NONE,c.next(700,take).command)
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
            val descend=c.next(2400,Sample(Pad(l2=1f),2400)).channels
            assertEquals(if(swap) Channels(c=116) else Channels(b=116),descend)
            assertEquals(Channels(),c.next(2500,Sample(neutral,2500)).channels)
        }
    }
    @Test fun spareTicksStayCenteredAndAllowAnImmediateCrossOrStop() {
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
                    assertEquals(MotorCommand.LAND,c.next(1693,Sample(Pad(crossAt=1692),1660)).command)
                }
                "stop" -> assertEquals(MotorCommand.STOP,c.next(1693,center,false).command)
            }
        }
    }

    @Test fun quickCrossTapOverridesTakeoffEvenWithTheTriggerHeld() {
        val c = started()
        // Both down and up occurred between two polls.
        val tap=Sample(Pad(crossAt=792,r2=1f),780)
        assertEquals(MotorCommand.LAND,c.next(810,tap).command)
        assertEquals(Phase.VERIFY,c.next(1810,Sample(up,1810)).phase)
        assertEquals(MotorCommand.NONE,c.next(3410,Sample(up,3410)).command)
        assertEquals(MotorCommand.STOP,c.next(5810,Sample(up,5810)).command)
    }

    @Test fun holdingCrossRepeatsAtMostOnceAndNeverDelaysBackup() {
        val c = started()
        c.next(1800,Sample(neutral,1800))
        val held=Sample(Pad(crossAt=2000,crossHeld=true),1800)
        val outputs=(0..145).map { c.next(2000L+it*40L,held) }
        assertEquals(50,outputs.count { it.command==MotorCommand.LAND })
        assertEquals(25,outputs.count { it.landStep==LandStep.SECOND && it.command==MotorCommand.LAND })
        assertEquals(125,outputs.indexOfFirst { it.phase==Phase.STOP })
        assertTrue(outputs.takeLast(6).all { it.command==MotorCommand.STOP })
    }

    @Test fun neitherTriggerCanStartLandOrChangeTheTimer() {
        for (p in listOf(up,down,Pad(l2=1f,r2=1f))) {
            val idle=TriggerCycle(Tuning())
            idle.next(0,center)
            val c=started()
            c.next(1000,Sample(Pad(),1000))
            for (t in 1700L until 6700L step 40L) {
                assertEquals(MotorCommand.NONE,idle.next(t,Sample(p,t)).command)
                val out=c.next(t,Sample(p,t))
                assertEquals(Phase.ACTIVE,out.phase)
                assertEquals(MotorCommand.NONE,out.command)
                assertEquals(when (p) { up -> 140; down -> 116; else -> 128 },out.channels.b)
            }
            assertEquals(LandCause.TIMER,c.next(6700,Sample(p,6700)).landCause)
        }
    }

    @Test fun verticalTravelUsesTheWholeRangeAndDoesNotRefreshOnButtonActivity() {
        for (direction in listOf(-1,1)) {
            val c=started()
            c.next(1200,Sample(Pad(),1200))
            val levels=(0..100).map { i ->
                val raw=if (direction==1) Pad(r2=i/100f) else Pad(l2=i/100f)
                val t=1700L+40*i
                val out=c.next(t,Sample(raw,t))
                assertEquals(MotorCommand.NONE,out.command)
                (out.channels.b-128)*direction
            }
            assertEquals((0..12).toList(),levels.distinct())
            assertTrue(levels.zipWithNext().all { (a,b)-> b>=a })
            assertTrue(levels[50] in 1..10 && levels[95]<12)
            assertEquals(Channels(),c.next(6100,Sample(Pad(r2=1f,triangleAt=6090),5700)).channels)
        }
    }

    @Test fun releaseAndRepressBetweenTicksCannotFinishOldHolds() {
        val c=TriggerCycle(Tuning())
        c.next(0,center)
        c.next(100,take)
        assertEquals(Phase.CENTER,c.next(700,Sample(Pad(triangleAt=690),0)).phase)
        assertEquals(Phase.CENTER,c.next(1300,Sample(Pad(triangleAt=690),0)).phase)
        val active=started()
        val out=(0..54).map {
            val now=1800L+it*40
            val stamp=if (it<10) 1800L else 2190L
            active.next(now,Sample(Pad(crossAt=stamp,crossHeld=true),1000))
        }
        assertEquals(25,out.count { it.command == MotorCommand.LAND })
    }

    private class Rig {
        var now=20L
        var closed=false
        val data=mutableListOf<ByteArray>()
        val session=TriggerSession(Tuning(),CycleMode.TIMED)
        // Simulate the historical first video readiness on a 40 ms polling grid.
        fun run(
            route:(Long)->Boolean={true}, video:(Long)->Boolean={it>=7060L}, ui:(Long)->Boolean={true},
            read:(Long)->Pad={when { it in 12100L..12220L -> Pad(rightX=.65f); it<12460 -> Pad(); else -> Pad(triangleAt=12460) }},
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
                manual && it in 15260L..15460L -> Pad(crossAt=15260,crossHeld=true)
                else -> Pad(triangleAt=12460)
            }})
            val f=r.flags()
            assertEquals(if(manual) LandCause.CROSS else LandCause.TIMER, r.session.log.landCause)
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
        val session = TriggerSession(Tuning(),CycleMode.TIMED)
        session.run({now},{now+=it},{false},{true},{true},{true},
            { if (now<32460) Sample(neutral,19500) else Sample(Pad(triangleAt=32460),now) },
            { assertEquals(0,it[10].toInt()) })
        assertFalse(session.requested)
        assertEquals(0,session.stopSends)
    }

    @Test fun schedulerStallTerminatesWithStopOnly() {
        var now=20L
        val session=TriggerSession(Tuning(),CycleMode.TIMED)
        val flags=mutableListOf<Int>()
        session.run({now},{now+=it; if(now==13260L) now+=1000L},{false},{true},{true},{true},
            { Sample(when { now in 12100L..12220L -> Pad(rightX=.7f); now>=12460L -> Pad(triangleAt=12460); else -> neutral },now) },{ flags.add(it[10].toInt()) })
        assertEquals("Timing gap",session.reason)
        assertTrue(session.takeoffSends in 1..24)
        assertEquals(List(24){4},flags.takeLast(24))
        assertFalse(2 in flags)
    }

    @Test fun cameraThenCenteredControlsAndNoQueuedLaunch() {
        val r = Rig()
        val sends = mutableListOf<Long>()
        r.run(read = { when { it in 1000L..14800L -> Pad(triangleAt=1000); it>=15700L -> Pad(triangleAt=15700); it in 15000L..15200L -> Pad(rightX=.6f); else -> neutral } },
            onSend = { sends.add(r.now) })
        assertEquals(7060L, sends.first())
        val first = r.flags().indexOf(1)
        assertEquals(16300L, sends[first])
        assertTrue(r.data.take(first).all { it.contentEquals(Wire.frame(Channels())) })
        assertEquals(25,r.session.takeoffSends)
        assertEquals(24,r.session.stopSends)
        val early = Rig()
        early.run(read = { if (it >= 11000L) Pad(triangleAt=11000) else neutral })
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
                it >= 13200L -> Pad(triangleAt=13200)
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

    @Test fun aLateLightStillRequiresReleaseAndANewTriangleHold() {
        val r=Rig()
        r.run(read={when{
            it in 12800L..19000L -> Pad(triangleAt=12800)
            it in 26300L..26600L -> Pad(rightX=-.9f)
            it in 27500L..29000L -> Pad(triangleAt=27500)
            else -> neutral
        }})
        assertTrue(r.session.log.stickCenteredAt in 26600L..26640L)
        assertTrue(r.flags().indexOf(1)*40+7060>=28100)
        assertEquals(25,r.session.takeoffSends)
        assertEquals(24,r.session.stopSends)
        assertEquals(LandCause.TIMER,r.session.log.landCause)
    }

    @Test fun coincidentDeadlineAndCrossAreReportedWithoutChoosingOne() {
        val rig=Rig()
        rig.run(read={when{
            it in 12100L..12220L -> Pad(rightX=.6f)
            it in 12460L..14000L -> Pad(triangleAt=12460)
            it in 19060L..19460L -> Pad(crossAt=19060,crossHeld=true)
            else -> neutral
        }})
        assertEquals(LandCause.BOTH,rig.session.log.landCause)
        assertEquals(25,rig.flags().count { it==2 })
    }
}

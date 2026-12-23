package io.baxtor.liftpad

import org.junit.Assert.*
import org.junit.Test

/** Synthetic inputs preserve historical action timing with Triangle and Cross in place of trigger holds.
 * These do not estimate what the pilot saw, or whether a motor responded. No I/O. */
class TriggerReplayTest {
    private fun rehearse(first: Long, stick: Long, launch: Long? = null, manual: Boolean = false): TriggerSession {
        var now = 20L
        val session = TriggerSession(Tuning(),CycleMode.TIMED)
        val start = launch?.let { it+first }
        val down = if (manual) start!!+3360 else null
        session.log.record(0,7070,7080,Wire.hello())
        session.run({now},{
            now += it
            if (first==9030L && now==9020L) now+=10
            if (manual) {
                // Small scheduling slips leave room for an extra tick in a one-second window.
                if (now == start) now+=2
                if (now == down) now+=2
                if (now == down!!+600) now+=3
                if (now == down+1640) now+=4
                if (now == down+2480) now+=3
            }
        },{
            // A manual cancellation at the old 0.4.2 cutoff should still stop immediately.
            start != null && now >= start + (if (manual) 5840L else 7800L)
        },{true},{it>=first},{true},{
            val pad = when {
                now-first in (stick-240) until stick -> Pad(rightX=.7f)
                start!=null && now in start-600..start+350 -> Pad(triangleAt=start-600)
                down!=null && now in down+600..down+1000 -> Pad(crossAt=down+600,crossHeld=true)
                else -> Pad()
            }
            Sample(pad,now)
        },{
            if (start==null || now<start) assertArrayEquals(Wire.frame(Channels()),it)
            session.log.record(now,7060,7080,it)
        })
        return session
    }

    @Test fun firstReportTimerAfterSixSeconds() {
        val session = rehearse(7300,10760,16200)
        val report = session.log.summary(252)
        assertEquals("Timer requested landing",session.log.headline())
        for (s in listOf("Land +6.00 s","Stop +7.80 s","Controls  624","Neutral before launch  405",
            "Takeoff  25","Land  25","Stop  24","Mismatches  0")) assertTrue(report, s in report)
    }

    @Test fun secondReportStickWithoutLaunchHasNoLedClaimOrAction() {
        val session = rehearse(9030,11560)
        val report = session.log.summary(265)
        assertEquals("No takeoff sent",session.log.headline())
        assertEquals("Setup ended without a full Triangle hold",session.reason)
        assertFalse(session.requested)
        assertFalse("LED" in report || "steady" in report)
        for (s in listOf("Controls  750","Neutral packets  750","Stick centered  11.56 s",
            "Takeoff  0","Land  0","Stop  0","Mismatches  0")) assertTrue(report, s in report)
    }

    @Test fun thirdReportManualLandAndLaterStop() {
        val session = rehearse(7060,15840,18040,true)
        val report = session.log.summary(254)
        assertEquals("Cross requested landing",session.log.headline())
        // Both actions now cap each burst at 25 even when the next tick comes slightly early.
        for (s in listOf("Land +3.96 s","Stop +5.84 s","Controls  621","Neutral before launch  451",
            "Takeoff  25","Land  25","Stop  24","Mismatches  0")) assertTrue(report, s in report)
    }

    @Test fun crossReleaseInFirstBurstReproducesTheUnconfirmed050Report() {
        val run = TriggerSession(Tuning(),CycleMode.TIMED)
        run.log.record(0,7070,7080,Wire.hello())
        val frames = mutableListOf<ByteArray>()
        var now = 0L
        run.run({ now },{
            now += it
            // An example jitter pattern consistent with the rounded totals, not a wire trace.
            now += when (now) {
                1000L -> 5L
                16520L, 24600L -> 2L
                19560L -> 3L
                else -> 0L
            }
        },{false},{true},{it >= 520L},{true},{
            Sample(when (now) {
                in 14480L until 14720L -> Pad(rightX=.7f)
                in 15920L..16900L -> Pad(triangleAt=15920)
                in 19560L..19800L -> Pad(crossAt=19560,crossHeld=true)
                else -> Pad()
            },now)
        },{
            frames.add(it)
            run.log.record(now,7060,7080,it)
        })
        assertEquals("Motor stop unconfirmed",run.reason)
        val report = run.log.summary(211)
        for (s in listOf("Camera only  0.52 s","Startup to stick  14.72 s","Stick centered  14.20 s",
            "Centered  16.00 s","Neutral before launch  400","Land +3.04 s","Stop +8.08 s",
            "Land bursts  1","Land to stop  5.04 s","Takeoff  25","Land  25","Stop  24",
            "Longest gap  45 ms","Controls  626","Mismatches  0")) assertTrue(report,s in report)
        val land = frames.indexOfFirst { it[10].toInt()==2 }
        assertEquals(476,land)
        assertTrue(frames.subList(land+25,602).all { it.contentEquals(Wire.frame(Channels())) })
        assertTrue(frames.takeLast(24).all { it[10].toInt()==4 })
    }

    @Test fun sameLandingSequenceOnBothRunsWithEitherLaunchTickLate() {
        // One possible schedule for the 0.5.1 two-run report. The pilot confirmed
        // the first run and cancelled the second. No assumption about motor state.
        val first = 16600L
        val second = 34840L
        for (late in listOf(first,second)) {
            val run = TriggerSession(Tuning(),CycleMode.TIMED)
            run.log.record(0,7070,7080,Wire.hello())
            val frames = mutableListOf<Pair<Long,ByteArray>>()
            var now = 0L
            run.run({now},{
                if (run.latest.phase == Phase.STOP) assertEquals(2,run.latest.round)
                if (now == first+7560) {
                    assertEquals(Phase.VERIFY,run.latest.phase)
                    assertTrue(run.respond(run.latest))
                }
                now += it
                if (now == 1000L) now += 5
                if (now == late) now += 2
            },{now >= second+7240},{true},{it>=520},{true},{
                Sample(when(now) {
                    in 14720L until 14960L, in 33760L until 34000L -> Pad(rightX=.7f)
                    in first-600..first+240 -> Pad(triangleAt=first-600)
                    in second-600..second+240 -> Pad(triangleAt=second-600)
                    in first+4280..first+5800 -> Pad(crossAt=first+4280,crossHeld=true)
                    in second+3240..second+5080 -> Pad(crossAt=second+3240,crossHeld=true)
                    else -> Pad()
                },now)
            },{
                frames.add(now to it)
                run.log.record(now,7060,7080,it)
            })
            val report=run.log.summary(348)
            val packets = "Takeoff 25    ·    Land 25 + 25    ·    Lift 0"
            assertEquals(listOf(packets, "$packets    ·    Stop 24"),report.lines().filter { it.startsWith("Takeoff 25") })
            assertTrue(report,"Land to check  3.32 s" in report)
            assertTrue(report,"Run 2   ·   Unconfirmed   ·   Cross" in report)
            for (s in listOf("1 / 2","Cross +4.28 s","Checked +7.60 s","Land +3.24 s",
                "Stop +7.24 s","Land to stop  4.00 s","Startup to stick  14.96 s",
                "Neutral before launch  402","Controls  1063","Takeoff  50","Land  100",
                "Stop  24","Longest gap  45 ms","Mismatches  0")) assertTrue(report,s in report)
            val launchCounts = listOf(first,second).map { start ->
                frames.count { (t,p) -> t in start..start+1100 && p[10].toInt()==1 }
            }
            // On 0.5.1 the same inputs produced [26,25] or [25,26].
            assertEquals(listOf(25,25),launchCounts)
            assertArrayEquals(Wire.frame(Channels()),frames.single { it.first==late+1000 }.second)
            for (at in listOf(first+4280,second+3240)) {
                val flags=frames.filter { it.first in at..at+2040 }.map { it.second[10].toInt() }
                assertEquals(List(25){2}+0+List(25){2}+0,flags)
            }
            assertEquals(second+7240,frames.first { it.second[10].toInt()==4 }.first)
            assertTrue(frames.takeLast(24).all { it.second[10].toInt()==4 })
        }
    }

    @Test fun practiceWaitsForCrossAndTimedClockStartsAtFirstRequest() {
        for (offline in listOf(true,false)) {
            val cycle = TriggerCycle(Tuning(),if (offline) CycleMode.PRACTICE else CycleMode.TIMED)
            cycle.next(0, Sample(Pad(),0))
            val triangle = Sample(Pad(triangleAt=100),100)
            cycle.next(100,triangle)
            val start = cycle.next(700,triangle)
            assertEquals(Phase.START,start.phase)
            assertEquals(if (offline) 0L else 6000L,start.remainingMs)
            val rest = Sample(Pad(),900)
            assertEquals(if (offline) 0L else 5800L,cycle.next(900,rest).remainingMs)
            assertEquals(Phase.ACTIVE,cycle.next(6699,rest).phase)
            if (offline) {
                assertEquals(Phase.ACTIVE,cycle.next(60000,rest).phase)
                val l2 = Sample(Pad(l2=1f),61000)
                assertEquals(Phase.ACTIVE,cycle.next(61000,l2).phase)
                assertEquals(LandCause.CROSS,cycle.next(61600,Sample(Pad(crossAt=61590),61000)).landCause)
            } else assertEquals(LandCause.TIMER,cycle.next(6700,rest).landCause)
        }
    }

    @Test fun stickHeldThroughPromptLeftStickOrStaleEventsDoNotCount() {
        val check = StickCheck()
        fun step(now: Long, pad: Pad, event: Long = now) = check.waitPhase(now,Sample(pad,event))
        val move = Pad(rightY=-.8f)
        assertEquals(Phase.CHECK_STICK,step(0,move))
        assertEquals(Phase.CHECK_STICK,step(50,move))
        assertEquals(Phase.CHECK_STICK,step(100,Pad()))
        assertEquals(Phase.CHECK_STICK,step(150,Pad(leftX=.9f)))
        assertEquals(Phase.CHECK_STICK,step(200,Pad()))
        assertEquals(Phase.CHECK_STICK,step(450,move,250))
        assertEquals(Phase.CHECK_STICK,step(500,Pad()))
        assertEquals(-1L,check.centeredAt)
        assertEquals(Phase.RECENTER,step(550,move))
        assertNull(step(600,Pad()))
        assertEquals(600L,check.centeredAt)
    }
}

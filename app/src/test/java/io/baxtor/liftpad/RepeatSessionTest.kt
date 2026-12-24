package io.baxtor.liftpad

import org.junit.Assert.*
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

/** Deterministic local time. The only network I/O in this test is loopback. */
class RepeatSessionTest {
    private class Rig(val session:TriggerSession = TriggerSession(Tuning(),CycleMode.TIMED)) {
        var now = 0L
        var cancelled = false
        val frames = mutableListOf<Pair<Long,ByteArray>>()
        val states = mutableMapOf<Long,TriggerOutput>()
        var hello: (ByteArray) -> Unit = { error("Unexpected reconnect") }
        fun times(code:Int) = frames.filter { it.second[10].toInt() == code }.map { it.first }
        fun play(
            pad:(Long)->Pad = ::first,
            video:(Long)->Boolean = { it>=200 },
            ui:(Long)->Boolean = {true},
            route:(Long)->Boolean = {true},
            tick:Rig.(TriggerOutput)->Unit = {},
            send:(ByteArray)->Unit = {session.log.record(now,7060,7080,it)}
        ) {
            session.run({now},{
                check(now < 120_000L) { "Simulated session failed to end" }
                states[now]=session.latest
                tick(session.latest)
                now+=it
            },{cancelled},{route(now)},video,ui,{Sample(pad(now),now)},{
                assertTrue("invalid packet",Wire.valid(it))
                frames.add(now to it)
                send(it)
            },hello)
        }
        fun first(t:Long):Pad = when(t) {
            in 1280L..1440L -> Pad(rightX=.75f)
            in 1600L..2480L -> Pad(triangleAt=1600)
            in 4160L..4400L -> Pad(crossAt=4160,crossHeld=true)
            else -> Pad()
        }
        fun twice(t:Long):Pad = when(t) {
            in 7280L..7440L -> Pad(rightY=-.70f)
            in 7600L..8440L -> Pad(triangleAt=7600)
            else -> first(t)
        }
        fun stopOnlyFrom(t:Long) {
            assertEquals(24,times(4).size)
            assertEquals(t,times(4).first())
            assertTrue(frames.takeLast(24).all { it.second[10].toInt()==4 })
            assertTrue(session.stopAttempted)
            assertEquals(Phase.DONE,session.latest.phase)
        }
    }

    @Test fun crossJustAfterSixSecondsStillControlsBothBurstsInManualMode() {
        // Replay the ordering in the 0.6.0 recording. Cross was held about 0.45 s
        // after the old timer had already requested a single landing burst.
        for (mode in listOf(CycleMode.MANUAL,CycleMode.TIMED)) {
            val r=Rig(TriggerSession(Tuning(),mode))
            r.play(pad={t->when {
                t<3000L -> r.first(t)
                t in 8640L..13200L -> Pad(crossAt=8640,crossHeld=true)
                else -> Pad()
            }},tick={ if (now==20000L) cancelled=true })
            if (mode==CycleMode.MANUAL) {
                assertEquals(LandCause.CROSS,r.session.log.landCause)
                assertEquals(listOf(8640L,9680L),r.times(2).chunked(25).map { it.first() })
                assertEquals(Phase.VERIFY,r.states[20000L]!!.phase)
                r.stopOnlyFrom(20040L)
            } else {
                assertEquals(LandCause.TIMER,r.session.log.landCause)
                assertEquals(listOf(8200L),r.times(2).chunked(25).map { it.first() })
                r.stopOnlyFrom(13200L)
            }
        }
    }

    @Test fun manualRunOutlastsSetupAndBothOldDeadlinesThenWaitsForPilot() {
        val r=Rig(TriggerSession(Tuning()))
        assertEquals(CycleMode.MANUAL,r.session.mode)
        r.play(pad={t->when {
            t<3000 -> r.first(t)
            t==62000L -> Pad(r2=1f)
            t==62200L -> Pad(crossAt=62200,crossHeld=true)
            t in 65000L..96000L -> Pad(r2=1f,triangleAt=65000)
            else -> Pad()
        }},tick={ if (now==102160L) cancelled=true })
        assertEquals(25,r.times(1).size)
        assertEquals(Phase.ACTIVE,r.states[62000L]!!.phase)
        assertNotEquals(Channels(),r.states[62000L]!!.channels)
        assertEquals(59800L,r.states[62000L]!!.elapsedMs)
        assertEquals(0L,r.states[62000L]!!.remainingMs)
        assertEquals(List(25){62200L+it*40},r.times(2))
        assertTrue(r.frames.filter { it.first in 63200L until 102200L }
            .all { it.second.contentEquals(Wire.frame(Channels())) })
        assertEquals(Phase.VERIFY,r.states[102160L]!!.phase)
        assertEquals(39960L,r.states[102160L]!!.elapsedMs)
        assertEquals(0,r.session.confirmed)
        r.stopOnlyFrom(102200L)
    }

    @Test fun manualLateConfirmationAllowsAnotherManualRunAndCleanExit() {
        val r=Rig(TriggerSession(Tuning()))
        r.play(pad={t->when {
            t<6000 -> r.first(t)
            t in 17280L..17440L -> Pad(rightY=-.70f)
            t in 17600L..18440L -> Pad(triangleAt=17600)
            t==34200L -> Pad(crossAt=34200)
            else -> Pad()
        }},tick={out->when(now) {
            15640L,45640L -> {
                assertEquals(Phase.VERIFY,out.phase)
                assertTrue(session.respond(out))
            }
            46000L -> {
                assertEquals(Phase.STANDBY,out.phase)
                assertTrue(session.respond(out))
            }
        }})
        assertEquals(2,r.session.confirmed)
        assertEquals(0L,r.states[18200L]!!.elapsedMs)
        assertEquals(listOf(4160L,34200L),r.times(2).chunked(25).map { it.first() })
        assertFalse(r.session.stopAttempted)
        assertTrue(r.times(4).isEmpty())
    }

    @Test fun manualModeStillStopsOnCancellationOrFaultWhileActiveOrAwaitingCheck() {
        for (land in listOf(false,true)) for (fault in 0..3) {
            val r=Rig(TriggerSession(Tuning()))
            val at=36000L
            r.play(pad={ if (land || it<3000L) r.first(it) else Pad() },
                video={ it>=200 && (fault!=0 || it<at) },
                ui={fault!=1 || it<at},route={fault!=2 || it<at},
                tick={out->if (now==at-40L) {
                    assertEquals(if (land) Phase.VERIFY else Phase.ACTIVE,out.phase)
                    if (fault==3) cancelled=true
                }})
            assertEquals(if (land) 25 else 0,r.times(2).size)
            r.stopOnlyFrom(at)
        }
    }

    @Test fun twoBurstsRemainOneRequestWhetherConfirmedOrCutWithCircle() {
        // Relative times from the two 0.6.1 reports. No assumed drone feedback.
        for (confirmedByPilot in listOf(true,false)) {
            val r=Rig(TriggerSession(Tuning()))
            r.session.log.record(0,7070,7080,Wire.hello())
            val launch=2200L
            val cross=launch+if (confirmedByPilot) 19520L else 9600L
            r.play(pad={t->when {
                t<3000L -> r.first(t)
                t in cross until cross+1160 -> Pad(crossAt=cross,crossHeld=true)
                else -> Pad()
            }},tick={out->
                if (confirmedByPilot && (now==launch+23120 || now==launch+24000))
                    assertTrue(session.respond(out))
                if (!confirmedByPilot && now==launch+56200) cancelled=true
            })
            assertEquals(listOf(cross,cross+1040),r.times(2).chunked(25).map { it.first() })
            val report=r.session.log.summary(0)
            for (s in listOf("1 landing request","Land 25 + 25", "Mismatches  0"))
                assertTrue(report,s in report)
            if (confirmedByPilot) {
                assertEquals(1,r.session.confirmed)
                assertTrue(r.times(4).isEmpty())
                assertTrue(report,"Land to check  3.64 s" in report)
            } else {
                r.stopOnlyFrom(launch+56240)
                assertTrue(report,"Land to stop  46.64 s" in report)
            }
        }
    }

    @Test fun freshCrossAfterTwoBurstsCanRetryWithoutAcceptingOldChecksOrRestoringLift() {
        val r=Rig(TriggerSession(Tuning()))
        r.session.log.record(0,7070,7080,Wire.hello())
        var firstCheck:TriggerOutput?=null
        r.play(pad={t->when {
            t<3000 -> r.first(t)
            t in 11800L..13000L -> Pad(crossAt=11800,crossHeld=true)
            t==15160L -> Pad(crossAt=15151) // Quick tap between sender samples.
            t in 16200L..16400L -> Pad(r2=1f,triangleAt=16200)
            t in 16800L..18560L -> Pad(crossAt=16800,crossHeld=true)
            else -> Pad()
        }},tick={out->when(now) {
            15120L -> {
                firstCheck=out
                assertEquals(1,out.landAttempt)
                assertTrue(session.respond(out)) // A concurrent tap must win over this reply.
            }
            15160L,16800L -> {
                assertEquals(Phase.LAND,out.phase)
                assertEquals(0L,out.elapsedMs)
                assertFalse(session.respond(firstCheck!!))
            }
            16520L -> {
                assertEquals(Phase.VERIFY,out.phase)
                assertEquals(2,out.landAttempt)
                assertFalse(session.respond(firstCheck!!))
            }
            19120L -> {
                assertEquals(Phase.VERIFY,out.phase)
                assertEquals(3,out.landAttempt)
                assertTrue(session.respond(out))
            }
            19320L -> assertTrue(session.respond(out))
        }})
        assertEquals(listOf(11800L,12840L,15160L,16800L,17840L),r.times(2).chunked(25).map{it.first()})
        assertEquals(125,r.times(2).size)
        assertEquals(25,r.times(1).size)
        assertTrue(r.frames.filter { it.first>=11800 }.all { (_,p)->(6..9).all { p[it]==128.toByte() } })
        assertEquals(1,r.session.confirmed)
        assertTrue(r.times(4).isEmpty())
        val report=r.session.log.summary(0)
        for (s in listOf("3 landing requests","Last retry +14.60 s","5 bursts","Land 125 total","Mismatches  0"))
            assertTrue(report,s in report)
    }

    @Test fun pressDuringLandingCannotQueueOrRepeatEvenWhenHeldThroughTheCheck() {
        val r=Rig(TriggerSession(Tuning()))
        r.play(pad={t->when {
            t<5120 -> r.first(t)
            t<6480 -> Pad(crossAt=5120,crossHeld=true)
            t<7000 -> Pad()
            t<7400 -> Pad(crossAt=6760,crossHeld=true) // Stale edge.
            t<8000 -> Pad()
            else -> Pad(crossAt=8000,crossHeld=true)
        }},tick={ if(now==16800L) cancelled=true })
        assertEquals(listOf(4160L,8000L,9040L),r.times(2).chunked(25).map{ it.first() })
        assertEquals(2,r.states[16800]!!.landAttempt)
        r.stopOnlyFrom(16840L)
    }

    @Test fun emergencyAndFaultsOverrideRetriesAndTimedBackupNeverMoves() {
        for (fault in 0..3) {
            val mode=if (fault==0) CycleMode.TIMED else CycleMode.MANUAL
            val r=Rig(TriggerSession(Tuning(),mode))
            r.play(pad={t->if (t<8400L) r.first(t) else Pad(crossAt=8400,crossHeld=true)},
                video={it>=200 && (fault!=1 || it<8640)},
                ui={fault!=2 || it<8640},
                tick={if (fault==3 && now==8600L) cancelled=true})
            assertEquals(2,r.states[8400]!!.landAttempt)
            assertEquals(Phase.LAND,r.states[8400]!!.phase)
            r.stopOnlyFrom(if (fault==0) 9160L else 8640L)
            assertEquals(0,r.session.confirmed)
        }
    }

    @Test fun fastCameraAndLateCameraBothGateTheFirstControlAndStickPrompt() {
        for (ready in listOf(200L,2440L,8000L)) {
            val r=Rig()
            r.play(pad={Pad()},video={it>=ready})
            assertEquals(ready,r.frames.first().first)
            assertEquals(ready+1000,r.states.entries.first {it.value.phase == Phase.CHECK_STICK}.key)
            assertEquals(ready+30000,r.now)
            assertTrue(r.frames.all { it.second.contentEquals(Wire.frame(Channels())) })
        }
    }

    @Test fun noFramesNoOutputAndNoLateRestart() {
        val r=Rig()
        r.play(video={it>=10000L})
        assertEquals(10000L,r.now)
        assertTrue(r.frames.isEmpty())
        assertThrows(IllegalStateException::class.java){r.play()}
    }

    @Test fun cameraBreakBeforeReadyRestartsNeutralCheck() {
        val r=Rig()
        r.play(video={it>=200 && it !in 840L..1120L})
        assertEquals(2160L,r.states.entries.first {it.value.phase==Phase.CHECK_STICK}.key)
        assertFalse(r.session.requested)
    }


    @Test fun threeConfirmedRunsThenExitOrAccidentalButtonNeverCreatesRunFour() {
        // Same relative launch, landing and check times as the pilot's report.
        val launches=listOf(2200L,20200L,36200L)
        val lands=listOf(12320L,29040L,45040L)
        val checks=listOf(17280L,33520L,49040L)
        for (accidental in listOf(false,true)) {
            val r=Rig(TriggerSession(Tuning()))
            r.session.log.record(0,7070,7080,Wire.hello())
            var before:TriggerOutput?=null
            r.play(pad={ t->
                val i=launches.indexOfLast { t >= it-920L }
                when {
                    i<0 -> Pad()
                    t<launches[i]-720L -> Pad(rightX=.75f)
                    t in launches[i]-600L..launches[i]+240L -> Pad(triangleAt=launches[i]-600L)
                    t in lands[i]..lands[i]+1160L -> Pad(crossAt=lands[i],crossHeld=true)
                    else -> Pad()
                }
            },tick={ out->
                if (now+40 in checks) {
                    assertEquals(Phase.VERIFY,out.phase)
                    assertTrue(session.respond(out))
                }
                when (now) {
                    49360L -> {
                        assertEquals(Phase.STANDBY,out.phase)
                        assertEquals(3,session.confirmed)
                        before=out
                        assertTrue(session.respond(out))
                        if (accidental) assertTrue(session.requestStop(StopOrigin.BUTTON))
                    }
                    49400L -> assertEquals(Phase.STOPPING,out.phase)
                    51000L -> {
                        assertEquals(Phase.CHECK_STOP,out.phase)
                        assertEquals(StopOrigin.BUTTON,out.stopOrigin)
                        assertEquals(3,out.round)
                        assertTrue(session.respond(out))
                    }
                    52000L -> {
                        assertEquals(Phase.CHECK_LINK,out.phase)
                        assertFalse(session.respond(before!!))
                        assertTrue(session.respond(out))
                    }
                }
            })
            assertEquals(3,r.session.confirmed)
            assertEquals(75,r.times(1).size)
            assertEquals(150,r.times(2).size)
            assertEquals(if (accidental) List(24){49400L+it*40} else emptyList<Long>(),r.times(4))
            assertEquals("Session ended",r.session.reason)
            assertEquals(if (accidental) "Session included emergency stop" else "Session ended",r.session.log.headline())
            val report=r.session.log.summary(511)
            for (s in listOf("3 / 3","Cross +10.12 s","Land to check  4.96 s","Checked +13.32 s",
                "Checked +12.84 s","Mismatches  0")) assertTrue(report,s in report)
            if (accidental) assertTrue(report,"Between runs  1" in report && "Last via Stop button" in report)
            assertFalse("Run 4" in report)
        }
    }

    @Test fun circleDuringLiftKeepsTheOriginalSocketAndRequiresAllNewInputs() {
        val r=Rig(TriggerSession(Tuning()))
        r.loopback { send->
            r.play(pad={t->when {
                t in 3240L..4480L -> Pad(r2=1f)
                t in 4520L..5360L -> Pad(rightY=1f,triangleAt=4520L)
                t in 5760L..6680L -> Pad(triangleAt=5760L) // No fresh stick check yet.
                t in 10160L..10400L -> Pad(crossAt=10160,crossHeld=true)
                else -> r.twice(t)
            }},tick={out->when (now) {
                3560L -> {
                    assertNotEquals(Channels(),out.channels)
                    assertTrue(session.requestStop(StopOrigin.CIRCLE))
                }
                3840L -> {
                    assertEquals(Phase.STOPPING,out.phase)
                    assertFalse(session.respond(out))
                    assertTrue(session.requestStop(StopOrigin.BUTTON)) // Coalesce during the burst.
                }
                4680L,5640L -> {
                    assertEquals(Phase.CHECK_STOP,out.phase)
                    assertEquals(StopOrigin.CIRCLE,out.stopOrigin)
                    assertTrue(session.respond(out))
                }
                5440L -> assertEquals(0,session.confirmed)
                5720L -> {
                    assertEquals(Phase.CHECK_LINK,out.phase)
                    assertTrue(session.respond(out,PilotChoice.NO_RAPID_BLINK))
                }
                7000L -> assertTrue(session.respond(out,PilotChoice.NO_RAPID_BLINK))
                11640L -> {
                    assertEquals(Phase.VERIFY,out.phase)
                    assertTrue(session.respond(out))
                }
                12000L -> assertTrue(session.respond(out))
            }},send=send)
        }
        assertEquals(List(24){3600L+40*it},r.times(4))
        assertTrue(r.frames.filter { it.first in 4560L until 8200L }.all { it.second.contentEquals(Wire.frame(Channels())) })
        assertEquals(listOf(2200L,8200L),r.times(1).chunked(25).map{it.first()})
        assertEquals(25,r.times(2).size)
        assertEquals(2,r.session.confirmed)
        assertEquals(0,r.session.terminalStopSends)
        assertTrue(r.frames.zipWithNext().all { (a,b) -> b.first-a.first==40L })
        val report=r.session.log.summary(100)
        for (s in listOf("2 / 2","Emergency stop +1.40 s","Run 2   ·   Cross","Stop  24","Mismatches  0"))
            assertTrue(report,s in report)
    }

    @Test fun aSecondEmergencyRequiresNewConfirmationAndBlocksMotionUntilThen() {
        val r=Rig(TriggerSession(Tuning()))
        r.session.log.record(0,7070,7080,Wire.hello())
        var old:TriggerOutput?=null
        r.play(pad={ t->when {
            t in 6040L until 40000L -> Pad(r2=.9f,crossAt=t,crossHeld=true,triangleAt=t)
            else -> r.twice(t)
        }},tick={out->when(now){
            5640L -> {
                assertTrue(session.respond(out))
                assertTrue(session.requestStop(StopOrigin.CIRCLE))
            }
            6800L -> {
                old=out
                assertEquals(Phase.CHECK_STOP,out.phase)
                assertEquals(0,session.confirmed)
                assertTrue(session.requestStop(StopOrigin.BUTTON))
                assertFalse(session.respond(out))
            }
            40600L -> {
                assertEquals(Phase.CHECK_STOP,out.phase)
                assertEquals(2,out.stopId)
                assertFalse(session.respond(old!!))
                assertTrue(session.respond(out))
            }
            41000L -> assertTrue(session.respond(out))
        }})
        assertEquals(1,r.session.confirmed)
        assertEquals(48,r.session.stopSends)
        assertEquals(25,r.times(1).size)
        assertEquals(25,r.times(2).size)
        assertTrue(r.frames.filter{it.first>=7800L}.all{it.second.contentEquals(Wire.frame(Channels()))})
        assertTrue("Pilot stops  2" in r.session.log.summary(0))
    }

    @Test fun losingVideoRouteUiOrFocusDuringStopOrCheckAlwaysEndsTheSession() {
        for (at in listOf(3960L,5040L)) for (fault in 0..3) {
            val r=Rig(TriggerSession(Tuning()))
            r.play(pad=r::twice,video={it>=200 && (fault!=0 || it<at)},
                route={fault!=1 || it<at},ui={fault!=2 || it<at},
                tick={if (now==3560L) assertTrue(session.requestStop(StopOrigin.CIRCLE))
                    if (now==at-40L && fault==3) cancelled=true})
            assertEquals(24,r.session.terminalStopSends)
            assertEquals(List(24){at+40*it},r.times(4).takeLast(24))
            assertEquals(Phase.DONE,r.session.latest.phase)
            assertEquals(0,r.session.confirmed)
            assertEquals(25,r.times(1).size)
        }
    }

    @Test fun stopWriteFailureCannotReturnToStandbyOrHideAFailedFinalStop() {
        val r=Rig(TriggerSession(Tuning()))
        assertThrows(java.io.IOException::class.java) {
            r.play(tick={ if(now==3560L) assertTrue(session.requestStop(StopOrigin.BUTTON)) },
                send={if(r.now>=3680L) throw java.io.IOException("Socket unavailable")})
        }
        assertTrue(r.session.stopAttempted)
        assertEquals(2,r.session.stopSends)
        assertEquals(0,r.session.terminalStopSends)
        assertEquals(Phase.DONE,r.session.latest.phase)
        assertEquals(0,r.session.confirmed)
    }

    @Test fun manualLandingFailureWithLiveVideoAndRapidBlinkCannotLaunchAgain() {
        // Reconstruct the reported offsets, not an actual wire capture. The middle retry
        // times, trigger timing, spacing between runs and camera cadence are synthetic.
        for (blink in listOf(true,false)) {
            val r=Rig(TriggerSession(Tuning()))
            val first=2200L
            val second=18200L
            val third=70200L
            val cross=listOf(first+9080,second+10160,second+16000,second+22000,second+30000,second+38040)
            r.session.log.record(0,7070,7080,Wire.hello())
            r.play(pad={ t->
                val press=cross.lastOrNull { t in it..it+1120L }
                val launch=listOf(first,second,third).lastOrNull { t >= it-920L }
                when {
                    press!=null -> Pad(crossAt=press,crossHeld=true)
                    launch==null -> Pad()
                    t<launch-720L -> Pad(rightX=.75f)
                    t in launch-600L..launch+240L -> Pad(triangleAt=launch-600L)
                    t in second+1200L..second+4800L -> Pad(r2=.8f)
                    else -> Pad()
                }
            },tick={out->when(now) {
                first+13200L-40L -> assertTrue(session.respond(out))
                second+44320L-40L -> assertTrue(session.requestStop(StopOrigin.CIRCLE))
                second+48000L-40L -> {
                    assertEquals(Phase.CHECK_STOP,out.phase)
                    assertTrue(session.respond(out))
                }
                67200L -> {
                    assertEquals(Phase.CHECK_LINK,out.phase)
                    assertFalse(session.respond(out,PilotChoice.NEVER_SPUN))
                    if (!blink) assertTrue(session.respond(out,PilotChoice.NO_RAPID_BLINK))
                }
                third+2000L -> if (blink) {
                    assertEquals(Phase.CHECK_LINK,out.phase)
                    assertTrue(session.respond(out,PilotChoice.RAPID_BLINK))
                }
                third+6600L-40L,third+8360L-40L -> assertTrue(session.requestStop(StopOrigin.BUTTON))
                third+11080L-40L -> {
                    assertEquals(Phase.CHECK_STOP,out.phase)
                    assertTrue(session.respond(out,PilotChoice.NEVER_SPUN))
                }
            }},send={
                r.session.log.decodedFrames=(r.now/120).toInt()
                r.session.log.record(r.now,7060,7080,it)
            })
            assertEquals(300,r.times(2).size)
            assertEquals(250,r.times(2).count { it>second })
            assertEquals(2,r.session.confirmed)
            assertEquals(0,r.session.terminalStopSends)
            val report=r.session.log.summary(718)
            for (v in listOf("5 landing requests","Last retry +38.04 s","Land 250 total","Lift 91",
                "Last lift to Land  5.36 s","Emergency stop +44.32 s","new video frames",
                "Stopped after Land  1","After emergency  1","Mismatches  0")) assertTrue(report,v in report)
            if (blink) {
                assertEquals(50,r.times(1).size)
                assertEquals(24,r.times(4).size)
                assertTrue(r.frames.filter { it.first>63440L }.all { it.second.contentEquals(Wire.frame(Channels())) })
                assertEquals("Rapid blinking reported after stop",r.session.reason)
                assertFalse("Run 3" in report)
            } else {
                // Alternate branch: even if the pilot sees no rapid blinking, a third
                // attempt that never spins must not count as a third completed run.
                assertEquals(75,r.times(1).size)
                assertEquals(72,r.times(4).size)
                assertEquals("No motor start observed",r.session.log.headline())
                for (v in listOf("2 / 3","No spin reported","Stop 48","Since last stop  6.76 s",
                    "Pilot stops  3","Stop checks  2")) assertTrue(report,v in report)
            }
        }
    }

    @Test fun noSpinObservationRequiresCurrentCenteredMotorCheckAndCannotCancelAStop() {
        for (emergency in listOf(true,false)) {
            val r=Rig(TriggerSession(Tuning()))
            r.session.log.record(0,7070,7080,Wire.hello())
            r.play(pad={if (it==5400L) Pad(l2=1f) else r.first(it)},tick={out->when (now) {
                3640L -> assertFalse(session.respond(out,PilotChoice.NEVER_SPUN))
                5360L -> assertTrue(session.respond(out,PilotChoice.NEVER_SPUN))
                5600L -> {
                    assertEquals(Phase.VERIFY,out.phase)
                    assertTrue(session.respond(out,PilotChoice.NEVER_SPUN))
                    if (emergency) assertTrue(session.requestStop(StopOrigin.CIRCLE))
                }
                6800L -> {
                    assertEquals(Phase.CHECK_STOP,out.phase)
                    assertTrue(session.respond(out))
                }
                7000L -> assertTrue(session.respond(out))
            }})
            assertEquals(if (emergency) 24 else 0,r.session.stopSends)
            assertEquals(if (emergency) 1 else 0,r.session.confirmed)
            assertEquals(!emergency,"No spin reported" in r.session.log.summary(90))
        }
    }

    @Test fun linkCheckIgnoresStaleRepliesAndKeepsTheTimeoutAndFailurePaths() {
        for (fault in 0..2) {
            val r=Rig(TriggerSession(Tuning()))
            var old:TriggerOutput?=null
            r.play(pad=r::twice,video={it>=200L && (fault!=1 || it<8000L)},tick={out->when (now) {
                3560L -> assertTrue(session.requestStop(StopOrigin.CIRCLE))
                4800L -> assertTrue(session.respond(out))
                5000L -> {
                    old=out
                    assertEquals(Phase.CHECK_LINK,out.phase)
                    if (fault==2) {
                        assertTrue(session.respond(out,PilotChoice.NO_RAPID_BLINK))
                        assertTrue(session.requestStop(StopOrigin.CIRCLE))
                    }
                }
                6200L -> if (fault==2) assertTrue(session.respond(out))
                6880L -> {
                    assertEquals(Phase.CHECK_LINK,out.phase)
                    if (fault==2) assertFalse(session.respond(old!!,PilotChoice.NO_RAPID_BLINK))
                }
            }})
            assertEquals(25,r.times(1).size)
            assertEquals(if(fault==1) 24 else 0,r.session.terminalStopSends)
            if (fault!=1) assertEquals("Idle session ended",r.session.reason)
        }
    }

    @Test fun onePilotReconnectUsesVideoSocketAndStillRequiresLightStickAndNewTriangle() {
        val r = Rig(TriggerSession(Tuning()))
        val calls = mutableListOf<Long>()
        var prior: TriggerOutput? = null
        r.loopback { send ->
            val video = r.hello
            r.hello = {
                calls.add(r.now)
                assertArrayEquals(Wire.hello(),it)
                video(it)
            }
            r.play(pad={ t -> when (t) {
                in 5520L..5600L -> Pad(r2=.6f)
                in 5920L..6120L -> Pad(rightX=.7f)
                in 6320L..7120L -> Pad(triangleAt=6320L)
                in 9960L..10200L -> Pad(crossAt=9960L,crossHeld=true)
                else -> r.twice(t)
            }}, tick={ out -> when (now) {
                3560L -> assertTrue(session.requestStop(StopOrigin.CIRCLE))
                4800L -> {
                    assertFalse(session.respond(out,PilotChoice.RECONNECT))
                    assertTrue(session.respond(out))
                }
                5120L,6200L -> {
                    assertTrue(out.reconnectWaitMs > 0)
                    assertFalse(session.respond(out,PilotChoice.RECONNECT))
                }
                6240L -> assertEquals(Phase.CHECK_LINK,out.phase)
                7160L -> {
                    prior = out
                    assertTrue(session.respond(out,PilotChoice.RECONNECT))
                    assertFalse(session.respond(out,PilotChoice.RECONNECT))
                }
                7200L,8120L -> {
                    assertEquals(Phase.RECONNECTING,out.phase)
                    assertFalse(session.respond(out,PilotChoice.NO_RAPID_BLINK))
                    assertFalse(session.respond(out,PilotChoice.RECONNECT))
                }
                8600L -> {
                    assertEquals(Phase.RECHECK_LINK,out.phase)
                    assertFalse(session.respond(prior!!,PilotChoice.NO_RAPID_BLINK))
                    assertFalse(session.respond(out,PilotChoice.RECONNECT))
                    assertTrue(session.respond(out,PilotChoice.NO_RAPID_BLINK))
                }
                11600L -> { assertEquals(Phase.STANDBY,out.phase); assertTrue(session.respond(out)) }
            }},send=send)
        }
        assertEquals(List(3){7200L},calls)
        assertEquals(24,r.times(4).size)
        assertEquals(25,r.times(1).size)
        assertTrue(r.frames.filter { it.first > 4520 }.all { it.second.contentEquals(Wire.frame(Channels())) })
        assertTrue(r.frames.zipWithNext().all { (a,b) -> b.first-a.first == 40L })
        val report = r.session.log.summary(73)
        for (v in listOf("Packets sent  3","Mismatches  0","Controls  ${r.frames.size}",
            "Last stop to reconnect  2.68 s","No rapid blink reported after reconnect  1"))
            assertTrue(report,v in report)
    }

    @Test fun reconnectAllowsDeliberateNewRunOrCleanExitWithRapidBlink() {
        for (rapid in listOf(false,true)) {
            val r = Rig(TriggerSession(Tuning()))
            r.session.log.record(0,7070,7080,Wire.hello())
            val sends = mutableListOf<Long>()
            r.hello = { sends.add(r.now); r.session.log.record(r.now,7070,7080,it) }
            r.play(pad={ t -> when(t) {
                in 8160L..8360L -> Pad(rightX=.7f)
                in 8480L..9320L -> Pad(triangleAt=8480)
                in 11000L..11200L -> Pad(crossHeld=true,crossAt=11000)
                else -> r.first(t)
            }},tick={out -> when(now) {
                3560L -> assertTrue(session.requestStop(StopOrigin.BUTTON))
                4840L -> assertTrue(session.respond(out))
                6240L -> assertTrue(session.respond(out,PilotChoice.RECONNECT))
                7800L -> assertTrue(session.respond(out,if(rapid) PilotChoice.RAPID_BLINK else PilotChoice.NO_RAPID_BLINK))
                12520L,12920L -> assertTrue(session.respond(out))
            }})
            assertEquals(List(3){6280L},sends)
            assertEquals(if(rapid) listOf(2200L) else listOf(2200L,9080L),r.times(1).chunked(25).map{it.first()})
            assertEquals(if(rapid) 1 else 2,r.session.confirmed)
            assertEquals(24,r.session.stopSends)
            assertEquals(0,r.session.terminalStopSends)
        }
    }

    @Test fun noReconnectOnHeldControlsStaleChoicesOrLostLinkAndStopWinsMidBurst() {
        for (fault in 0..7) {
            val r = Rig(TriggerSession(Tuning()))
            var calls = 0
            r.hello = {
                calls++
                if (fault == 5) assertTrue(r.session.requestStop(StopOrigin.CIRCLE))
                if (fault == 6) throw java.io.IOException("No video socket")
            }
            fun simulate() = r.play(pad={ t -> if(fault==0 && t==6280L) Pad(l2=.8f) else r.first(t) },
                video={it>=200L && (fault!=1 || it<6280L)},
                ui={fault!=2 || it<6280L},route={fault!=3 || it<6280L},tick={out -> when(now) {
                    3560L -> assertTrue(session.requestStop(StopOrigin.CIRCLE))
                    4800L -> assertTrue(session.respond(out))
                    6240L -> {
                        assertTrue(session.respond(out,PilotChoice.RECONNECT))
                        if(fault==4) assertTrue(session.requestStop(StopOrigin.BUTTON))
                        if(fault==7) cancelled=true
                    }
                    7600L,8000L -> assertTrue(session.respond(out))
                }})
            if(fault==6) assertThrows(java.io.IOException::class.java){simulate()} else simulate()
            assertEquals(if(fault in 5..6) 1 else 0,calls)
            assertEquals(25,r.times(1).size)
            assertEquals(if(fault==0) 24 else 48,r.session.stopSends)
            assertEquals(if(fault in listOf(1,2,3,6,7)) 24 else 0,r.session.terminalStopSends)
        }
    }

    private fun Rig.loopback(body: ((ByteArray) -> Unit) -> Unit) {
        val r=this
        val local=InetAddress.getByName("127.0.0.1")
        val sender=MotorSender(local,r.session.log){r.now}
        DatagramSocket(7080,local).use { rx ->
            rx.soTimeout=1000
            fun send(socket:DatagramSocket,bytes:ByteArray) {
                sender.send(socket,bytes)
                val packet=DatagramPacket(ByteArray(64),64)
                rx.receive(packet)
                assertEquals(local,packet.address)
                assertEquals(socket.localPort,packet.port)
                assertArrayEquals(bytes,packet.data.copyOf(packet.length))
            }
            DatagramSocket(7070,local).use { camera ->
                DatagramSocket(7060,local).use { control ->
                    send(camera,Wire.hello())
                    hello = { send(camera,it) }
                    body { send(control,it) }
                }
            }
        }
    }

    @Test fun twoCyclesOneHelloAndOneControlSocketWithExplicitIdleExit() {
        val r=Rig()
        r.loopback { send->
            r.play(pad=r::twice, tick={out->
                if(now==5640L || now==15640L) {
                    assertEquals(Phase.VERIFY,out.phase)
                    assertTrue(session.respond(out))
                }
                if(now==16000L) {
                    assertEquals(Phase.STANDBY,out.phase)
                    assertTrue(session.respond(out))
                }
            },send=send)
        }
        assertEquals(2,r.session.confirmed)
        assertEquals("Session ended",r.session.reason)
        assertEquals(50,r.times(1).size)
        assertEquals(50,r.times(2).size)
        assertEquals(listOf(2200L,8200L),r.times(1).chunked(25).map { it.first() })
        assertEquals(listOf(4160L,14200L),r.times(2).chunked(25).map { it.first() })
        assertTrue(r.frames.zipWithNext().all{(a,b)->b.first-a.first==40L})
        assertTrue(r.frames.filter{it.first in 5160L..8160L}.all{it.second.contentEquals(Wire.frame(Channels()))})
        assertTrue(r.times(4).isEmpty())
        assertFalse(r.session.stopAttempted)
        val report=r.session.log.summary(173)
        for (s in listOf("2 / 2","Run 1","Cross +1.96 s","Run 2","6 s timer +6.00 s",
                "Takeoff  50","Land  50","Stop  0","Mismatches  0"))
            assertTrue(report,s in report)
        assertEquals("Session ended",r.session.log.headline())
    }

    @Test fun noConfirmationOrLateConfirmationStopsEvenIfTriangleWasPressed() {
        for (late in listOf(false,true)) {
            val r=Rig()
            r.play(pad={ t->if(t>5100 && !late) Pad(triangleAt=5100) else r.first(t) },tick={out->
                if(now==9120L && late) assertTrue(session.respond(out))
            })
            r.stopOnlyFrom(9160L)
            assertEquals(25,r.times(1).size)
            assertEquals(0,r.session.confirmed)
        }
    }

    @Test fun sustainedCrossAllowsOnlyOneExtraBurstWithinTheOriginalDeadline() {
        for (release in listOf(5240L,8000L,Long.MAX_VALUE)) {
            val r=Rig()
            r.play(pad={ t -> if (t in 4160L until release) Pad(crossAt=4160,crossHeld=true) else r.first(t) })
            assertEquals(25,r.times(1).size)
            assertEquals(List(25){4160L+it*40} + List(25){5200L+it*40},r.times(2))
            assertTrue(r.frames.single{it.first==5160L}.second.contentEquals(Wire.frame(Channels())))
            assertEquals(LandStep.SECOND,r.states[5200L]!!.landStep)
            assertEquals(Phase.VERIFY,r.states[6200L]!!.phase)
            assertEquals(2960L,r.states[6200L]!!.remainingMs)
            assertEquals("Motor stop unconfirmed",r.session.reason)
            assertTrue("Land bursts  2" in r.session.log.summary(0))
            r.stopOnlyFrom(9160L)
        }
    }

    @Test fun releasedOrConflictingInputCannotQueueASecondLanding() {
        for (at in listOf(4240L,5160L,5200L)) for (cancel in listOf(
            Pad(), Pad(l2=.5f), Pad(crossAt=4160,crossHeld=true,r2=1f), Pad(crossAt=4160,crossHeld=true,rightX=.8f))) {
            val r=Rig()
            r.play(pad={ t -> when {
                t==at -> cancel
                t>=4160L -> Pad(crossAt=4160,crossHeld=true)
                else -> r.first(t)
            }})
            assertEquals(25,r.times(2).size)
            r.stopOnlyFrom(9160L)
        }
        for (down in listOf(8200L,8240L,8280L)) {
            val r=Rig()
            r.play(pad={t -> when {
                t<3500 -> r.first(t)
                t>=down -> Pad(crossAt=down,crossHeld=true)
                else -> Pad()
            }})
            assertEquals(25,r.times(2).size)
            assertEquals(8200L,r.times(2).first())
            r.stopOnlyFrom(13200L)
        }
    }

    @Test fun stopOrVideoLossOverridesEitherBurstAndTheSeparator() {
        for (at in listOf(5000L,5160L,5200L,5560L)) for (cut in listOf(true,false)) {
            val r=Rig()
            r.play(pad={t-> if(t>=4160L) Pad(crossAt=4160,crossHeld=true) else r.first(t)},
                video={ it>=200 && (cut || it<at) },
                tick={ if(cut && now==at-40L) cancelled=true })
            assertTrue(r.times(2).all { it<at })
            r.stopOnlyFrom(at)
        }
    }

    @Test fun extraBurstStillRequiresConfirmationAndDoesNotCarryOverToTheNextRun() {
        val r=Rig()
        r.play(pad={t -> if (t in 4160L..5400L) Pad(crossAt=4160,crossHeld=true) else r.twice(t) },tick={out->
            when (now) {
                5160L, 5640L -> assertFalse(session.respond(out))
                6440L, 15640L -> {
                    assertEquals(Phase.VERIFY,out.phase)
                    assertTrue(session.respond(out))
                }
                16000L -> assertTrue(session.respond(out))
            }
        })
        assertEquals(2,r.session.confirmed)
        assertEquals(50,r.times(1).size)
        assertEquals(75,r.times(2).size)
        assertTrue(r.times(4).isEmpty())
        assertTrue(r.frames.filter { it.first in 6200L until 8200L }
            .all { it.second.contentEquals(Wire.frame(Channels())) })
        val lines=r.session.log.summary(0).lines().filter { it.startsWith("Run ") }
        assertTrue("2 bursts" in lines[0])
        assertFalse("2 bursts" in lines[1])
    }

    @Test fun noQueuedTakeoffWithHeldTriggerLeftStickOrInterruptedCheck() {
        for(mode in 0..3) {
            val r=Rig()
            r.play(pad={t->when{
                t<6000 -> r.first(t)
                mode==0 -> Pad(triangleAt=6000)
                mode==1 && t<6400 -> Pad(leftX=1f)
                mode==2 && t<6400 -> Pad(rightX=.8f,r2=.4f)
                mode==3 && t<6400 -> Pad(rightX=.8f)
                t<6640 -> Pad()
                mode==3 -> Pad()
                else -> Pad(triangleAt=6640)
            }},tick={out->if(now==5640L) assertTrue(session.respond(out))})
            assertEquals(1,r.session.confirmed)
            assertEquals(25,r.times(1).size)
            assertTrue(r.times(4).isEmpty())
            assertEquals("Idle session ended",r.session.reason)
            assertEquals(35680L,r.now)
        }
    }

    @Test fun staleOrDuplicatePilotResponseCannotConfirmAnotherCycle() {
        val r=Rig()
        var first:TriggerOutput?=null
        r.play(pad=r::twice,tick={out->
            if(now==2400L) assertFalse(session.respond(out))
            if(now==5640L) {
                first=out
                assertTrue(session.respond(out))
                assertFalse(session.respond(out))
            }
            if(now==15640L) {
                assertEquals(Phase.VERIFY,out.phase)
                assertFalse(session.respond(first!!))
            }
        })
        assertEquals(1,r.session.confirmed)
        r.stopOnlyFrom(19200L)
    }

    @Test fun offCenterConfirmationIsIgnoredAndCannotQueue() {
        val r=Rig()
        r.play(pad={if(it==5680L) Pad(l2=.8f) else r.first(it)},tick={out->
            if(now==5640L) assertTrue(session.respond(out))
        })
        assertEquals(0,r.session.confirmed)
        r.stopOnlyFrom(9160L)
    }

    @Test fun interruptionAlwaysWinsEvenOnTheTickOfConfirmationOrSecondLaunch() {
        for (whenLost in listOf(5680L,6200L,8200L,8320L,15240L)) for (fault in 0..2) {
            val r=Rig()
            r.play(pad=r::twice, video={it>=200 && (fault!=0 || it<whenLost)},
                ui={fault!=1 || it<whenLost},tick={out->
                    if(now==5640L) assertTrue(session.respond(out))
                    if(fault==2 && now==whenLost-40L) cancelled=true
                })
            r.stopOnlyFrom(whenLost)
            assertTrue(r.times(1).all{it<whenLost})
        }
    }

    @Test fun routeLossBetweenRunsAndFailedWriteOnSecondTakeoffAreTerminal() {
        val lost=Rig()
        lost.play(pad=lost::twice,route={it<6000},tick={out->
            if(now==5640L) assertTrue(session.respond(out))
        })
        lost.stopOnlyFrom(6120L)
        val failure=Rig()
        assertThrows(java.io.IOException::class.java) {
            failure.play(pad=failure::twice,tick={out->
                if(now==5640L) assertTrue(session.respond(out))
            },send={ if(failure.now==8200L && it[10].toInt()==1) throw java.io.IOException() })
        }
        failure.stopOnlyFrom(8200L)
        assertEquals(26,failure.times(1).size)
    }

    @Test fun manualDirectionUsesExistingSocketThenNeedsNewMotorLightStickAndLaunchChecks() {
        for (swap in listOf(false,true)) {
            val r = Rig(TriggerSession(Tuning(swapVertical=swap)))
            var previous: TriggerOutput? = null
            r.loopback { send ->
                r.hello = { fail("No camera handshake during direction check") }
                r.play(pad={ t -> when(t) {
                    in 6520L..6680L -> Pad(leftX=.9f) // Wrong stick never activates the gate
                    in 7000L..7400L -> Pad(rightX=-1f,rightY=-1f)
                    in 7760L..8000L -> Pad(rightX=.7f) // Before light check
                    in 8320L..9000L -> Pad(triangleAt=8320)
                    in 9200L..9400L -> Pad(rightX=.7f)
                    in 9600L..10320L -> Pad(triangleAt=9600)
                    11600L -> Pad(crossAt=t)
                    else -> r.first(t)
                }},tick={ out -> when(now) {
                    3560L -> assertTrue(session.requestStop(StopOrigin.CIRCLE))
                    4800L -> {
                        assertFalse(session.respond(out,PilotChoice.DIRECTION))
                        assertTrue(session.respond(out))
                    }
                    5680L -> assertFalse(session.respond(out,PilotChoice.RECONNECT))
                    6400L -> {
                        previous = out
                        assertTrue(session.respond(out,PilotChoice.DIRECTION))
                        assertFalse(session.respond(out,PilotChoice.RECONNECT))
                    }
                    6600L,6880L -> assertEquals(Phase.WAIT_DIRECTION,out.phase)
                    7040L -> {
                        assertEquals(Phase.DIRECTION,out.phase)
                        assertFalse(session.respond(out))
                        assertFalse(session.respond(previous!!,PilotChoice.NO_RAPID_BLINK))
                    }
                    7600L -> {
                        assertEquals(Phase.VERIFY_DIRECTION,out.phase)
                        assertFalse(session.respond(out,PilotChoice.NO_RAPID_BLINK))
                        assertFalse(session.respond(out,PilotChoice.NEVER_SPUN))
                        assertTrue(session.respond(out))
                    }
                    8120L -> {
                        assertTrue(out.directionChecked)
                        assertEquals(Phase.RECHECK_LINK,out.phase)
                        assertTrue(out.canTryRecovery)
                        assertTrue(session.respond(out,PilotChoice.NO_RAPID_BLINK))
                    }
                    9040L -> assertEquals(Phase.STANDBY,out.phase)
                    12800L,13000L -> assertTrue(session.respond(out))
                }},send=send)
            }
            assertEquals(24,r.times(4).size)
            assertEquals(listOf(2200L,10200L),r.times(1).chunked(25).map { it.first() })
            assertEquals(25,r.times(2).size)
            val motion = r.frames.filter { (_,p) -> (6..9).any { p[it]!=128.toByte() } }
            assertEquals(List(11){7000L+it*40},motion.map { it.first })
            motion.forEach { assertArrayEquals(Wire.frame(Channels(a=86,c=255)),it.second) }
            assertEquals(2,r.session.confirmed)
            val log=r.session.log.summary(131)
            for (value in listOf("Direction packets  11","Still checks  1","Right stick span  0.40 s","A 86–86","C 255–255","after movement  1","Lift 0","Mismatches  0"))
                assertTrue(log,value in log)
        }
    }

    @Test fun directionStopPriorityLossOfVideoTimeoutAndNoMovementExit() {
        for (fault in listOf("cancel","video","circle","timeout","idle","end","route")) {
            val r = Rig(TriggerSession(Tuning()))
            r.play(pad={ t -> if (fault !in listOf("idle","end") && t in 6880L..7280L) Pad(rightX=-1f) else r.first(t) },
                video={ it>=200 && (fault!="video" || it<7000) },
                route={ fault!="route" || it<7000 },tick={ out -> when(now) {
                    3560L -> assertTrue(session.requestStop(StopOrigin.CIRCLE))
                    4800L -> assertTrue(session.respond(out))
                    6400L -> assertTrue(session.respond(out,PilotChoice.DIRECTION))
                    6960L -> when(fault) {
                        "circle" -> assertTrue(session.requestStop(StopOrigin.BUTTON))
                        "cancel" -> cancelled=true
                        "end" -> assertTrue(session.respond(out))
                    }
                    8200L -> if (fault=="circle") {
                        assertEquals(Phase.CHECK_STOP,out.phase)
                        assertTrue(session.respond(out))
                    }
                    8440L -> if (fault=="circle") assertTrue(session.respond(out))
                }})
            val noMove = fault in listOf("idle","end")
            assertEquals(if (noMove) 24 else 48,r.times(4).size)
            assertEquals(25,r.times(1).size)
            assertTrue(r.times(2).isEmpty())
            if (fault !in listOf("timeout","idle","end")) assertEquals(7000L,r.times(4)[24])
            assertEquals(fault !in listOf("circle","idle","end"),r.session.stopAttempted)
            assertTrue(r.frames.filter { it.first>=7000 && fault!="timeout" }.all {
                it.second[10].toInt()==4 || it.second.contentEquals(Wire.frame(Channels()))
            })
        }
    }

    @Test fun twoRunReportThenFreshRightStickAndOptionalReconnectWithNoUnwantedLaunch() {
        // Use the reported launch-relative Cross, retry, check, stop and movement
        // times. The inter-run delay, middle retry and actual stick angles are synthetic.
        val first = 2200L
        val second = 31200L
        val cross = listOf(first+14480,first+20000,second+10560,second+14000,second+17720)
        val circle = second+23920
        val lastStop = circle+23*40
        val move = lastStop+19640
        val r = Rig(TriggerSession(Tuning()))
        var oldChoice: TriggerOutput? = null
        val requests = mutableListOf<Long>()
        r.loopback { send ->
            val hello = r.hello
            r.hello = {
                requests.add(r.now)
                assertArrayEquals(Wire.hello(),it)
                hello(it)
            }
            r.play(pad={ t ->
                val down = cross.lastOrNull { t in it..it+180 }
                val launch = if (t<second-920) first else second
                when {
                    down!=null -> Pad(crossAt=down,crossHeld=true)
                    t in launch-920 until launch-720 -> Pad(rightX=.75f)
                    t in launch-600..launch+240 -> Pad(triangleAt=launch-600)
                    t in first+8400..first+13000 || t in second+4880..second+7800 -> Pad(r2=.8f)
                    t in move until move+360 -> Pad(rightX=1f,rightY=.5f)
                    t in move+2400..move+3120 -> Pad(triangleAt=move+2400)
                    else -> Pad()
                }
            },tick={ out -> when(now) {
                first+26760-40 -> assertTrue(session.respond(out))
                circle-40 -> assertTrue(session.requestStop(StopOrigin.CIRCLE))
                second+31760-40 -> assertTrue(session.respond(out))
                move-440 -> assertTrue(session.respond(out,PilotChoice.DIRECTION))
                move+680 -> {
                    assertEquals(Phase.VERIFY_DIRECTION,out.phase)
                    assertTrue(session.respond(out))
                }
                move+800 -> {
                    assertTrue(out.directionChecked && out.canTryRecovery)
                    oldChoice = out
                    assertTrue(session.respond(out,PilotChoice.RECONNECT))
                }
                move+1960 -> {
                    assertEquals(Phase.RECHECK_LINK,out.phase)
                    assertFalse(out.directionChecked || out.canTryRecovery)
                    assertFalse(session.respond(oldChoice!!,PilotChoice.NO_RAPID_BLINK))
                    assertFalse(session.respond(out,PilotChoice.RECONNECT))
                }
                move+3400 -> assertTrue(session.respond(out,PilotChoice.RAPID_BLINK))
            }},send=send)
        }
        assertEquals(List(3){move+840},requests)
        assertEquals(listOf(first,second),r.times(1).chunked(25).map { it.first() })
        assertEquals(cross.flatMap { at -> List(25) { at+40*it } },r.times(2))
        assertEquals(List(24){circle+it*40},r.times(4))
        assertEquals(0,r.session.terminalStopSends)
        for ((at,frame) in r.frames.filter { it.first>lastStop }) {
            val ch = if (at in move until move+360) Channels(a=170,c=65) else Channels()
            assertArrayEquals("post-stop frame at $at",Wire.frame(ch),frame)
        }
        val log = r.session.log.summary(1044)
        for (field in listOf("Last stop to movement  19.64 s","Direction packets  9","Mismatches  0",
            "Last lift to Land  1.48 s","Last lift to Land  2.76 s","Packets sent  3","After emergency  1"))
            assertTrue(log,field in log)
    }

    @Test fun rightStickIsAvailableBeforeTheStartupHandshakeDelayExpires() {
        val r = Rig(TriggerSession(Tuning()))
        r.play(pad={ t -> if (t in 5560L..5960L) Pad(rightX=-1f) else r.first(t) },
            tick={ out -> when(now) {
                3560L -> assertTrue(session.requestStop(StopOrigin.CIRCLE))
                4800L -> assertTrue(session.respond(out))
                4920L -> {
                    assertTrue(out.reconnectWaitMs>0)
                    assertTrue(session.respond(out,PilotChoice.DIRECTION))
                }
                6080L -> assertTrue(session.respond(out))
                6160L -> {
                    assertTrue(out.directionChecked && out.reconnectWaitMs>0)
                    assertFalse(session.respond(out,PilotChoice.RECONNECT))
                    assertTrue(session.respond(out,PilotChoice.RAPID_BLINK))
                }
            }})
        assertEquals(24,r.times(4).size)
        assertEquals(25,r.times(1).size)
        assertEquals(List(11){5560L+40*it},r.frames.filter { it.second[6]!=128.toByte() }.map { it.first })
    }

    @Test fun aShortGestureCanBeRetriedOnlyAfterAnotherMotorCheckAndExplicitSelection() {
        val r = Rig(TriggerSession(Tuning()))
        var check: TriggerOutput? = null
        var previous: TriggerOutput? = null
        r.loopback { send ->
            r.hello = { fail("Right stick sends no handshake") }
            r.play(pad={ t -> when (t) {
                5480L -> Pad(rightX=.25f)
                in 5800L..5960L, in 6200L..6320L -> Pad(rightX=-1f) // no new selection yet
                in 6760L..7160L -> Pad(rightX=1f)
                else -> r.first(t)
            }},tick={ out -> when(now) {
                3560L -> assertTrue(session.requestStop(StopOrigin.CIRCLE))
                4800L -> assertTrue(session.respond(out))
                5200L -> assertTrue(session.respond(out,PilotChoice.DIRECTION))
                5640L -> {
                    check = out
                    assertEquals(Phase.VERIFY_DIRECTION,out.phase)
                    assertFalse(session.respond(out,PilotChoice.DIRECTION))
                    assertTrue(session.respond(out))
                }
                6440L -> {
                    previous = out
                    assertEquals(1,out.directionAttempt)
                    assertTrue(session.respond(out,PilotChoice.DIRECTION))
                }
                7280L -> {
                    assertEquals(2,out.directionAttempt)
                    assertFalse(session.respond(check!!))
                    assertTrue(session.respond(out))
                }
                7440L -> {
                    assertFalse(session.respond(previous!!,PilotChoice.RECONNECT))
                    assertFalse(session.respond(previous!!,PilotChoice.NO_RAPID_BLINK))
                    assertTrue(session.respond(out))
                }
            }},send=send)
        }
        assertEquals(24,r.times(4).size)
        assertEquals(25,r.times(1).size)
        val moves = r.frames.filter { it.second[6]!=128.toByte() }
        assertEquals(listOf(5480L)+List(11){6760L+40*it},moves.map { it.first })
        val report = r.session.log.summary(52)
        for (value in listOf("Direction packets  12","Still checks  2","A 170–170","Mismatches  0"))
            assertTrue(report,value in report)
    }

    @Test fun automaticReconnectSendsOnceOnTimeWithBothEarlyAndLateMotorChecks() {
        for (checked in listOf(4800L,6240L,7720L)) {
            val r=Rig(TriggerSession(Tuning(),autoReconnect=true))
            val times=mutableListOf<Long>()
            r.loopback { send ->
                val hello=r.hello
                r.hello={ times.add(r.now); assertArrayEquals(Wire.hello(),it); hello(it) }
                r.play(tick={out->
                    if (now==3560L) assertTrue(session.requestStop(StopOrigin.CIRCLE))
                    if (now==checked) {
                        assertEquals(Phase.CHECK_STOP,out.phase)
                        assertFalse(session.respond(out,PilotChoice.STOPPED_DIRECTION))
                        assertTrue(session.respond(out))
                    }
                    if (now==5000L && checked==4800L) {
                        assertTrue(out.autoPending)
                        assertFalse(session.respond(out,PilotChoice.NO_RAPID_BLINK))
                    }
                    if (now==6480L && checked==7720L) {
                        assertEquals(Phase.CHECK_STOP,out.phase)
                        assertTrue(out.handshakeSent)
                        assertFalse(session.respond(out,PilotChoice.DIRECTION))
                    }
                    if (now==8400L) {
                        assertEquals(Phase.RECHECK_LINK,out.phase)
                        assertTrue(out.handshakeSent && !out.autoPending)
                        assertFalse(session.respond(out,PilotChoice.RECONNECT))
                        assertTrue(session.respond(out,PilotChoice.RAPID_BLINK))
                    }
                },send=send)
            }
            assertEquals(List(3){6240L},times)
            assertEquals(1720L,times.first()-r.times(4).last())
            assertEquals(24,r.times(4).size)
            assertEquals(25,r.times(1).size)
            assertEquals(1,r.session.confirmed)
            assertTrue(r.frames.filter { it.first>4520 }.all { it.second.contentEquals(Wire.frame(Channels())) })
            val report=r.session.log.summary(55)
            for (field in listOf("Mismatches  0","Automatic reconnects  1","Last stop to reconnect  1.72 s"))
                assertTrue(report,field in report)
        }
    }

    @Test fun noLateAutomaticReconnectAfterConflictingInputFaultOrSessionEnd() {
        for (event in listOf("trigger","stick","video","ui","route","end","never","cancel")) {
            val r=Rig(TriggerSession(Tuning(),autoReconnect=true))
            r.play(pad={t -> when {
                t==6240L && event=="trigger" -> Pad(r2=1f)
                t==6240L && event=="stick" -> Pad(rightY=-1f)
                else -> r.first(t)
            }},video={ it>=200 && (event!="video" || it<6240) },
            ui={ event!="ui" || it<6240 },route={ event!="route" || it<6240 },tick={ out -> when(now) {
                3560L -> assertTrue(session.requestStop(StopOrigin.CIRCLE))
                4800L -> if (event!="never") assertTrue(session.respond(out))
                6200L -> when(event) {
                    "never" -> assertTrue(session.respond(out,PilotChoice.NEVER_SPUN))
                    "cancel" -> cancelled=true
                    "end" -> assertTrue(session.respond(out))
                }
                8600L -> {
                    assertEquals(Phase.CHECK_LINK,out.phase)
                    assertFalse(out.autoPending || out.handshakeSent)
                    assertTrue(session.respond(out))
                }
            }})
            assertEquals(25,r.times(1).size)
            assertEquals(if(event in listOf("trigger","stick","end","never")) 24 else 48,r.times(4).size)
        }
    }

    @Test fun anotherCircleSupersedesThePendingAutomaticHandshake() {
        val r=Rig(TriggerSession(Tuning(),autoReconnect=true))
        val times=mutableListOf<Long>()
        r.hello={times.add(r.now)}
        r.play(tick={out->when(now) {
            3560L,6200L -> assertTrue(session.requestStop(StopOrigin.CIRCLE))
            9440L -> assertTrue(session.respond(out))
            10200L -> assertTrue(session.respond(out))
        }})
        assertEquals(List(3){8880L},times)
        assertEquals(48,r.times(4).size)
        assertEquals(25,r.times(1).size)
    }

    @Test fun bothPostStopSequencesReachTheReceiverAndLogWithoutChanges() {
        val stock = dualCameraControls().map { it.second }
        val ends = (0 until stock.lastIndex).filter { stock[it][10].toInt()==4 && stock[it+1][10].toInt()!=4 }
        assertEquals(3,ends.size)
        for ((index,stop) in ends.takeLast(2).withIndex()) {
            val lead = listOf(64,25)[index]
            val count = listOf(22,11)[index]
            val expected = stock.drop(stop+1).take(lead+count+1)
            val r = Rig(TriggerSession(Tuning()))
            val firstNeutral = 4560L  // Tick immediately after the 24th local emergency packet
            val verify = firstNeutral + (lead+count+1)*Wire.PERIOD_MS
            r.loopback { send ->
                r.hello = { fail("Stock mode emitted a second handshake") }
                r.play(pad={ at ->
                    val i = ((at-firstNeutral)/Wire.PERIOD_MS).toInt()
                    if (i in lead until lead+count) {
                        val frame = expected[i]
                        // Inferred inputs, not a recording of physical stick positions.
                        Pad(rightX=((frame[6].toInt() and 255)-128)/42f,
                            rightY=(128-(frame[8].toInt() and 255))/127f)
                    } else r.first(at)
                }, tick={ out -> when(now) {
                    3560L -> assertTrue(session.requestStop(StopOrigin.CIRCLE))
                    4800L -> assertTrue(session.respond(out,PilotChoice.STOPPED_DIRECTION))
                    verify -> {
                        assertEquals(Phase.VERIFY_DIRECTION,out.phase)
                        assertEquals(count,out.gesture.size)
                        assertTrue(session.respond(out))
                    }
                    verify+160 -> assertTrue(session.respond(out,PilotChoice.RAPID_BLINK))
                }},send=send)
            }
            assertEquals(firstNeutral,r.times(4).last()+Wire.PERIOD_MS)
            val actual = r.frames.filter { it.first in firstNeutral until verify }
            val stream = java.io.ByteArrayOutputStream()
            r.session.log.trace.writeCsv(stream)
            val logged = stream.toString("UTF-8").lineSequence().drop(1)
                .filter { it.isNotBlank() && it.split(',')[1].toLong() in firstNeutral until verify }.toList()
            assertEquals(expected.size,actual.size)
            assertEquals(expected.size,logged.size)
            for ((i,frame) in expected.withIndex()) {
                assertArrayEquals("window $index packet $i",frame,actual[i].second)
                assertEquals(frame.joinToString("") { "%02x".format(it) },logged[i].substringAfterLast(','))
            }
            assertEquals(25,r.times(1).size)
            assertTrue("Mismatches  0" in r.session.log.summary(1))
        }
    }

    @Test fun oneExplicitStationaryCheckOpensLiveRightStickWithNoAutomaticMovement() {
        val r=Rig(TriggerSession(Tuning()))
        r.loopback { send ->
            r.hello={ fail("No automatic handshake in stock mode") }
            r.play(pad={t -> when(t) {
                in 5560L..5960L -> Pad(rightX=.5f,rightY=-1f)
                in 6120L..6800L -> Pad(triangleAt=6120)
                else -> r.first(t)
            }},tick={out->when(now) {
                3560L -> assertTrue(session.requestStop(StopOrigin.CIRCLE))
                4800L -> assertTrue(session.respond(out,PilotChoice.STOPPED_DIRECTION))
                4840L -> {
                    assertTrue(out.directionReady)
                    assertEquals(Phase.WAIT_DIRECTION,out.phase)
                }
                6960L -> {
                    assertEquals(Phase.VERIFY_DIRECTION,out.phase)
                    assertEquals(List(11){Channels(a=149,c=255)},out.gesture)
                    assertTrue("C 255–255" in out.lastGesture)
                    assertTrue(session.respond(out))
                }
                7120L -> assertTrue(session.respond(out,PilotChoice.RAPID_BLINK))
            }},send=send)
        }
        assertEquals(24,r.times(4).size)
        assertEquals(25,r.times(1).size)
        for ((at,p) in r.frames.filter{it.first>4520}) {
            val ch = if (at in 5560L..5960L) Channels(a=149,c=255) else Channels()
            assertArrayEquals(Wire.frame(ch),p)
        }
        assertTrue(r.session.log.summary(1).contains("Mismatches  0"))
    }
}

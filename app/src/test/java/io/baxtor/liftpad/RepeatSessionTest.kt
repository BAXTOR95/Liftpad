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
            })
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

    @Test fun twoCyclesOneHelloAndOneControlSocketWithExplicitIdleExit() {
        val r=Rig()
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
                    r.play(pad=r::twice, tick={out->
                        if(now==5640L || now==15640L) {
                            assertEquals(Phase.VERIFY,out.phase)
                            assertTrue(session.respond(out))
                        }
                        if(now==16000L) {
                            assertEquals(Phase.STANDBY,out.phase)
                            assertTrue(session.respond(out))
                        }
                    },send={send(control,it)})
                }
            }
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
        assertEquals("2 runs confirmed by you",r.session.log.headline())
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
}

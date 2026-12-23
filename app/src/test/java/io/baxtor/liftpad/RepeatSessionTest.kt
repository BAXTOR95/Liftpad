package io.baxtor.liftpad

import org.junit.Assert.*
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

/** Deterministic local time. The only network I/O in this test is loopback. */
class RepeatSessionTest {
    private class Rig {
        var now = 0L
        val session = TriggerSession(Tuning())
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
            in 1600L..2480L -> Pad(r2=1f)
            in 3560L..4400L -> Pad(l2=1f)
            else -> Pad()
        }
        fun twice(t:Long):Pad = when(t) {
            in 7280L..7440L -> Pad(rightY=-.70f)
            in 7600L..8440L -> Pad(r2=1f)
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
        for (s in listOf("2 / 2","Run 1","L2 hold +1.96 s","Run 2","6 s timer +6.00 s",
                "Takeoff  50","Land  50","Stop  0","Mismatches  0"))
            assertTrue(report,s in report)
        assertEquals("2 runs confirmed by you",r.session.log.headline())
    }

    @Test fun noConfirmationOrLateConfirmationStopsEvenIfR2WasPressed() {
        for (late in listOf(false,true)) {
            val r=Rig()
            r.play(pad={ t->if(t>5100 && !late) Pad(r2=1f) else r.first(t) },tick={out->
                if(now==9120L && late) assertTrue(session.respond(out))
            })
            r.stopOnlyFrom(9160L)
            assertEquals(25,r.times(1).size)
            assertEquals(0,r.session.confirmed)
        }
    }

    @Test fun noQueuedTakeoffWithHeldTriggerLeftStickOrInterruptedCheck() {
        for(mode in 0..3) {
            val r=Rig()
            r.play(pad={t->when{
                t<6000 -> r.first(t)
                mode==0 -> Pad(r2=1f)
                mode==1 && t<6400 -> Pad(leftX=1f)
                mode==2 && t<6400 -> Pad(rightX=.8f,r2=.4f)
                mode==3 && t<6400 -> Pad(rightX=.8f)
                t<6640 -> Pad()
                mode==3 -> Pad()
                else -> Pad(r2=1f)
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

package io.baxtor.liftpad

import org.junit.Assert.*
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

class MotorLogTest {
    @Test fun sameTotalsCanComeFromEitherACrossPressOrTheTimer() {
        // Two possible schedules with the same counts and an unconfirmed landing. These offsets are synthetic.
        // A few ms of scheduling jitter can add one packet to a fixed-duration phase.
        for (manual in listOf(true,false)) {
            val session = TriggerSession(Tuning(),CycleMode.TIMED)
            val launch = 14820L
            val landTick = launch + if (manual) 5960L else 6000L
            var now = 20L
            val log = session.log
            log.record(0,7070,7080,Wire.hello())
            session.run({now},{
                now += it
                if (now == landTick) now += 6L
                if (!manual && now == landTick+TriggerCycle.BACKUP_MS) now += 6L
            },{false},{true},{it>=7060L},{true},{
                Sample(when {
                    now in 12600L..13000L -> Pad(rightX=.7f)
                    now in (launch-600L)..(launch+300L) -> Pad(triangleAt=launch-600L)
                    manual && now in landTick..landTick+200L -> Pad(crossAt=landTick,crossHeld=true)
                    else -> Pad()
                },now)
            },{log.record(now,7060,7080,it)})
            val report = log.summary(174)
            for (s in listOf("Controls  493","Neutral before launch  194","Takeoff  25",
                "Land  25","Land bursts  1","Stop  24","Longest gap  46 ms","Mismatches  0","7.06 s","7.76 s"))
                assertTrue(report,report.contains(s))
            assertEquals(if (manual) LandCause.CROSS else LandCause.TIMER,log.landCause)
            assertTrue(report,report.contains(if (manual) "Cross" else "6 s timer"))
        }
    }

    @Test fun successfulSendsUseTwoPortsAndExplainExactlyOneCycle() {
        // Loopback only. Verify source ports, complete byte arrays and the report with a fake clock.
        val local = InetAddress.getByName("127.0.0.1")
        val run = TriggerSession(Tuning(),CycleMode.TIMED)
        var now = 20L
        val sender = MotorSender(local,run.log) { now }
        val times = mutableListOf<Long>()
        val flags = mutableListOf<Int>()
        DatagramSocket(7080,local).use { receiver ->
            receiver.soTimeout = 1500
            fun receive(port:Int): String {
                val p = DatagramPacket(ByteArray(100),100)
                receiver.receive(p)
                assertEquals(local,p.address)
                assertEquals(port,p.port)
                return p.data.take(p.length).joinToString("") { "%02x".format(it) }
            }
            DatagramSocket(7070,local).use { camera ->
                DatagramSocket(7060,local).use { control ->
                    now = 0L
                    sender.send(camera,Wire.hello())
                    now = 20L
                    assertEquals("cc5a01820236b7",receive(7070))
                    run.run({now},{now+=it},{false},{true},{it>=7060L},{true},{
                        Sample(when (now) {
                            in 12100L..12220L -> Pad(rightY=.65f)
                            in 12460L..13180L -> Pad(triangleAt=12460L)
                            in 15500L..15900L -> Pad(crossAt=15500L,crossHeld=true)
                            else -> Pad()
                        }, now)
                    },{
                        sender.send(control,it)
                        val received = receive(7060)
                        assertTrue(received in listOf("cc5a018309668080808000009974","cc5a018309668080808001019974",
                            "cc5a018309668080808002029974","cc5a018309668080808004049974"))
                        times.add(now)
                        flags.add(received.substring(20,22).toInt(16))
                    })
                }
            }
        }
        assertEquals(7060L,times.first())
        assertEquals(13060L,times[flags.indexOf(1)])
        assertEquals(150,flags.indexOf(1))
        assertEquals(25,flags.count { it==1 })
        assertEquals(25,flags.count { it==2 })
        assertEquals(List(24) { 4 },flags.takeLast(24))
        val report = run.log.summary(120)
        for (s in listOf("7070 / 7060  →  7080","7.06 s","6.00 s","Neutral before launch  150",
            "Stick centered  5.20 s","Cross","Land +2.44 s","Stop +7.44 s",
            "Takeoff  25","Land  25","Stop  24","Longest gap  40 ms","Mismatches  0","Controls  ${flags.size}"))
            assertTrue(report, report.contains(s))
    }

    @Test fun partialBurstAndLiftCountsBelongOnlyToTheirRun() {
        val log=MotorLog()
        log.record(0,7070,7080,Wire.hello())
        var now=40L
        fun send(cmd:MotorCommand,count:Int,channels:Channels=Channels()) {
            val frame=TriggerOutput(Phase.READY,cmd,channels).packet()
            repeat(count) {
                log.record(now,7060,7080,frame)
                now+=40
            }
        }
        send(MotorCommand.TAKEOFF,25)
        send(MotorCommand.NONE,2,Channels(b=126))
        send(MotorCommand.LAND,25)
        send(MotorCommand.NONE,5)
        log.confirmStationary(now)
        send(MotorCommand.NONE,10)
        send(MotorCommand.TAKEOFF,24)
        send(MotorCommand.NONE,1,Channels(c=131))
        send(MotorCommand.LAND,25)
        send(MotorCommand.NONE,1)
        send(MotorCommand.LAND,3)
        send(MotorCommand.STOP,24)
        val report=log.summary(120)
        assertTrue(report,"Takeoff 25    ·    Land 25    ·    Lift 2" in report.substringBefore("Run 2"))
        assertTrue(report,"Takeoff 24    ·    Land 25 + 3    ·    Lift 1" in report.substringAfter("Run 2"))
        assertTrue(report,"Takeoff  49    ·    Land  53    ·    Stop  24" in report)
    }

    @Test fun summaryDistinguishesNoSendPortAndContentErrors() {
        val log = MotorLog()
        assertTrue(log.summary(0).contains("No startup"))
        log.record(0,7070,7080,Wire.hello())
        assertTrue(log.summary(1).contains("No controls"))
        log.record(7060,7061,7080,Wire.frame(Channels()))
        log.record(7100,7060,7080,Wire.frame(Channels()).apply{ this[11]=1 })
        log.record(7140,7060,7080,Wire.frame(Channels(c=140)))
        log.record(7180,7060,7080,TriggerOutput(Phase.START,MotorCommand.TAKEOFF).packet())
        log.record(7220,7060,7080,Wire.frame(Channels(b=116)))
        log.record(7260,7060,7080,Wire.frame(Channels(c=140)))
        log.record(7300,7060,7080,Wire.frame(Channels(c=141)))
        log.record(7340,7060,7080,Wire.frame(Channels(b=135,c=135)))
        val report = log.summary(55)
        assertTrue(report,report.contains("Mismatches  5"))
        assertTrue(report.contains("Takeoff  1"))
        assertTrue(report.contains("Stop  0"))
    }

    @Test fun fourRunReportKeepsFirstRunAndFlagsUnexpectedMovementAfterStop() {
        val log = MotorLog()
        log.record(0,7070,7080,Wire.hello())
        var now = 0L
        fun send(command: MotorCommand, axes: Channels = Channels()) {
            now += 40
            log.record(now,7060,7080,TriggerOutput(Phase.READY,command,axes).packet())
        }
        repeat(4) { run ->
            send(MotorCommand.TAKEOFF)
            if (run < 2) {
                send(MotorCommand.LAND)
                log.noteLandingRequest(1,LandCause.CROSS)
                log.confirmStationary(now)
            } else {
                log.noteEmergency(StopOrigin.CIRCLE)
                send(MotorCommand.STOP)
                log.confirmEmergency(now)
                send(MotorCommand.NONE)
            }
        }
        val report = log.summary(0)
        for (i in 1..4) assertTrue(report,"Run $i " in report)
        assertTrue(report,"Controls after stop  2    ·    Off center  0" in report)
        assertTrue(report,"Mismatches  0" in report)
        // Inject a bad packet into the logger alone. It must flag even an action 00.
        send(MotorCommand.NONE,Channels(a=170,c=249))
        val unexpected = log.summary(0)
        assertTrue(unexpected,"Off center  1" in unexpected && "Mismatches  1" in unexpected)
    }
}

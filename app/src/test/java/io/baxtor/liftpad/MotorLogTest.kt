package io.baxtor.liftpad

import org.junit.Assert.*
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

class MotorLogTest {
    @Test fun successfulSendsUseTwoPortsAndExplainExactlyOneCycle() {
        // Loopback only. Verify source ports, complete byte arrays and the report with a fake clock.
        val local = InetAddress.getByName("127.0.0.1")
        val run = TriggerSession(TriggerCycle(Tuning()))
        var now = 0L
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
                    sender.send(camera,Wire.hello())
                    assertEquals("cc5a01820236b7",receive(7070))
                    run.run({now},{now+=it},{false},{true},{true},{true},{
                        Sample(when (now) {
                            in 12100L..13180L -> Pad(r2=1f)
                            in 14900L..15900L -> Pad(l2=1f)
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
        assertEquals(12700L,times[flags.indexOf(1)])
        assertEquals(141,flags.indexOf(1))
        assertEquals(25,flags.count { it==1 })
        assertEquals(25,flags.count { it==2 })
        assertEquals(List(24) { 4 },flags.takeLast(24))
        val report = run.log.summary(120)
        for (s in listOf("7070 / 7060  →  7080","7.06 s","5.64 s","Neutral before launch  141",
            "Takeoff  25","Land  25","Stop  24","Longest gap  40 ms","Mismatches  0","Controls  ${flags.size}"))
            assertTrue(report, report.contains(s))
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
}

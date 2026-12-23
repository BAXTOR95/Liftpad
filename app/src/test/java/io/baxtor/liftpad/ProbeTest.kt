package io.baxtor.liftpad

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream
import kotlin.concurrent.thread

class ProbeTest {
    private val localhost = InetAddress.getByName("127.0.0.1")
    private fun bytes(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private fun archive(trace: FeedTrace, ms: Long = 9999, end: ProbeEnd = ProbeEnd.FINISHED): Map<String,ByteArray> {
        val out = ByteArrayOutputStream()
        trace.writeZip(out,ms,end)
        val files = mutableMapOf<String,ByteArray>()
        ZipInputStream(ByteArrayInputStream(out.toByteArray())).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                files[entry.name] = zip.readBytes()
            }
        }
        return files
    }
    @Test fun oneHelloNoControlMessagesAndExactReturnBytes() {
        DatagramSocket(0,localhost).use { drone ->
            DatagramSocket(0,localhost).use { receiver ->
                val probe = CameraProbe()
                val work = FutureTask {
                    probe.listen(receiver, InetSocketAddress(localhost, drone.localPort), 650L, { true }) { false }
                }
                thread { work.run() }
                drone.soTimeout = 2000
                val hello = DatagramPacket(ByteArray(99),99)
                drone.receive(hello)
                assertArrayEquals(bytes("cc5a01820236b7"), hello.data.copyOf(hello.length))
                val samples = listOf(byteArrayOf(1), ByteArray(1460) { it.toByte() }, byteArrayOf(2,3,4))
                for (sample in samples) drone.send(DatagramPacket(sample, sample.size, hello.socketAddress))
                val r = work.get(3,TimeUnit.SECONDS)
                assertEquals(ProbeEnd.FINISHED,r.end)
                assertEquals(3,r.stats.count)
                assertEquals(1464,r.stats.bytes)
                assertEquals(1460,r.stats.largest)
                assertEquals(0,r.stats.decoded)
                assertEquals(1464,r.stats.bins.sum())
                val zip = archive(r.trace,r.stats.elapsedMs,r.end)
                assertArrayEquals(samples.reduce { a,b -> a+b },zip["payloads.bin"])
                val csv = String(zip.getValue("packets.csv")).lines()
                assertTrue(csv[2].endsWith(",${drone.localPort},1,1460,-1,-1"))
                assertTrue(csv[3].endsWith(",${drone.localPort},1461,3,-1,-1"))
                drone.soTimeout = 70
                assertThrows(SocketTimeoutException::class.java) { drone.receive(hello) }
            }
        }
    }

    @Test fun stoppedOrWrongNetworkDoesNotStart() {
        DatagramSocket(0,localhost).use { drone ->
            DatagramSocket(0,localhost).use { client ->
                val peer = InetSocketAddress(localhost,drone.localPort)
                val stopped = CameraProbe().also { it.stop() }
                assertEquals(ProbeEnd.STOPPED,stopped.listen(client,peer,10L,{true}) { false }.end)
                assertEquals(ProbeEnd.WIFI_CHANGED,CameraProbe().listen(client,peer,10L,{false}) { false }.end)
                drone.soTimeout = 70
                assertThrows(SocketTimeoutException::class.java) { drone.receive(DatagramPacket(ByteArray(20),20)) }
            }
        }
    }

    @Test fun stoppedWhileWaitingAndNoPackets() {
        DatagramSocket(0,localhost).use { drone ->
            DatagramSocket(0,localhost).use { client ->
                val peer = InetSocketAddress(localhost,drone.localPort)
                val p = CameraProbe()
                val work = FutureTask { p.listen(client,peer,stillConnected = {true}) {false} }
                thread { work.run() }
                drone.soTimeout = 2000
                drone.receive(DatagramPacket(ByteArray(100),100))
                p.stop()
                val r = work.get(2,TimeUnit.SECONDS)
                assertEquals(0,r.stats.count)
                assertEquals(ProbeEnd.STOPPED,r.end)
                val empty = CameraProbe().listen(client,peer,30L,{true}) {false}
                assertEquals(ProbeEnd.FINISHED,empty.end)
                assertEquals(0,empty.stats.bytes)
            }
        }
    }

    @Test fun boundedTraceNoPartialLastPacket() {
        val p = FeedTrace(20,3)
        p.record(ByteArray(10),7,7080,0L)
        p.record(ByteArray(20),14,7080,13000L)
        assertTrue(p.full)
        assertEquals(7,archive(p).getValue("payloads.bin").size)
        val q = FeedTrace(20,2)
        repeat(3) { q.record(ByteArray(4),it,7080,1000L) }
        assertTrue(q.full)
        assertEquals(2,q.stats(1000).count)
        assertEquals(0,q.stats(1000).smallest)
    }

    @Test fun diagnosticJpegVariantsAndLimits() {
        val p = FeedTrace()
        var seq = 0L
        fun send(s:String): ByteArray? = bytes(s).let { p.record(it,it.size,7080,seq++ * 2000) }
        assertNull(send("03000009ffd8ff1122"))
        assertArrayEquals(bytes("ffd8ff11223344ffd9"),send("030101093344ffd90000"))
        assertNull(send("0700010cffd8ff0102"))
        assertNull(send("0701030c03ffd9"))
        assertNull(send("0400000effd8ff11"))
        assertNull(send("0401010b33ffd9"))
        assertArrayEquals(bytes("ffd8ffdb0bffd9"),send("deadbeefaaafffd8ffdb0bffd9"))
        assertNull(send("000000016733"))
        assertEquals(4,p.stats(1000).jpegStarts)
        assertEquals(4,p.stats(1000).jpegEnds)
        assertEquals(1,p.stats(1000).annexB)
        assertEquals(2,p.stats(1000).assembled)
        assertEquals(0,p.stats(1000).decoded)
    }

    @Test fun capturesFullSessionAndReusedBuffer() {
        val p = FeedTrace()
        val input = ByteArray(1400)
        repeat(900) { i ->
            input.fill((i%251).toByte())
            p.record(input,input.size,7080,i * 11000L)
        }
        val zip = archive(p)
        val all = zip.getValue("payloads.bin")
        assertEquals(900*1400,all.size)
        for (i in 0 until 900) assertEquals((i%251).toByte(),all[1400*i])
        assertEquals(901,String(zip.getValue("packets.csv")).trim().lines().size)
        assertTrue(String(zip.getValue("summary.json")).contains("\"control_packets\": 0"))
        assertEquals("Data received. Format unknown.",p.stats(9999).hint)
    }

    @Test fun liveOnlyKeepsLatestPictureAndSendsOnce() {
        DatagramSocket(0,localhost).use { peer ->
            DatagramSocket(0,localhost).use { receiver ->
                val probe = CameraProbe(live=true)
                val task = FutureTask {
                    probe.listen(receiver, InetSocketAddress(localhost,peer.localPort), 650L, {true}) {
                        probe.stop()
                        it.contentEquals(bytes("ffd81122ffd9"))
                    }
                }
                thread { task.run() }
                peer.soTimeout = 2000
                val hello = DatagramPacket(ByteArray(100),100)
                peer.receive(hello)
                assertArrayEquals(Wire.hello(),hello.data.copyOf(hello.length))
                for (sample in listOf(bytes("01000104ffd811"),bytes("0101020422ffd9"))) {
                    peer.send(DatagramPacket(sample,sample.size,hello.socketAddress))
                }
                val r = task.get(3,TimeUnit.SECONDS)
                assertTrue(r.live)
                assertEquals(ProbeEnd.STOPPED,r.end)
                assertEquals(2,r.stats.count)
                assertEquals(1,r.stats.decoded)
                assertEquals(0,r.trace.stats(900).count)
                assertEquals(0,archive(r.trace).getValue("payloads.bin").size)
                peer.soTimeout = 80
                assertThrows(SocketTimeoutException::class.java) { peer.receive(hello) }
            }
        }
    }

    @Test fun liveSwitchIsExplicitSingleAndCannotStitchAcrossLenses() {
        assertFalse(CameraProbe().requestSwitch())
        DatagramSocket(0,localhost).use { peer ->
            DatagramSocket(0,localhost).use { receiver ->
                val probe = CameraProbe(live=true)
                assertFalse(probe.requestSwitch())
                val frames = mutableListOf<String>()
                val task = FutureTask {
                    probe.listen(receiver,InetSocketAddress(localhost,peer.localPort),2000L,{true}) {
                        frames.add(it.joinToString("") { b -> "%02x".format(b) })
                        if (frames.size==2) probe.stop()
                        true
                    }
                }
                thread { task.run() }
                peer.soTimeout = 2000
                val packet = DatagramPacket(ByteArray(100),100)
                peer.receive(packet)
                assertArrayEquals(Wire.hello(),packet.data.copyOf(packet.length))
                val source = packet.socketAddress
                fun send(hex: String) = bytes(hex).let { peer.send(DatagramPacket(it,it.size,source)) }
                send("01010104ffd801ffd9")
                send("02000104ffd802")
                val until = System.nanoTime()+1_000_000_000L
                while (probe.stats.count < 2 && System.nanoTime()<until) Thread.sleep(5)
                assertTrue(probe.requestSwitch())
                assertFalse(probe.requestSwitch())
                peer.receive(packet)
                assertEquals(source,packet.socketAddress)
                assertArrayEquals(bytes("cc5a01820238b9"),packet.data.copyOf(packet.length))
                assertFalse(probe.requestSwitch())
                send("0201020403ffd9")
                send("03010104ffd804ffd9")
                val r = task.get(3,TimeUnit.SECONDS)
                assertEquals(ProbeEnd.STOPPED,r.end)
                assertEquals(1,probe.switches)
                assertEquals(listOf("ffd801ffd9","ffd804ffd9"),frames)
                assertFalse(probe.requestSwitch())
                assertEquals(0,r.trace.stats(0).count)
                peer.soTimeout=100
                assertThrows(SocketTimeoutException::class.java) { peer.receive(packet) }
            }
        }
    }
}

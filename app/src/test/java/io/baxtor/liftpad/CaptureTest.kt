package io.baxtor.liftpad

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

private fun outgoing(file: File, read: (Long, Int, ByteArray) -> Unit) {
    val src = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
    require(src.int == 0xa1b2c3d4.toInt())
    src.position(20)
    require(src.int == 101) // LINKTYPE_RAW
    while (src.hasRemaining()) {
        val time = src.int.toLong() * 1_000_000 + src.int
        val length = src.int
        src.int // original size
        require(length in 0..src.remaining())
        val packet = ByteArray(length)
        src.get(packet)
        fun u(i: Int) = packet[i].toInt() and 255
        fun port(i: Int) = u(i) * 256 + u(i+1)
        if (length < 28 || (u(0) shr 4) != 4 || u(9) != 17) continue
        if ((16..19).joinToString(".") { u(it).toString() } != Wire.HOST) continue
        val h = (u(0) and 15) * 4
        if (h < 20 || h + 8 > length || port(h+2) != Wire.DEST) continue
        val p = packet.copyOfRange(h+8, length)
        read(time,port(h),p)
    }
}

internal fun dualCameraControls(): List<Pair<Long,ByteArray>> {
    val path = System.getenv("LIFTPAD_DUAL_CAMERA_CAPTURE")
    assumeTrue(path != null)
    val file = File(requireNotNull(path))
    assumeTrue(file.isFile)
    val controls = mutableListOf<Pair<Long,ByteArray>>()
    outgoing(file) { at,port,frame ->
        if (port == Wire.DATA_PORT && frame.size == 14) controls.add(at to frame)
    }
    return controls
}

/** Optional offline regression suite. No capture files are packaged with the project. */
class CaptureTest {
    private fun inspect(file: File, expected: Int, bad: Int, ordinary: Int,
                        onPacket: (Long) -> Unit = {}): List<ByteArray> {
        val localReport = file.inputStream().use(ControlRecording::inspect)
        assertTrue(localReport, "${expected-bad} valid controls   ·   $bad skipped" in localReport)
        assertTrue("No new action bytes found" in localReport)
        if (expected == 1370) {
            for (item in listOf("01   Takeoff   ×267","02   Land   ×241","04   Emergency stop   ×24"))
                assertTrue(localReport,item in localReport)
        }
        val controls = mutableListOf<ByteArray>()
        var hello = 0
        var frames = 0
        var mismatches = 0
        var ordinaryValid = 0
        var last = -1L
        outgoing(file) { time,source,p ->
            onPacket(time)
            if (source == Wire.HELLO_PORT) {
                hello++
                assertArrayEquals(Wire.hello(), p)
                return@outgoing
            }
            assertEquals(Wire.DATA_PORT, source)
            assertEquals(14,p.size)
            frames++
            controls.add(p)
            if (last >= 0) assertTrue(time-last in 35_000L..50_000L)
            last = time
            if (!Wire.valid(p)) {
                mismatches++
                return@outgoing
            }
            if (p[10].toInt() == 0) {
                val data = (6..9).map { p[it].toInt() and 255 }
                assertArrayEquals(p, Wire.frame(Channels(data[0],data[1],data[2],data[3])))
                ordinaryValid++
            }
        }
        assertEquals(1,hello)
        assertEquals(expected,frames)
        assertEquals(bad,mismatches)
        assertEquals(ordinary,ordinaryValid)
        println("${file.name}: $frames frames, $ordinaryValid ordinary frames identical, $mismatches anomalies.")
        return controls
    }
    @Test fun labeledActions() {
        val dir = System.getenv("LIFTPAD_CAPTURES")
        assumeTrue(dir != null)
        val path = File(dir,"PCAPdroid_22_Dec_20_07_51.pcap")
        assumeTrue(path.isFile)
        val times = mutableListOf<Long>()
        val controls = inspect(path,1370,0,828) { times.add(it) }
        val firstLaunch = controls.indexOfFirst { it[10].toInt()==1 }
        assertEquals(138,firstLaunch)
        assertEquals(7061219L,times[1]-times[0])
        assertEquals(5602751L,times[firstLaunch+1]-times[1])
        assertTrue(controls.take(firstLaunch).all { it.contentEquals(Wire.frame(Channels())) })
        assertTrue(controls.drop(firstLaunch).take(25).all { it[10].toInt()==1 })
        val log = MotorLog()
        log.record(0,7070,7080,Wire.hello())
        controls.take(firstLaunch+25).forEachIndexed { i,p ->
            log.record((times[i+1]-times[0])/1000,7060,7080,p)
        }
        val report = log.summary(0)
        for (field in listOf("7.06 s","5.60 s","Neutral before launch  138","Takeoff  25","Mismatches  0"))
            assertTrue(report,report.contains(field))
        val counts = controls.groupingBy { it[10].toInt() }.eachCount()
        assertEquals(mapOf(0 to 828, 1 to 267, 2 to 241, 3 to 10, 4 to 24),counts)
        var single = 0
        for (frame in controls) {
            val cmd = MotorCommand.values().singleOrNull { it.code == frame[10].toInt() } ?: continue
            if (cmd == MotorCommand.NONE) continue
            assertArrayEquals(frame,TriggerOutput(Phase.READY,cmd).packet())
            single++
        }
        assertEquals(532,single)
        // Both a deliberate hold and two separate presses can generate
        // this pair. PCAP cannot identify the original touch duration.
        val cycle = TriggerCycle(Tuning())
        fun step(at:Long,pad:Pad) = cycle.next(at,Sample(pad,at)).packet()
        step(0,Pad())
        step(40,Pad(triangleAt=40))
        step(640,Pad(triangleAt=40))
        step(1680,Pad())
        step(2000,Pad())
        for (i in 0 until 51) {
            val actual=step(2600L+i*Wire.PERIOD_MS,when(i) {
                0 -> Pad(crossAt=2600)
                26 -> Pad(crossAt=3640)
                else -> Pad()
            })
            assertArrayEquals("landing packet $i",controls[528+i],actual)
        }
        assertArrayEquals(controls[579],step(4640,Pad()))
        val held=TriggerCycle(Tuning())
        fun hold(at: Long,pad: Pad) = held.next(at,Sample(pad,at)).packet()
        hold(0,Pad())
        hold(40,Pad(triangleAt=40))
        hold(640,Pad(triangleAt=40))
        hold(1680,Pad())
        for (i in 0..51) {
            val frame = hold(2600L+i*40L,Pad(crossAt=2600,crossHeld=i<=26))
            assertArrayEquals("held landing packet $i",controls[528+i],frame)
        }
        assertEquals(35,controls.count { frame -> (6..9).any { (frame[it].toInt() and 255)!=128 } })
        val finalLaunch = controls.indexOfLast { it[10].toInt()==1 }
        val finalStop = controls.indexOfFirst { it[10].toInt()==4 }
        assertTrue(finalLaunch in 1 until finalStop)
        assertTrue(controls.drop(finalLaunch-24).take(25).all { it[10].toInt()==1 })
        assertTrue(controls.drop(finalStop).take(24).all { it[10].toInt()==4 })
        println("Matched $single single-action packets. Excluded 10 overlapping requests.")
    }

    @Test fun localCaptures() {
        val dir = System.getenv("LIFTPAD_CAPTURES")
        assumeTrue(dir != null)
        inspect(File(dir,"PCAPdroid_22_Dec_15_04_22.pcap"),1761,3,1604)
        inspect(File(dir,"PCAPdroid_22_Dec_15_18_41.pcap"),2658,0,2408)
    }

    @Test fun dualCameraSessionIdentifiesDistinctStopWindowsWithoutInferringAxis() {
        val path = System.getenv("LIFTPAD_DUAL_CAMERA_CAPTURE")
        assumeTrue(path != null)
        val file = File(requireNotNull(path))
        assumeTrue(file.isFile)
        val report = file.inputStream().use(ControlRecording::inspect)
        for (item in listOf("7592 valid controls   ·   3 skipped","Camera starts  2","Possible switches  6",
            "94 centered, no movement, takeoff request","64 centered, 22 A+C frames, centered",
            "25 centered, 11 A+C frames, centered","No isolated axis","08   Possible roll   ×30",
            "10   Possible headless   ×233","80   Possible calibration   ×173","04   Emergency stop   ×74"))
            assertTrue(report,item in report)
    }

    @Test fun eachIsolatedStockLandingAndSurroundingNeutralFramesMatchWithShortPresses() {
        val controls = dualCameraControls()
        val neutral = Wire.frame(Channels())
        val sizes = mutableListOf<Int>()
        for (i in 50 until controls.size-50) {
            if (controls[i].second[10].toInt() != 2) continue
            if (!(i-50 until i).all { controls[it].second.contentEquals(neutral) }) continue
            var end = i
            while (end < controls.size && controls[end].second[10].toInt()==2) end++
            if (end+50 > controls.size || !(end until end+50).all { controls[it].second.contentEquals(neutral) }) continue
            sizes.add(end-i)
            // Touch timestamps are not present in a PCAP. Try all possible phases
            // of a press within one tick. A hidden second burst fails every phase.
            for (duration in listOf(0L,600L)) {
                val matches = (0L until Wire.PERIOD_MS).any { lead ->
                    val cycle = TriggerCycle(Tuning())
                    fun step(at: Long,pad: Pad) = cycle.next(at,Sample(pad,at)).packet()
                    step(0,Pad())
                    step(40,Pad(triangleAt=40))
                    step(640,Pad(triangleAt=40))
                    step(1680,Pad())
                    (i-50 until end+50).all { j ->
                        val now = 4000L+(controls[j].first-controls[i].first)/1000
                        val pad = if (j>=i) Pad(crossAt=4000L-lead,crossHeld=now<4000L-lead+duration) else Pad()
                        controls[j].second.contentEquals(step(now,pad))
                    }
                }
                assertTrue("No matching landing at frame $i, duration=$duration",matches)
            }
        }
        assertEquals(listOf(24,25,24),sizes)
    }

    @Test fun bothNormalizedRightStickGesturesMatchEveryRecordedMovementByte() {
        val controls = dualCameraControls()
        val neutral = Wire.frame(Channels())
        val ends = controls.indices.filter { i ->
            i+1 < controls.size && controls[i].second[10].toInt()==4 && controls[i+1].second[10].toInt()!=4
        }
        assertEquals(3,ends.size)
        for ((index,stop) in ends.takeLast(2).withIndex()) {
            val lead = listOf(64,25)[index]
            val count = listOf(22,11)[index]
            val gate = DirectionCheck(0)
            val start = stop+1+lead
            for (j in stop+1..start+count) {
                val (us,p) = controls[j]
                val at = (us-controls[stop].first)/1000
                if (j !in start until start+count) {
                    assertArrayEquals(neutral,p)
                    val result = gate.next(at,Sample(Pad(),at))
                    assertEquals(if (j<start) Phase.WAIT_DIRECTION else Phase.VERIFY_DIRECTION,result.phase)
                    assertArrayEquals(neutral,result.packet())
                    continue
                }
                // Reconstruct normalized stick positions from the two observed fields.
                // These test inputs cannot identify the pilot's thumb or the throttle.
                val x = (p[6].toInt() and 255)-128
                val y = (p[8].toInt() and 255)-128
                val sample = Sample(Pad(rightX=x/42f,rightY=-y/127f),at)
                val out = gate.next(at,sample)
                assertEquals(Phase.DIRECTION,out.phase)
                assertEquals(out.channels,gate.recheck(at,sample))
                val frame = out.packet()
                assertTrue(Wire.valid(frame))
                assertArrayEquals("direction trace ${index+1} at $j",p,frame)
            }
        }
    }
}

package io.baxtor.liftpad

import java.io.File
import java.util.zip.ZipFile
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Replay the original, private ten-second sample when available. No network or image output. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class CameraReplayTest {
    @Test fun recordedCameraSession() {
        val dir = System.getenv("LIFTPAD_CAPTURES")
        assumeTrue(dir != null)
        val file = File(dir, "Liftpad-camera.zip")
        assumeTrue(file.isFile)
        val camera = Camera()
        val decoder = PreviewDecoder()
        val trace = FeedTrace()
        val budget = DecodeBudget()
        var packets = 0
        var assembled = 0
        var decoded = 0
        var nativeSize = 0
        ZipFile(file).use { z ->
            val raw = z.getInputStream(z.getEntry("payloads.bin")).use { it.readBytes() }
            z.getInputStream(z.getEntry("packets.csv")).bufferedReader().useLines { lines ->
                for (line in lines.drop(1)) {
                    val fields = line.split(',')
                    val time = fields[0].toLong()
                    val port = fields[1].toInt()
                    val offset = fields[2].toInt()
                    val size = fields[3].toInt()
                    val p = raw.copyOfRange(offset,offset + size)
                    packets++
                    assertEquals(4,p[3].toInt())
                    assertEquals(7070, port)
                    val candidate = camera.accept(p,size,time / 1000)
                    assertArrayEquals(candidate,trace.record(p,size,port,time))
                    if (candidate == null) continue
                    assembled++
                    assertTrue(budget.allow(time / 1000))
                    val original = candidate.copyOf()
                    val image = decoder.decode(candidate) ?: continue
                    assertArrayEquals(original,candidate)
                    decoded++
                    if (image.width == 640 && image.height == 480) nativeSize++
                    image.recycle()
                }
            }
        }
        println("Replay: $packets datagrams, $assembled assembled, $decoded decoded, $nativeSize at 640x480.")
        assertEquals(395,packets)
        assertEquals(44,assembled)
        assertTrue(decoded >= 31)
        assertTrue(nativeSize >= 30)
    }
}

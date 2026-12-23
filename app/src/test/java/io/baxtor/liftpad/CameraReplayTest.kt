package io.baxtor.liftpad

import android.graphics.Bitmap
import java.io.File
import java.util.zip.ZipFile
import kotlin.math.abs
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
@Config(sdk = [35], shadows = [TestControllerManager::class])
class CameraReplayTest {
    // This particular clip shows a nearly uniform wall. Large row-to-row jumps
    // signal the bands that a successful BitmapFactory decode alone misses.
    // Do not apply this scene-specific test to live pictures.
    private fun largestRowJump(bitmap: Bitmap): Double {
        val w = bitmap.width
        val row = IntArray(w)
        val prev = IntArray(w)
        var largest = 0
        for (y in 0 until bitmap.height) {
            bitmap.getPixels(row, 0, w, 0, y, w, 1)
            var sum = 0
            if (y != 0) for (x in row.indices) {
                val a = row[x]
                val b = prev[x]
                sum += abs((a and 255) - (b and 255)) +
                    abs(((a ushr 8) and 255) - ((b ushr 8) and 255)) +
                    abs(((a ushr 16) and 255) - ((b ushr 16) and 255))
            }
            largest = maxOf(largest, sum)
            row.copyInto(prev)
        }
        return largest / (3.0 * w)
    }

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
        var worstJump = 0.0
        var starts = 0
        var header: ByteArray? = null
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
                    if (p[2].toInt() == 1) {
                        assertTrue(WifiUfoVga.matches(p, size))
                        starts++
                    }
                    val candidate = camera.accept(p,size,time / 1000)
                    assertArrayEquals(candidate,trace.record(p,size,port,time))
                    assertArrayEquals(raw.copyOfRange(offset,offset + size),p)
                    if (candidate == null) continue
                    assembled++
                    if (header == null) header = candidate.copyOf(623)
                    assertArrayEquals(header,candidate.copyOf(623))
                    assertTrue(budget.allow(time / 1000))
                    val original = candidate.copyOf()
                    val image = decoder.decode(candidate) ?: continue
                    assertArrayEquals(original,candidate)
                    decoded++
                    if (image.width == 640 && image.height == 480) nativeSize++
                    worstJump = maxOf(worstJump,largestRowJump(image))
                    image.recycle()
                }
            }
        }
        println("Replay: $packets datagrams, $starts starts, $assembled assembled, $decoded decoded, $nativeSize at 640x480. Worst row jump $worstJump.")
        assertEquals(395,packets)
        assertEquals(52,starts)
        assertEquals(44,assembled)
        assertEquals(44,decoded)
        assertEquals(44,nativeSize)
        assertTrue("Unexpected band in wall sample: $worstJump",worstJump < 6.0)
    }
}

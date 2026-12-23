package io.baxtor.liftpad

import android.content.Context
import android.graphics.Bitmap
import android.net.Network
import android.os.SystemClock
import java.io.Closeable
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

data class BenchStatus(
    val seconds: Int = 30, val sent: Int = 0, val channels: Channels = Channels(),
    val mode: BenchGate.Mode = BenchGate.Mode.NEUTRAL
)
data class Picture(val bitmap: Bitmap, val whenMs: Long)

/** No service, persistent socket, automatic reconnect or discovery. Session lifetime belongs to the Activity. */
internal class BenchLink(
    context: Context, tuning: Tuning, val axes: Boolean,
    val triggers: TriggerSession? = null,
    private val ended: (BenchLink, String) -> Unit
) : Closeable {
    init { require(!axes || triggers == null) }
    @Volatile var lastUiMs = -1000L
    private val route = DroneWifi(context)
    @Volatile var startupWifiIssue: DroneWifi.Missing? = null
        private set
    private val peer = InetAddress.getByName(Wire.HOST)
    private val stop = AtomicBoolean(false)
    private val gate = BenchGate(tuning, axes)
    val sample = AtomicReference(Sample())
    val status = AtomicReference(BenchStatus())
    val picture = AtomicReference<Picture?>(null)
    @Volatile var received = 0
        private set
    @Volatile var decoded = 0
        private set

    fun start() {
        thread(name = "Bench UDP", isDaemon = true) {
            val result = try {
                val selected = route.selectWifi() ?: run {
                    startupWifiIssue = route.missing
                    error(route.missing.message + " Check the drone Wi-Fi in Android settings.")
                }
                route.openSocket(selected, Wire.HELLO_PORT).use { video ->
                    route.openSocket(selected, Wire.DATA_PORT).use { controls ->
                        runSession(selected, video, controls)
                    }
                }
                triggers?.reason ?: "Bench test ended. No more packets are being sent."
            } catch (e: Exception) {
                "Test stopped. " + (e.message ?: e.javaClass.simpleName)
            }
            close()
            ended(this, result)
        }
    }

    private fun send(socket: DatagramSocket, bytes: ByteArray) {
        socket.send(DatagramPacket(bytes, bytes.size, peer, Wire.DEST))
    }

    private fun runSession(wifi: Pair<Network, Inet4Address>, video: DatagramSocket, control: DatagramSocket) {
        video.soTimeout = 200
        video.receiveBufferSize = 1024 * 1024
        if (stop.get()) return
        val sender = triggers?.let { MotorSender(peer,it.log) { SystemClock.uptimeMillis() } }
        if (sender != null) sender.send(video, Wire.hello()) else send(video, Wire.hello())
        thread(name = "Bench camera", isDaemon = true) { readCamera(video) }
        if (triggers != null && sender != null) {
            triggers.run(
                clock = { SystemClock.uptimeMillis() },
                pause = { Thread.sleep(it) },
                closed = { stop.get() },
                routeOk = { wifi == route.selectWifi() },
                videoOk = {
                    val frame = picture.get()
                    decoded >= 2 && frame != null &&
                        SystemClock.elapsedRealtime() - frame.whenMs in 0L..599L
                },
                uiOk = {
                    val last = lastUiMs
                    SystemClock.uptimeMillis() - last in 0L..300L
                },
                input = { sample.get() },
                write = {
                    // Capture only a counter on the sender thread. A camera frame is
                    // independent of any response from the motor controller.
                    triggers.log.decodedFrames = decoded
                    sender.send(control, it)
                },
                writeHello = { sender.send(video,it) }
            )
            return
        }
        val start = SystemClock.elapsedRealtime()
        var next = start
        var count = 0
        try {
            while (!stop.get()) {
                val now = SystemClock.elapsedRealtime()
                if (now - start >= 30_000L) break
                if (now - next > 120L) error("Timing gap. Start a new test.")
                if (count % 12 == 0 && wifi != route.selectWifi()) error("Drone Wi-Fi changed.")
                val channels = gate.next(sample.get(), SystemClock.uptimeMillis())
                if (stop.get()) break
                send(control, Wire.frame(channels))
                count++
                status.set(BenchStatus(30 - ((now - start) / 1000).toInt(), count, channels, gate.mode))
                next = maxOf(next + Wire.PERIOD_MS, SystemClock.elapsedRealtime() + 15)
                Thread.sleep((next - SystemClock.elapsedRealtime()).coerceAtLeast(1))
            }
        } finally {
            // Best effort only. Neutral is neither a landing command nor a motor cut.
            repeat(3) { runCatching { send(control, Wire.frame(Channels())) } }
        }
    }

    private fun readCamera(socket: DatagramSocket) {
        val assembler = Camera()
        val decoder = PreviewDecoder()
        val data = ByteArray(65535)
        val packet = DatagramPacket(data, data.size)
        val budget = DecodeBudget()
        while (!stop.get() && !socket.isClosed) {
            try {
                packet.length = data.size
                socket.receive(packet)
                if (packet.address != peer) continue
                received++
                val now = SystemClock.elapsedRealtime()
                val jpg = assembler.accept(data, packet.length, now) ?: continue
                if (!budget.allow(now)) continue
                val decodedFrame = decoder.decode(jpg) ?: continue
                picture.set(Picture(decodedFrame, now))
                decoded++
            } catch (_: SocketTimeoutException) {
                // A camera failure must never block the control loop.
            } catch (_: Exception) {
                break
            }
        }
    }

    override fun close() {
        stop.set(true)
        sample.set(Sample())
        picture.set(null)
    }
}

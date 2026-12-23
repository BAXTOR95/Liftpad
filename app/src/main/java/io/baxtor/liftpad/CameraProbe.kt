package io.baxtor.liftpad

import android.content.Context
import android.os.SystemClock
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

internal enum class ProbeEnd { FINISHED, LIMIT, STOPPED, WIFI_CHANGED, ERROR }
internal data class ProbeResult(
    val trace: FeedTrace, val stats: FeedStats, val end: ProbeEnd, val message: String = "", val live: Boolean = false
)

/** One startup. Only Live view permits explicit lens requests. No control socket. */
internal class CameraProbe(val live: Boolean = false) {
    @Volatile private var stopped = false
    @Volatile var stats = FeedStats()
        private set
    @Volatile var picture: Picture? = null
        private set
    private val switchPending = AtomicBoolean(false)
    @Volatile private var lastFrameUs = -1L
    @Volatile private var lastSwitchUs = -1L
    @Volatile var switches = 0
        private set
    private var decoder = PreviewDecoder()
    private val trace = FeedTrace()
    private var livePackets = 0
    private var liveFrames = 0
    @Volatile private var started: Long? = null

    private fun snapshot(us: Long) = if (live) {
        FeedStats(elapsedMs = us/1000, count = livePackets, decoded = liveFrames)
    } else trace.stats(us/1000)

    private fun elapsedUs() = started?.let { (System.nanoTime() - it) / 1000L } ?: 0L

    private fun switchReady(at: Long) = live && !stopped && lastFrameUs >= 0 &&
        at-lastFrameUs in 0L..<600_000L && (lastSwitchUs < 0 || at-lastSwitchUs >= 1_500_000L)

    fun canSwitch() = !switchPending.get() && switchReady(elapsedUs())
    fun requestSwitch() = canSwitch() && switchPending.compareAndSet(false,true)
    fun stop() { stopped = true }

    fun start(context: Context, done: (ProbeResult) -> Unit) {
        val app = context.applicationContext
        thread(name = "Camera check", isDaemon = true) {
            val result = try {
                val route = DroneWifi(app)
                val selected = route.selectWifi() ?: error("Join the drone Wi-Fi and close RCFPVPro first.")
                route.openSocket(selected, Wire.HELLO_PORT).use { socket ->
                    val peer = InetSocketAddress(InetAddress.getByName(Wire.HOST), Wire.DEST)
                    listen(socket, peer, stillConnected = { selected == route.selectWifi() }) { jpg ->
                        val bitmap = runCatching { decoder.decode(jpg) }.getOrNull()
                        if (bitmap != null) picture = Picture(bitmap, SystemClock.elapsedRealtime())
                        bitmap != null
                    }
                }
            } catch (e: Exception) {
                val reason = if (e is java.net.BindException)
                    "Camera port busy. Close RCFPVPro and any other Liftpad test."
                else e.message ?: "Unable to check the camera connection."
                finish(ProbeEnd.ERROR, reason)
            }
            picture = null
            done(result)
        }
    }

    private fun finish(end: ProbeEnd, message: String = ""): ProbeResult {
        stopped = true
        stats = snapshot(elapsedUs())
        return ProbeResult(trace, stats, end, message, live)
    }

    // The supplied socket and endpoint let tests exercise exactly this code on loopback.
    internal fun listen(
        socket: DatagramSocket, peer: InetSocketAddress,
        durationMs: Long = CHECK_MS, stillConnected: () -> Boolean, preview: (ByteArray) -> Boolean
    ): ProbeResult {
        require(durationMs in 1L..CHECK_MS && started == null)
        socket.soTimeout = 100
        socket.receiveBufferSize = 1024 * 1024
        val data = ByteArray(65535)
        val packet = DatagramPacket(data, data.size)
        if (stopped) return finish(ProbeEnd.STOPPED)
        if (!stillConnected()) return finish(ProbeEnd.WIFI_CHANGED)
        val request = Wire.hello()
        if (stopped) return finish(ProbeEnd.STOPPED)
        started = System.nanoTime()
        socket.send(DatagramPacket(request, request.size, peer))
        var checkAt = 400_000L
        var refreshAt = 0L
        val budget = DecodeBudget()
        var view = if (live) Camera() else null
        var lastPacket = 0L
        while (!stopped) {
            val now = elapsedUs()
            if (now - lastPacket >= durationMs * 1000) return finish(ProbeEnd.FINISHED)
            if (now >= checkAt) {
                if (!stillConnected()) return finish(ProbeEnd.WIFI_CHANGED)
                checkAt = now + 400_000
            }
            if (switchPending.get()) {
                if (!stillConnected()) return finish(ProbeEnd.WIFI_CHANGED)
                if (switchReady(elapsedUs())) {
                    val toggle = Wire.switchCamera()
                    if (stopped) return finish(ProbeEnd.STOPPED)
                    socket.send(DatagramPacket(toggle, toggle.size, peer))
                    // Drop partial images and cached header corrections across lenses.
                    lastSwitchUs = elapsedUs()
                    lastFrameUs = -1L
                    picture = null
                    decoder = PreviewDecoder()
                    view = Camera()
                    switches++
                }
                switchPending.set(false)
            }
            if (now >= refreshAt) {
                stats = snapshot(now)
                refreshAt = now + 80_000
            }
            packet.length = data.size
            try { socket.receive(packet) } catch (_: SocketTimeoutException) { continue }
            val us = elapsedUs()
            if (stopped || us - lastPacket >= durationMs * 1000 || packet.address != peer.address) continue
            // Only Live view renews the idle timer. The diagnostic check always stops at 10 seconds.
            val candidate = if (view != null) {
                lastPacket = us
                livePackets++
                view.accept(data, packet.length, us / 1000)
            } else trace.record(data, packet.length, packet.port, us)
            if (candidate != null && budget.allow(us/1000) && preview(candidate)) {
                if (live) {
                    liveFrames++
                    lastFrameUs = us
                } else trace.decoded()
            }
            if (trace.full) return finish(ProbeEnd.LIMIT)
        }
        return finish(ProbeEnd.STOPPED)
    }
}

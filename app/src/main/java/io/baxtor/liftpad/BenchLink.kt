package io.baxtor.liftpad

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.SystemClock
import java.io.Closeable
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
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
class BenchLink(
    context: Context, tuning: Tuning, val axes: Boolean,
    private val ended: (BenchLink, String) -> Unit
) : Closeable {
    private val cm = requireNotNull(context.applicationContext.getSystemService(ConnectivityManager::class.java))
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

    @Suppress("DEPRECATION")
    private fun selectWifi(): Pair<Network, Inet4Address>? {
        for (network in cm.allNetworks) {
            val caps = cm.getNetworkCapabilities(network) ?: continue
            if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)) continue
            val props = cm.getLinkProperties(network) ?: continue
            val local = props.linkAddresses.firstOrNull {
                it.address is Inet4Address && it.prefixLength == 24 &&
                    it.address.hostAddress?.startsWith("192.168.28.") == true && it.address != peer
            } ?: continue
            if (props.routes.none { it.gateway == peer }) continue
            return network to (local.address as Inet4Address)
        }
        return null
    }

    private fun openSocket(wifi: Pair<Network, Inet4Address>, port: Int): DatagramSocket {
        val socket = DatagramSocket(null)
        try {
            wifi.first.bindSocket(socket)
            socket.bind(InetSocketAddress(wifi.second, port))
            return socket
        } catch (e: Exception) {
            socket.close()
            throw e
        }
    }

    fun start() {
        thread(name = "Bench UDP", isDaemon = true) {
            val result = try {
                val selected = selectWifi() ?: error("Join the drone Wi-Fi in Android settings and close RCFPVPro.")
                openSocket(selected, Wire.HELLO_PORT).use { video ->
                    openSocket(selected, Wire.DATA_PORT).use { controls ->
                        runSession(selected, video, controls)
                    }
                }
                "Bench test ended. No more packets are being sent."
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
        send(video, Wire.hello())
        thread(name = "Bench camera", isDaemon = true) { readCamera(video) }
        val start = SystemClock.elapsedRealtime()
        var next = start
        var count = 0
        try {
            while (!stop.get()) {
                val now = SystemClock.elapsedRealtime()
                if (now - start >= 30_000L) break
                if (now - next > 120L) error("Timing gap. Start a new test.")
                if (count % 12 == 0 && wifi != selectWifi()) error("Drone Wi-Fi changed.")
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
        val data = ByteArray(65535)
        val packet = DatagramPacket(data, data.size)
        var last = 0L
        while (!stop.get() && !socket.isClosed) {
            try {
                packet.length = data.size
                socket.receive(packet)
                if (packet.address != peer) continue
                received++
                val now = SystemClock.elapsedRealtime()
                val jpg = assembler.accept(data, packet.length, now) ?: continue
                if (now - last < 66L) continue
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(jpg, 0, jpg.size, o)
                if (o.outWidth !in 1..4096 || o.outHeight !in 1..3072 || o.outMimeType != "image/jpeg") continue
                o.inJustDecodeBounds = false
                o.inSampleSize = 1
                while (o.outWidth / o.inSampleSize > 1280 || o.outHeight / o.inSampleSize > 720) o.inSampleSize *= 2
                val decodedFrame = BitmapFactory.decodeByteArray(jpg, 0, jpg.size, o) ?: continue
                picture.set(Picture(decodedFrame, now))
                decoded++
                last = now
            } catch (_: SocketTimeoutException) {
                // An unconfirmed video format must never block the control loop.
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

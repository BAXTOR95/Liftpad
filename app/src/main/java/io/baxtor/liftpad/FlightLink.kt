package io.baxtor.liftpad

import android.content.Context
import android.os.SystemClock
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/** The sender, receiver and decoder are independent. A waiting JPEG is disposable.
 * A previous lens or a delayed decode must never make a stale image look recent. */
internal class FlightFeed {
    data class Frame(val epoch: Int, val time: Long, val jpeg: ByteArray)
    private val inbox = ArrayBlockingQueue<Frame>(1)
    @Volatile private var generation = 0
    @Volatile var picture: Picture? = null
        private set
    @Volatile var frames = 0
        private set
    @Volatile var fps = 0
        private set
    private var since = -1L
    private var count = 0

    @Synchronized fun reset() {
        generation++
        picture = null
        inbox.clear()
        since = -1
        fps = 0
        count = 0
    }
    fun current() = generation
    @Synchronized fun offer(frame: Frame) {
        if (frame.epoch != generation) return
        inbox.poll()
        inbox.offer(frame)
    }
    fun next(ms: Long) = inbox.poll(ms,TimeUnit.MILLISECONDS)

    fun fresh(now: Long) = picture?.takeIf { now - it.whenMs in 0L until FlightPilot.VIDEO_MS }

    // Read the picture before sampling the clock so a concurrent publish cannot
    // appear to be in the future and interrupt a takeoff.
    fun hasFreshPicture() = picture?.let {
        SystemClock.elapsedRealtime() - it.whenMs in 0L until FlightPilot.VIDEO_MS
    } == true

    @Synchronized fun publish(frame: Frame, image: Picture, now: Long) {
        if (frame.epoch != generation || now-frame.time !in 0L until FlightPilot.VIDEO_MS ||
            image.whenMs != frame.time || (picture?.whenMs ?: -1L) > frame.time) return
        picture = image
        frames++
        if (since < 0 || now-since > 2200) {
            since = now
            count = 0
            fps = 0
        } else if (++count > 0 && now-since >= 1000) {
            fps = ((count*1000L + (now-since)/2)/(now-since)).toInt()
            count = 0
            since = now
        }
    }

    fun decode(closed: () -> Boolean) {
        var lens = -1
        var decoder = PreviewDecoder()
        val budget = DecodeBudget()
        while (!closed()) {
            val f = next(100) ?: continue
            val now = SystemClock.elapsedRealtime()
            if (now - f.time !in 0L until FlightPilot.VIDEO_MS || f.epoch != generation || !budget.allow(now)) continue
            if (lens != f.epoch) {
                lens = f.epoch
                decoder = PreviewDecoder()
            }
            val image = runCatching { decoder.decode(f.jpeg) }.getOrNull() ?: continue
            if (!closed()) publish(f,Picture(image,f.time),SystemClock.elapsedRealtime())
        }
    }
}

/** Only the thread that owns the bound sockets can emit commands. */
internal class FlightRadio(
    val pilot: FlightPilot,
    private val camera: DatagramSocket,
    private val controls: DatagramSocket,
    private val peer: InetSocketAddress,
    private val clock: () -> Long
) {
    val trace = CommandTrace()
    private fun send(socket: DatagramSocket, data: ByteArray) {
        socket.send(DatagramPacket(data,data.size,peer))
        trace.add(clock(),socket.localPort,data)
    }
    fun startVideo() = send(camera,Wire.hello())
    fun lens() = send(camera,Wire.switchCamera())

    fun tick(hasVideo: Boolean, closing: () -> Boolean) {
        synchronized(pilot) {
            if (!pilot.enabled || closing()) return
            val status = pilot.tick(clock(),hasVideo)
            if (!closing()) send(controls,status.bytes())
        }
    }

    // Flight cannot use the bench routine that cuts power on losing focus.
    // Never convert an explicit emergency into Land, even in the close path.
    fun finish(wait: (Long) -> Unit): MotorCommand {
        var command = pilot.closingCommand()
        if (command == MotorCommand.NONE) return command
        var left = if (command == MotorCommand.STOP) FlightPilot.CUT_TICKS else FlightPilot.BURST
        while (left > 0) {
            synchronized(pilot) {
                if (command != MotorCommand.STOP && pilot.closingCommand() == MotorCommand.STOP) {
                    command = MotorCommand.STOP
                    left = FlightPilot.CUT_TICKS
                }
                val data = TriggerOutput(Phase.STOP,command).packet()
                runCatching { send(controls,data) }
            }
            if (--left > 0) wait(Wire.PERIOD_MS)
        }
        return command
    }
}

internal class FlightLink(context: Context, val pilot: FlightPilot,
                          private val ended: (FlightLink, String) -> Unit) {
    val feed = FlightFeed()
    private val route = DroneWifi(context.applicationContext)
    private val peer = InetSocketAddress(InetAddress.getByName(Wire.HOST),Wire.DEST)
    @Volatile var uiAt = SystemClock.elapsedRealtime()
    @Volatile var closing = false
        private set
    @Volatile var switches = 0
        private set
    @Volatile private var switchAt = -1L
    @Volatile private var failure = ""
    private val changeLens = AtomicBoolean(false)
    var trace: CommandTrace? = null
        private set

    fun lens(): Boolean {
        val now = SystemClock.elapsedRealtime()
        return !closing && (switchAt < 0 || now-switchAt >= 1500) &&
            feed.fresh(now) != null && changeLens.compareAndSet(false,true)
    }

    fun close() { closing = true }

    fun start() {
        thread(name="Flight controls",isDaemon=true) {
            var closingAction = MotorCommand.NONE
            val result = try {
                val wifi = route.selectWifi() ?: error("Join drone Wi-Fi and close RCFPVPro")
                route.openSocket(wifi,Wire.HELLO_PORT).use { camera ->
                    route.openSocket(wifi,Wire.DATA_PORT).use { controls ->
                        val radio = FlightRadio(pilot,camera,controls,peer,SystemClock::elapsedRealtime)
                        trace = radio.trace
                        try {
                            if (!closing && wifi == route.selectWifi()) {
                                camera.soTimeout = 150
                                camera.receiveBufferSize = 4 * 1024 * 1024
                                radio.startVideo()
                                thread(name="Flight JPEG",isDaemon=true) { feed.decode { closing } }
                                thread(name="Flight receiver",isDaemon=true) { receive(camera) }
                                loop(radio) { wifi == route.selectWifi() }
                            }
                        } finally {
                            closing = true
                            closingAction = radio.finish { Thread.sleep(it) }
                        }
                    }
                }
                failure.ifEmpty { "Link closed" }
            } catch (e: Exception) {
                if (e is java.net.BindException) "Camera port busy. Close other drone apps"
                else e.message?.take(70) ?: "Wi-Fi error"
            } finally {
                closing = true
                feed.reset()
            }
            val message = when (closingAction) {
                MotorCommand.LAND -> "Link closed · Land attempted. Check the drone"
                MotorCommand.STOP -> "Link closed · Stop attempted. Check the motors"
                else -> result
            }
            ended(this,message)
        }
    }

    private fun loop(radio: FlightRadio, routeOk: () -> Boolean) {
        var next = SystemClock.elapsedRealtime()
        var routeCheck = next
        val started = next
        while (!closing) {
            val now = SystemClock.elapsedRealtime()
            if (now < next) { Thread.sleep(next-now); continue }
            if (now >= routeCheck) {
                if (!routeOk()) error("Drone network changed")
                routeCheck = now + 400
            }
            if (now - uiAt > 700) error("Flight display interrupted")
            if (feed.frames == 0 && now-started > 10000) error("No camera frames. Check drone Wi-Fi")
            if (closing) break
            if (changeLens.getAndSet(false) && feed.hasFreshPicture() &&
                pilot.status.stage.allowLens && pilot.experiment == null) {
                switchAt = now
                feed.reset()
                radio.lens()
                switches++
            }
            radio.tick(feed.hasFreshPicture()) { closing }
            next = maxOf(next + Wire.PERIOD_MS,SystemClock.elapsedRealtime() + 15)
        }
    }

    private fun receive(socket: DatagramSocket) {
        val data = ByteArray(65535)
        val packet = DatagramPacket(data,data.size)
        var camera = Camera()
        var epoch = feed.current()
        while (!closing) {
            packet.length = data.size
            try {
                socket.receive(packet)
                if (packet.address != peer.address || closing) continue
                val current = feed.current()
                if (epoch != current) {
                    epoch = current
                    camera = Camera()
                }
                val now = SystemClock.elapsedRealtime()
                val jpeg = camera.accept(data,packet.length,now) ?: continue
                feed.offer(FlightFeed.Frame(epoch,now,jpeg))
            } catch (_: SocketTimeoutException) {
                continue
            } catch (_: Exception) {
                if (!closing) failure = "Camera link interrupted"
                closing = true
            }
        }
    }
}

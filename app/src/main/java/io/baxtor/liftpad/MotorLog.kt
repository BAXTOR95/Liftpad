package io.baxtor.liftpad

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.Locale

/** Only completed local send calls. No camera data, network names or device identifiers. */
internal class MotorLog {
    val trace = CommandTrace()
    private var hello = -1L
    private var first = -1L
    private var previous = -1L
    private var firstLaunch = -1L
    private var launch = -1L
    private var observed = -1L
    private var cycles = 0
    private var confirmations = 0
    private var landChecks = 0
    private var neverSpun = false
    var decodedFrames: Int? = null
    private var stopFrames: Int? = null
    private var lastStop = -1L
    private var restart = ""
    private var lastLift = -1L
    private var neutralBeforeLand = ""
    private var runStops = 0
    private val history = ArrayDeque<String>()
    private var landTime = -1L
    private var landRequests = 0
    private var lastRetry = -1L
    private var runTakeoffs = 0
    private var runLift = 0
    private val landCounts = mutableListOf<Int>()
    private var previousLand = false
    private var stopTime = -1L
    private var pilotStops = 0
    private var betweenStops = 0
    private var checkedStops = 0
    private var directionOpen = false
    private var directionChecks = 0
    private var directionPackets = 0
    private var directionLights = 0
    private var directionDelay = ""
    private var directionMinA = 128
    private var directionMaxA = 128
    private var directionMinC = 128
    private var directionMaxC = 128
    private var directionLast = -1L
    private var directionFirst = -1L
    private var gestureCount = 0
    private val gestures = ArrayDeque<String>()
    var lastGesture = ""
        private set
    private var gesturePackets = 0
    private var reconnects = 0
    private var automaticRequests = 0
    private var reconnectPackets = 0
    private var lastReconnectDelay = ""
    private var lightChecks = 0
    private var lastStopOrigin: StopOrigin? = null
    var stickCenteredAt = -1L
    var landCause: LandCause? = null
    private var videoPort = -1
    private var controlPort = -1
    private var destination = -1
    private var maxGap = 0L
    private var centered = 0
    private var take = 0
    private var land = 0
    private var stop = 0
    private var different = 0
    private var total = 0

    // Independent vectors from the labeled RCFPVPro capture. Never sent by this class.
    private fun bytes(hex: String) = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private val reference = listOf("0000","0101","0202","0404").map {
        bytes("cc5a0183096680808080" + it + "9974")
    }

    fun record(at: Long, source: Int, dest: Int, data: ByteArray) {
        trace.add(at,source,data)
        if (hello < 0) {
            if (source != 7070 || dest != 7080 || !data.contentEquals(bytes("cc5a01820236b7"))) different++
            hello = at
            videoPort = source
            destination = dest
            return
        }
        if (source == 7070) {
            if (dest == 7080 && data.contentEquals(bytes("cc5a01820236b7")) &&
                reconnectPackets < reconnects * TriggerSession.RECONNECT_COPIES) reconnectPackets++
            else different++
            return
        }
        if (first < 0) { first = at; controlPort = source }
        if (previous >= 0) maxGap = maxOf(maxGap,at - previous)
        previous = at
        total++
        if (source != 7060 || dest != 7080 || !Wire.valid(data)) { different++; return }
        val isLand = data.contentEquals(reference[2])
        if (isLand && !previousLand) landCounts.add(0)
        previousLand = isLand
        when {
            data.contentEquals(reference[0]) -> if (launch < 0) centered++
            data.contentEquals(reference[1]) -> {
                if (launch < 0 || observed >= 0) {
                    restart = afterStop(at,decodedFrames)
                    lastStop = -1L
                    stopFrames = null
                    runStops = 0
                    lastLift = -1L
                    neutralBeforeLand = ""
                    if (firstLaunch < 0) firstLaunch = at
                    if (observed >= 0) landCause = null
                    launch = at
                    stopTime = -1L
                    landTime = -1L
                    landRequests = 0
                    lastRetry = -1L
                    runTakeoffs = 0
                    runLift = 0
                    landCounts.clear()
                    observed = -1L
                    cycles++
                }
                runTakeoffs++
                take++
            }
            isLand -> {
                if (landTime < 0) {
                    landTime = at
                    if (lastLift >= 0L) neutralBeforeLand = "\nLast lift to Land  ${delay(lastLift,at)}"
                }
                landCounts[landCounts.lastIndex]++
                land++
            }
            data.contentEquals(reference[3]) -> {
                endGesture()
                if (stopTime < 0) stopTime = at
                lastStop = at
                stopFrames = decodedFrames
                stop++
                if (launch >= 0 && observed < 0) runStops++
            }
            directionOpen && observed >= 0 && data[10].toInt() == 0 &&
                data[7] == 128.toByte() && data[9] == 128.toByte() &&
                (data[6].toInt() and 255) in 86..170 && (data[8].toInt() and 255) in 1..255 -> {
                val a = data[6].toInt() and 255
                val c = data[8].toInt() and 255
                if (directionLast < 0) {
                    directionFirst = at
                    directionMinA = a
                    directionMaxA = a
                    directionMinC = c
                    directionMaxC = c
                    directionDelay = delay(lastStop,at)
                }
                directionMinA = minOf(directionMinA,a)
                directionMaxA = maxOf(directionMaxA,a)
                directionMinC = minOf(directionMinC,c)
                directionMaxC = maxOf(directionMaxC,c)
                gesturePackets++
                directionPackets++
                directionLast = at
            }
            observed >= 0 -> different++
            // After launch a partial trigger may change one height field by up to 12.
            data[10].toInt() != 0 || launch < 0 || data[6] != 128.toByte() || data[9] != 128.toByte() ||
                (7..8).count { data[it] != 128.toByte() } > 1 ||
                (7..8).any { (data[it].toInt() and 255) !in 116..140 } -> different++
            else -> { runLift++; lastLift = at }
        }
    }

    // Called immediately after recording the first successful send for a gesture or timer.
    fun noteLandingRequest(number: Int, cause: LandCause?) {
        if (number == 1) landCause = cause else lastRetry = previous
        landRequests = number
    }

    fun noteEmergency(source: StopOrigin) {
        pilotStops++
        if (observed >= 0) betweenStops++
        lastStopOrigin = source
    }

    fun noteDirection() {
        directionOpen = true
        gesturePackets = 0
        directionLast = -1L
        lastGesture = ""
    }

    fun endGesture() {
        if (!directionOpen) return
        directionOpen = false
        if (gesturePackets == 0) return
        gestureCount++
        val axes = "A $directionMinA–$directionMaxA   ·   C $directionMinC–$directionMaxC"
        lastGesture = "$gesturePackets packets   ·   $axes"
        if (gestures.size == 3) gestures.removeFirst()
        gestures.addLast("Move $gestureCount   ·   +$directionDelay   ·   $lastGesture")
    }

    fun noteDirectionCheck() {
        directionOpen = false
        directionChecks++
    }

    fun noteDirectionLight() { directionLights++ }

    fun noteReconnect(at: Long, automatic: Boolean = false) {
        if (automatic) automaticRequests++
        reconnects++
        lastReconnectDelay = delay(lastStop,at)
    }

    fun noteLightCheck() { lightChecks++ }

    // Timestamps describe local operations. This is a pilot report, never telemetry.
    private fun delay(a: Long, b: Long) = String.format(Locale.US,"%.2f s",(b-a)/1000.0)

    private fun afterStop(at: Long, frames: Int?): String {
        if (lastStop < 0 || at < lastStop) return ""
        val before = stopFrames
        val video = if (frames != null && before != null && frames >= before)
            "   ·   ${frames-before} new video frames" else ""
        return "\nSince last stop  ${delay(lastStop,at)}$video"
    }

    private fun runPackets(): String {
        val counts = when {
            landCounts.isEmpty() -> "0"
            landCounts.size <= 4 -> landCounts.joinToString(" + ")
            else -> "${landCounts.sum()} total"
        }
        val requests = when {
            landRequests == 0 -> ""
            landRequests == 1 -> "\n1 landing request"
            else -> "\n$landRequests landing requests   ·   Last retry +${delay(launch,lastRetry)}"
        }
        val stops = if (runStops > 0) "    ·    Stop $runStops" else ""
        return "Takeoff $runTakeoffs    ·    Land $counts    ·    Lift $runLift$stops$requests" +
            neutralBeforeLand + restart
    }

    fun confirmStationary(at: Long) {
        if (launch < 0 || landTime < 0 || observed >= 0) return
        observed = at
        confirmations++
        landChecks++
        if (history.size == 3) history.removeFirst()
        val repeated = if (landCounts.size > 1) "   ·   ${landCounts.size} bursts" else ""
        history.addLast("Run $cycles   ·   ${landCause?.label ?: "Land"} +${delay(launch,landTime)}$repeated\n" +
            "Checked +${delay(launch,at)}    ·    Land to check  ${delay(landTime,at)}\n" + runPackets())
    }

    // Checking a stop in standby must never turn three completed runs into four.
    fun confirmEmergency(at: Long) {
        if (launch < 0 || stopTime < 0) return
        checkedStops++
        if (observed < 0) {
            observed = at
            confirmations++
            if (history.size == 3) history.removeFirst()
            val landInfo = if (landTime < 0) "" else "    ·    Land +${delay(launch,landTime)}"
            history.addLast("Run $cycles   ·   Emergency stop +${delay(launch,stopTime)}$landInfo\n" +
                "Checked +${delay(launch,at)}    ·    ${lastStopOrigin?.label}\n" + runPackets())
        }
        stopTime = -1L
    }

    // This is a terminal pilot observation, never a completed spin or a landing.
    fun noSpin(at: Long) {
        if (launch < 0 || observed >= 0) return
        neverSpun = true
        observed = at
        if (stopTime >= 0) checkedStops++
        val stopInfo = if (stopTime >= 0) "\nEmergency stop +${delay(launch,stopTime)}" else ""
        if (history.size == 3) history.removeFirst()
        history.addLast("Run $cycles   ·   No spin reported$stopInfo\n" + runPackets())
        stopTime = -1L
    }

    fun headline(): String = when {
        launch < 0 -> "No takeoff sent"
        neverSpun -> "No motor start observed"
        observed >= 0 && stopTime < 0 -> if (pilotStops > 0) "Session included emergency stop" else "Session ended"
        observed >= 0 -> "Stop requested after check"
        stopTime < 0 -> "Stop send failed"
        landTime < 0 -> "Stop requested"
        landCause == LandCause.CROSS -> "Cross requested landing"
        landCause == LandCause.TIMER -> "Timer requested landing"
        landCause == LandCause.BOTH -> "Cross and timer coincided"
        else -> "Landing requested"
    }

    fun summary(frames: Int): String {
        return buildString {
            if (cycles > 0) {
                append("Spins seen by pilot  $confirmations / $cycles\n")
                append("Stopped after Land  $landChecks    ·    After emergency  ${confirmations-landChecks}\n")
                if (pilotStops > 0) {
                    append("Pilot stops  $pilotStops    ·    Between runs  $betweenStops\n")
                    append("Stop checks  $checkedStops    ·    Last via ${lastStopOrigin?.label}\n")
                    if (directionPackets > 0) {
                        append("Direction packets  $directionPackets   ·   Still checks  $directionChecks\n")
                        if (gestures.size > 1) gestures.dropLast(1).forEach { append("$it\n") }
                        if (directionLast >= 0) {
                            append("Last stop to movement  $directionDelay\n")
                            append("Right stick span  ${delay(directionFirst,directionLast)}   ·   A $directionMinA–$directionMaxA   ·   C $directionMinC–$directionMaxC\n")
                        }
                        append("No rapid blink reported after movement  $directionLights\n")
                    }
                    if (reconnects > 0) {
                        if (automaticRequests > 0) append("Automatic reconnects  $automaticRequests\n")
                        append("Reconnect requests  $reconnects    ·    Packets sent  $reconnectPackets\n")
                        append("Last stop to reconnect  $lastReconnectDelay\n")
                        append("No rapid blink reported after reconnect  $lightChecks\n")
                    }
                }
                for (entry in history) append("\n$entry\n")
                if (observed >= 0 && stopTime >= 0) append("Emergency stop after confirmation\n")
                append("\n")
            }
            if (launch >= 0 && observed < 0) {
                append("Run $cycles   ·   Unconfirmed")
                if (landTime >= 0) append("   ·   ${landCause?.label ?: "Source unknown"}")
                append("\n")
                append(if (landTime >= 0) "Land +${delay(launch,landTime)}" else "No land")
                append(if (stopTime >= 0) "    ·    Stop +${delay(launch,stopTime)}" else "    ·    No stop sent")
                if (landTime >= 0) {
                    append("\nLand bursts  ${landCounts.size}")
                    if (stopTime >= 0) append("    ·    Land to stop  ${delay(landTime,stopTime)}")
                }
                append("\n${runPackets()}\n\n")
            }
            if (cycles > 0) append("Session totals\n")
            if (lastStop >= 0) append(afterStop(previous,decodedFrames).trimStart() + "\n")
            append("Camera frames  $frames    ·    Controls  $total")
            if (hello < 0) { append("\nNo startup packet sent."); return@buildString }
            if (first < 0) { append("\nNo controls sent."); return@buildString }
            append("\nUDP  $videoPort / $controlPort  →  $destination")
            if (stickCenteredAt >= first) {
                append("\nStartup to stick  ${delay(hello,stickCenteredAt)}")
                append("\nStick centered  ${delay(first,stickCenteredAt)} into controls")
            }
            append("\nCamera only  ${delay(hello,first)}")
            if (firstLaunch >= 0) append("    ·    Centered  ${delay(first,firstLaunch)}")
            append(if (launch >= 0) "\nNeutral before launch  $centered" else "\nNeutral packets  $centered")
            append("\nTakeoff  $take    ·    Land  $land    ·    Stop  $stop")
            append("\nLongest gap  $maxGap ms    ·    Mismatches  $different")
        }
    }
}

/** Local sending boundary shared by the motor test and the loopback regression test. */
internal class MotorSender(
    private val host: InetAddress,
    private val log: MotorLog,
    private val clock: () -> Long
) {
    fun send(socket: DatagramSocket, data: ByteArray) {
        val packet = DatagramPacket(data, data.size, host, Wire.DEST)
        socket.send(packet)
        log.record(clock(), socket.localPort, packet.port, data)
    }
}

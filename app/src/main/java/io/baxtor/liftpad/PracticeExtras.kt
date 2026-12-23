package io.baxtor.liftpad

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.roundToInt

/** A local teaching aid. These gestures never create a Pad, MotorCommand or packet. */
internal class PracticeExtras {
    enum class Key { SQUARE, L1, R3 }

    var headless = false
        private set
    var choosingFlip = false
        private set
    var showHeading = false
        private set
    var message = "Try Square, L1 or R3. These controls only work in practice."
        private set

    fun press(key: Key, pad: Pad) {
        val cancel = choosingFlip
        choosingFlip = false
        showHeading = key == Key.L1
        message = when (key) {
            Key.SQUARE -> if (pad.centered())
                "Gyro calibration preview. A stationary drone on a flat surface learns what level means."
                else "Center the sticks and release both triggers and face buttons to preview calibration."
            Key.L1 -> {
                headless = !headless
                if (headless) "Try the left stick. The nose has turned right, but forward still follows the original heading."
                else "Headless off. Try the left stick again. Forward now follows the nose to your right."
            }
            Key.R3 -> when {
                cancel -> "Flip cancelled."
                abs(pad.leftX) >= .10f || abs(pad.leftY) >= .10f -> "Center the left stick, then click R3 to preview a flip."
                else -> {
                    choosingFlip = true
                    "Push the left stick in one direction to preview a 360° flip. Click R3 again to cancel."
                }
            }
        }
    }

    // Example with the original heading at the top and the nose turned 90° clockwise.
    fun heading(pad: Pad): String {
        val x = pad.leftX
        val y = pad.leftY
        if (maxOf(abs(x),abs(y)) !in .15f..1f) return "Nose →      Stick centered"
        val arrows = "↑↗→↘↓↙←↖"
        val dir = (atan2(x,-y) * 4 / Math.PI).roundToInt() and 7
        val travel = if (headless) dir else (dir + 2) and 7
        return "Nose →      Stick ${arrows[dir]}      Travel ${arrows[travel]}"
    }

    fun move(pad: Pad) {
        if (!choosingFlip) return
        val x = pad.leftX
        val y = pad.leftY
        if (maxOf(abs(x),abs(y)) !in .5f..1f) return
        val direction = if (abs(x) > abs(y)) {
            if (x > 0) "right" else "left"
        } else if (y < 0) "forward" else "backward"
        choosingFlip = false
        message = "Flip preview. The drone would rotate 360° $direction. Click R3 to try another direction."
    }
}

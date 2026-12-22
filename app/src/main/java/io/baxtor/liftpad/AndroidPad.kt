package io.baxtor.liftpad

import android.view.InputDevice
import android.view.MotionEvent

object AndroidPad {
    fun read(event: MotionEvent, device: InputDevice, raw: Pad): Pad {
        fun range(axis: Int) = device.getMotionRange(axis, event.source) ?: device.getMotionRange(axis)
        fun stick(axis: Int) = event.getAxisValue(axis).coerceIn(-1f, 1f)
        fun trigger(axis: Int, alternate: Int, digital: Float): Float {
            val reported = range(axis) ?: range(alternate) ?: return digital
            if (reported.range <= 0f) return 0f
            return ((event.getAxisValue(reported.axis) - reported.min) / reported.range).coerceIn(0f, 1f)
        }
        val z = range(MotionEvent.AXIS_Z)
        val rightZ = z != null && z.min < 0f && z.max > 0f
        return Pad(
            stick(MotionEvent.AXIS_X), stick(MotionEvent.AXIS_Y),
            stick(if (rightZ) MotionEvent.AXIS_Z else MotionEvent.AXIS_RX),
            stick(if (rightZ) MotionEvent.AXIS_RZ else MotionEvent.AXIS_RY),
            trigger(MotionEvent.AXIS_LTRIGGER, MotionEvent.AXIS_BRAKE, raw.l2),
            trigger(MotionEvent.AXIS_RTRIGGER, MotionEvent.AXIS_GAS, raw.r2)
        )
    }
}

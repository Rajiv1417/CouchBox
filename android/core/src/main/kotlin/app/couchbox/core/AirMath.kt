package app.couchbox.core

import kotlin.math.min
import kotlin.math.sqrt

/**
 * Air-mouse maths for a phone held like a TV remote, its top edge pointing at the TV.
 *
 * The gyro reports turning in the phone's own axes, which change meaning as the phone is
 * tilted. Using gravity, the turning is split into:
 *  - yaw: turning about the room's vertical axis (left/right on screen), whatever the tilt;
 *  - pitch: tipping the top edge up or down (up/down on screen).
 * Rolling the phone about its own long axis moves neither, like an LG Magic Remote.
 */
object AirMath {
    /** Counts per radian at slow speed, before the user's speed setting. */
    const val BASE_GAIN = 1600f
    /** How much faster the pointer goes for fast turns (pointer acceleration). */
    const val ACCEL = 0.6f
    /** Turning slower than this (rad/s) is treated as a steady hand. */
    const val DEAD_BAND = 0.02f

    /**
     * @param wx, wy, wz gyro rates in the phone's frame, rad/s
     * @param ux, uy, uz unit vector pointing up (from the gravity sensor), phone's frame
     * @return yaw rate (turning left = positive) and pitch rate (top edge up = positive), rad/s
     */
    fun rates(wx: Float, wy: Float, wz: Float, ux: Float, uy: Float, uz: Float): FloatArray {
        val yaw = wx * ux + wy * uy + wz * uz
        // Pitch axis: the phone's pointing direction (0, 1, 0) crossed with "up", made unit length.
        val ax = uz
        val az = -ux
        val n = sqrt(ax * ax + az * az)
        val pitch = if (n > 0.2f) (wx * ax + wz * az) / n else wx
        return floatArrayOf(yaw, pitch)
    }

    /** Counts per radian for a turn at [speed] rad/s, with the user's [sensitivity] (1 = normal). */
    fun gain(speed: Float, sensitivity: Float): Float = BASE_GAIN * sensitivity * (1f + ACCEL * min(speed, 3f))
}

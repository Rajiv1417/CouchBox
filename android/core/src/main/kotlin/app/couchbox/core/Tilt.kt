package app.couchbox.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.sign

/**
 * Turns the phone's orientation quaternion (screen frame -> world frame, world z = up)
 * into two tilt angles in degrees:
 *  - roll: right edge of the screen down = positive
 *  - pitch: top edge tipped away from the player = negative
 */
object Tilt {
    private const val RAD_TO_DEG = (180.0 / PI).toFloat()

    fun angles(qx: Float, qy: Float, qz: Float, qw: Float): FloatArray {
        // Gravity (0, 0, -1) rotated into the screen frame by the inverse quaternion.
        val g = rotateByInverse(qx, qy, qz, qw, 0f, 0f, -1f)
        val roll = asin(g[0].coerceIn(-1f, 1f)) * RAD_TO_DEG
        val pitch = atan2(g[2], -g[1]) * RAD_TO_DEG
        return floatArrayOf(roll, pitch)
    }

    /** Rotates v by the conjugate of the unit quaternion (x, y, z, w). */
    fun rotateByInverse(x: Float, y: Float, z: Float, w: Float, vx: Float, vy: Float, vz: Float): FloatArray {
        val ux = -x
        val uy = -y
        val uz = -z
        // t = 2 * (u x v)
        val tx = 2f * (uy * vz - uz * vy)
        val ty = 2f * (uz * vx - ux * vz)
        val tz = 2f * (ux * vy - uy * vx)
        // v' = v + w * t + u x t
        return floatArrayOf(
            vx + w * tx + (uy * tz - uz * ty),
            vy + w * ty + (uz * tx - ux * tz),
            vz + w * tz + (ux * ty - uy * tx),
        )
    }

    fun deadZone(v: Float, dz: Float): Float = if (abs(v) <= dz) 0f else sign(v) * (abs(v) - dz)

    fun wrap180(v: Float): Float {
        var a = v % 360f
        if (a > 180f) a -= 360f
        if (a < -180f) a += 360f
        return a
    }
}

/** One-euro filter: steady when the input moves slowly, quick when it moves fast. */
class OneEuro(
    private val minCutoff: Float = 1.5f,
    private val beta: Float = 0.05f,
    private val dCutoff: Float = 1.0f,
) {
    private var xPrev = 0f
    private var dxPrev = 0f
    private var hasPrev = false

    private fun alpha(cutoff: Float, dt: Float): Float {
        val tau = 1f / (2f * PI.toFloat() * cutoff)
        return 1f / (1f + tau / dt)
    }

    fun filter(x: Float, dt: Float): Float {
        if (!hasPrev || dt <= 0f) {
            hasPrev = true
            xPrev = x
            dxPrev = 0f
            return x
        }
        val dx = (x - xPrev) / dt
        val dxHat = dxPrev + alpha(dCutoff, dt) * (dx - dxPrev)
        val cutoff = minCutoff + beta * abs(dxHat)
        val xHat = xPrev + alpha(cutoff, dt) * (x - xPrev)
        xPrev = xHat
        dxPrev = dxHat
        return xHat
    }

    fun reset() {
        hasPrev = false
    }
}

package app.couchbox.core

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals

class TiltTest {
    private fun qmul(a: FloatArray, b: FloatArray): FloatArray {
        val (ax, ay, az, aw) = a
        val (bx, by, bz, bw) = b
        return floatArrayOf(
            aw * bx + ax * bw + ay * bz - az * by,
            aw * by - ax * bz + ay * bw + az * bx,
            aw * bz + ax * by - ay * bx + az * bw,
            aw * bw - ax * bx - ay * by - az * bz,
        )
    }

    private fun axisAngle(x: Float, y: Float, z: Float, deg: Float): FloatArray {
        val h = (deg * PI / 360.0).toFloat()
        return floatArrayOf(x * sin(h), y * sin(h), z * sin(h), cos(h))
    }

    // Phone upright in landscape, screen facing the player: screen y points at world up.
    private val upright = axisAngle(1f, 0f, 0f, 90f)

    private fun angles(q: FloatArray) = Tilt.angles(q[0], q[1], q[2], q[3])

    @Test
    fun uprightIsLevel() {
        val a = angles(upright)
        assertEquals(0f, a[0], 0.01f)
        assertEquals(0f, a[1], 0.01f)
    }

    @Test
    fun rightEdgeDownIsPositiveRoll() {
        // Clockwise as the player sees it = negative rotation about the screen's z axis.
        val a = angles(qmul(upright, axisAngle(0f, 0f, 1f, -20f)))
        assertEquals(20f, a[0], 0.01f)
        assertEquals(0f, a[1], 0.5f)
    }

    @Test
    fun topEdgeAwayIsNegativePitch() {
        // Tipping the top edge away rotates the phone negatively about its x axis.
        val a = angles(qmul(upright, axisAngle(1f, 0f, 0f, -20f)))
        assertEquals(0f, a[0], 0.01f)
        assertEquals(-20f, a[1], 0.01f)
    }

    @Test
    fun deadZoneAndWrap() {
        assertEquals(0f, Tilt.deadZone(2.5f, 3f))
        assertEquals(2f, Tilt.deadZone(5f, 3f), 0.001f)
        assertEquals(-2f, Tilt.deadZone(-5f, 3f), 0.001f)
        assertEquals(-170f, Tilt.wrap180(190f), 0.001f)
        assertEquals(170f, Tilt.wrap180(-190f), 0.001f)
    }
}

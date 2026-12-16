package app.couchbox.core

import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AirMathTest {
    private val eps = 0.001f

    @Test
    fun flatPhoneTurningLeftIsYaw() {
        val r = AirMath.rates(0f, 0f, 1f, 0f, 0f, 1f)
        assertEquals(1f, r[0], eps)
        assertEquals(0f, r[1], eps)
    }

    @Test
    fun flatPhoneTippingTopUpIsPitch() {
        val r = AirMath.rates(1f, 0f, 0f, 0f, 0f, 1f)
        assertEquals(0f, r[0], eps)
        assertEquals(1f, r[1], eps)
    }

    @Test
    fun tiltedPhoneTurningAboutRoomVerticalIsPureYaw() {
        // Top edge raised 30 degrees: "up" in the phone's frame is (0, sin30, cos30).
        val ux = 0f
        val uy = sin(Math.toRadians(30.0)).toFloat()
        val uz = cos(Math.toRadians(30.0)).toFloat()
        // Turning about the room's vertical at 1 rad/s shows up on the phone's y and z gyro axes.
        val r = AirMath.rates(0f, uy, uz, ux, uy, uz)
        assertEquals(1f, r[0], eps)
        assertEquals(0f, r[1], eps)
    }

    @Test
    fun rollingThePhoneMovesNothing() {
        // Rotating about the pointing axis (phone's y) while flat.
        val r = AirMath.rates(0f, 1f, 0f, 0f, 0f, 1f)
        assertEquals(0f, r[0], eps)
        assertEquals(0f, r[1], eps)
    }

    @Test
    fun fasterTurnsGetMoreGain() {
        assertTrue(AirMath.gain(2f, 1f) > AirMath.gain(0.2f, 1f))
        assertTrue(AirMath.gain(1f, 1.5f) > AirMath.gain(1f, 1f))
        assertEquals(AirMath.gain(3f, 1f), AirMath.gain(10f, 1f), eps)   // capped
    }
}

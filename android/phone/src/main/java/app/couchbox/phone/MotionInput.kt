package app.couchbox.phone

import android.app.Activity
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.view.Surface
import kotlin.math.sqrt

/**
 * Reads the fused orientation (game rotation vector) and the gyro, both remapped
 * to the screen frame: x = right edge of the screen, y = top edge, z = out of the screen.
 */
class MotionInput(private val activity: Activity) : SensorEventListener {
    private val sm = activity.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val rotationSensor: Sensor? =
        sm.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR) ?: sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
    private val gyroSensor: Sensor? = sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE)

    private val lock = Any()
    private val rIn = FloatArray(9)
    private val rOut = FloatArray(9)
    private val quat = floatArrayOf(0f, 0f, 0f, 1f)
    private val rate = FloatArray(3)

    val hasRotation: Boolean get() = rotationSensor != null

    fun start() {
        rotationSensor?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        gyroSensor?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
    }

    fun stop() {
        sm.unregisterListener(this)
    }

    /** Orientation as x, y, z, w. */
    fun quaternion(): FloatArray = synchronized(lock) { quat.copyOf() }

    /** Rotation rate in rad/s, screen frame. */
    fun gyro(): FloatArray = synchronized(lock) { rate.copyOf() }

    private fun displayRotation(): Int =
        if (Build.VERSION.SDK_INT >= 30) {
            activity.display?.rotation ?: Surface.ROTATION_0
        } else {
            @Suppress("DEPRECATION")
            activity.windowManager.defaultDisplay.rotation
        }

    override fun onSensorChanged(event: SensorEvent) {
        val rotation = displayRotation()
        when (event.sensor.type) {
            Sensor.TYPE_GAME_ROTATION_VECTOR, Sensor.TYPE_ROTATION_VECTOR -> {
                val v = if (event.values.size > 4) event.values.copyOf(4) else event.values
                SensorManager.getRotationMatrixFromVector(rIn, v)
                val axisX: Int
                val axisY: Int
                when (rotation) {
                    Surface.ROTATION_90 -> {
                        axisX = SensorManager.AXIS_Y; axisY = SensorManager.AXIS_MINUS_X
                    }
                    Surface.ROTATION_180 -> {
                        axisX = SensorManager.AXIS_MINUS_X; axisY = SensorManager.AXIS_MINUS_Y
                    }
                    Surface.ROTATION_270 -> {
                        axisX = SensorManager.AXIS_MINUS_Y; axisY = SensorManager.AXIS_X
                    }
                    else -> {
                        axisX = SensorManager.AXIS_X; axisY = SensorManager.AXIS_Y
                    }
                }
                SensorManager.remapCoordinateSystem(rIn, axisX, axisY, rOut)
                val q = matrixToQuaternion(rOut)
                synchronized(lock) { q.copyInto(quat) }
            }
            Sensor.TYPE_GYROSCOPE -> {
                val gx = event.values[0]
                val gy = event.values[1]
                val gz = event.values[2]
                val r = when (rotation) {
                    Surface.ROTATION_90 -> floatArrayOf(-gy, gx, gz)
                    Surface.ROTATION_180 -> floatArrayOf(-gx, -gy, gz)
                    Surface.ROTATION_270 -> floatArrayOf(gy, -gx, gz)
                    else -> floatArrayOf(gx, gy, gz)
                }
                synchronized(lock) { r.copyInto(rate) }
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    /** Row-major 3x3 rotation matrix (screen -> world) to quaternion x, y, z, w. */
    private fun matrixToQuaternion(m: FloatArray): FloatArray {
        val m00 = m[0]; val m01 = m[1]; val m02 = m[2]
        val m10 = m[3]; val m11 = m[4]; val m12 = m[5]
        val m20 = m[6]; val m21 = m[7]; val m22 = m[8]
        val trace = m00 + m11 + m22
        val x: Float
        val y: Float
        val z: Float
        val w: Float
        if (trace > 0f) {
            val s = sqrt(trace + 1f) * 2f
            w = 0.25f * s; x = (m21 - m12) / s; y = (m02 - m20) / s; z = (m10 - m01) / s
        } else if (m00 > m11 && m00 > m22) {
            val s = sqrt(1f + m00 - m11 - m22) * 2f
            w = (m21 - m12) / s; x = 0.25f * s; y = (m01 + m10) / s; z = (m02 + m20) / s
        } else if (m11 > m22) {
            val s = sqrt(1f + m11 - m00 - m22) * 2f
            w = (m02 - m20) / s; x = (m01 + m10) / s; y = 0.25f * s; z = (m12 + m21) / s
        } else {
            val s = sqrt(1f + m22 - m00 - m11) * 2f
            w = (m10 - m01) / s; x = (m02 + m20) / s; y = (m12 + m21) / s; z = 0.25f * s
        }
        return floatArrayOf(x, y, z, w)
    }
}

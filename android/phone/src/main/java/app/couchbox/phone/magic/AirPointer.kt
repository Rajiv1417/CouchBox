package app.couchbox.phone.magic

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import app.couchbox.core.AirMath
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * Turns the phone's turning (gyro) into pointer movement, LG Magic Remote style: point the
 * phone's top edge at the TV and move it. Movement is gathered from the sensors and sent to
 * the TV 100 times a second through [onMove] (Wi-Fi or Bluetooth, whichever is connected).
 */
class AirPointer(context: Context, private val onMove: (Int, Int) -> Unit) : SensorEventListener {
    private val sm = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val gyro: Sensor? = sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    private val gravity: Sensor? = sm.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

    val available: Boolean get() = gyro != null

    /** 1 = normal; the screen offers slow (0.6) and fast (1.5). */
    @Volatile var sensitivity = 1f
    /** Off = only the buttons and D-pad work. */
    @Volatile var enabled = true
    /** True while a finger is on the click pad, so pressing doesn't nudge the pointer. */
    @Volatile var touching = false

    private val lock = Any()
    private val up = floatArrayOf(0f, 0f, 1f)
    private val rate = FloatArray(3)
    private var accX = 0f
    private var accY = 0f
    private var lastNs = 0L
    private var scheduler: ScheduledExecutorService? = null

    fun start() {
        if (gyro == null || scheduler != null) return
        lastNs = 0L
        // FASTEST needs HIGH_SAMPLING_RATE_SENSORS on Android 12+ (declared in the manifest);
        // if a phone still refuses, the GAME rate (about 50 a second) is plenty for a pointer.
        val fast = try {
            sm.registerListener(this, gyro, SensorManager.SENSOR_DELAY_FASTEST)
        } catch (e: SecurityException) {
            false
        }
        if (!fast) sm.registerListener(this, gyro, SensorManager.SENSOR_DELAY_GAME)
        gravity?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        val s = Executors.newSingleThreadScheduledExecutor()
        s.scheduleAtFixedRate({ flush() }, 10, 10, TimeUnit.MILLISECONDS)
        scheduler = s
    }

    fun stop() {
        sm.unregisterListener(this)
        scheduler?.shutdownNow()
        scheduler = null
        synchronized(lock) {
            accX = 0f
            accY = 0f
        }
    }

    override fun onSensorChanged(event: SensorEvent) {
        when (event.sensor.type) {
            Sensor.TYPE_GYROSCOPE -> onGyro(event)
            Sensor.TYPE_GRAVITY -> setUp(event.values, 1f)
            Sensor.TYPE_ACCELEROMETER -> setUp(event.values, 0.1f)   // no gravity sensor: smooth the raw accelerometer
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    private fun setUp(v: FloatArray, blend: Float) {
        val n = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2])
        if (n < 1f) return
        synchronized(lock) {
            for (i in 0..2) up[i] += (v[i] / n - up[i]) * blend
            val m = sqrt(up[0] * up[0] + up[1] * up[1] + up[2] * up[2])
            if (m > 0f) for (i in 0..2) up[i] /= m
        }
    }

    private fun onGyro(e: SensorEvent) {
        if (lastNs == 0L) {
            lastNs = e.timestamp
            return
        }
        val dt = ((e.timestamp - lastNs) / 1e9f).coerceIn(0f, 0.05f)
        lastNs = e.timestamp
        for (i in 0..2) rate[i] += (e.values[i] - rate[i]) * 0.5f   // light smoothing against hand tremor
        if (!enabled || touching) return
        synchronized(lock) {
            val r = AirMath.rates(rate[0], rate[1], rate[2], up[0], up[1], up[2])
            val speed = hypot(r[0], r[1])
            if (speed < AirMath.DEAD_BAND) return
            val g = AirMath.gain(speed, sensitivity)
            accX += -r[0] * g * dt   // turning left (positive yaw) moves the pointer left
            accY += -r[1] * g * dt   // tipping the top edge up moves the pointer up
        }
    }

    private fun flush() {
        val dx: Int
        val dy: Int
        synchronized(lock) {
            dx = accX.toInt().coerceIn(-127, 127)
            dy = accY.toInt().coerceIn(-127, 127)
            accX -= dx
            accY -= dy
        }
        if (dx != 0 || dy != 0) onMove(dx, dy)
    }
}

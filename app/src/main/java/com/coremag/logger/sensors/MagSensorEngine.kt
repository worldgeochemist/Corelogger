package com.coremag.logger.sensors

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import com.coremag.logger.model.OrientationMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

data class MagReading(
    val mx: Float = 0f, val my: Float = 0f, val mz: Float = 0f,
    val x: Float = 0f, val y: Float = 0f, val z: Float = 0f,
    val f: Float = 0f, val h: Float = 0f, val inc: Float = 0f, val dec: Float = 0f,
    val pitch: Float = 0f, val roll: Float = 0f, val azimuth: Float = 0f,
    val accuracy: Int = 0, val oriented: Boolean = false
)

/**
 * Reads the magnetometer and rotates every field vector from the phone's own axes into a
 * level, north-up frame (X north, Y east, Z down). Because the rotation uses the full 3-D
 * orientation, the result is the same whether the phone is tilted or turned: this is the
 * tilt correction and azimuth correction. Total field F = |B| needs no correction.
 */
class MagSensorEngine(context: Context) : SensorEventListener {
    private val sm = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val magSensor: Sensor? = sm.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)
    private val gravSensor: Sensor? = sm.getDefaultSensor(Sensor.TYPE_GRAVITY)
    private val accSensor: Sensor? = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val rotSensor: Sensor? = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
    private val gameSensor: Sensor? = sm.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)

    val hasMagnetometer get() = magSensor != null
    val hasGyroOrientation get() = gameSensor != null
    val hasFused get() = rotSensor != null
    val magnetometerInfo: String
        get() = magSensor?.let { "${it.vendor} ${it.name} · res ${"%.3f".format(it.resolution)} µT" } ?: "No magnetometer"

    @Volatile var mode = OrientationMode.MAGNETIC
    @Volatile var declinationDeg = 0.0

    private val grav = FloatArray(3); @Volatile private var haveGrav = false
    private val mag = FloatArray(3)
    @Volatile private var rot: FloatArray? = null
    @Volatile private var game: FloatArray? = null
    @Volatile private var yawOffset = 0.0
    @Volatile var headingZeroed = false; private set
    private var accuracy = 0
    private var running = false

    private val _reading = MutableStateFlow(MagReading())
    val reading: StateFlow<MagReading> = _reading

    private val lock = Any()
    private val sum = DoubleArray(10)
    private var n = 0

    fun start() {
        if (running) return
        running = true
        val d = SensorManager.SENSOR_DELAY_GAME
        magSensor?.let { sm.registerListener(this, it, d) }
        (gravSensor ?: accSensor)?.let { sm.registerListener(this, it, d) }
        rotSensor?.let { sm.registerListener(this, it, d) }
        gameSensor?.let { sm.registerListener(this, it, d) }
    }

    fun stop() {
        if (!running) return
        running = false
        sm.unregisterListener(this)
    }

    /** Gyro-locked mode: the phone's top edge currently points to north (or the core reference line). */
    fun zeroHeading(): Boolean {
        val g = game ?: return false
        val r = FloatArray(9)
        SensorManager.getRotationMatrixFromVector(r, g)
        yawOffset = atan2(r[1].toDouble(), r[4].toDouble())
        headingZeroed = true
        return true
    }

    fun resetHeadingZero() { headingZeroed = false; yawOffset = 0.0 }

    override fun onAccuracyChanged(sensor: Sensor, acc: Int) {
        if (sensor.type == Sensor.TYPE_MAGNETIC_FIELD) accuracy = acc
    }

    override fun onSensorChanged(e: SensorEvent) {
        when (e.sensor.type) {
            Sensor.TYPE_MAGNETIC_FIELD -> {
                System.arraycopy(e.values, 0, mag, 0, 3)
                accuracy = e.accuracy
                compute()
            }
            Sensor.TYPE_GRAVITY -> { System.arraycopy(e.values, 0, grav, 0, 3); haveGrav = true }
            Sensor.TYPE_ACCELEROMETER -> {
                val a = 0.85f // low-pass to isolate gravity when no gravity sensor exists
                for (i in 0..2) grav[i] = if (haveGrav) a * grav[i] + (1 - a) * e.values[i] else e.values[i]
                haveGrav = true
            }
            Sensor.TYPE_ROTATION_VECTOR -> rot = e.values.copyOf(minOf(4, e.values.size))
            Sensor.TYPE_GAME_ROTATION_VECTOR -> game = e.values.copyOf(minOf(4, e.values.size))
        }
    }

    private fun compute() {
        val r = FloatArray(9)
        val ok = when (mode) {
            OrientationMode.MAGNETIC -> haveGrav && SensorManager.getRotationMatrix(r, null, grav, mag)
            OrientationMode.FUSED -> rot?.let { SensorManager.getRotationMatrixFromVector(r, it); true } ?: false
            OrientationMode.GYRO_LOCKED -> game?.let {
                SensorManager.getRotationMatrixFromVector(r, it); applyYawOffset(r, yawOffset); true
            } ?: false
        }
        val m0 = mag[0].toDouble(); val m1 = mag[1].toDouble(); val m2 = mag[2].toDouble()
        val f = sqrt(m0 * m0 + m1 * m1 + m2 * m2)
        if (!ok) {
            _reading.value = MagReading(mag[0], mag[1], mag[2], f = f.toFloat(), accuracy = accuracy, oriented = false)
            return
        }
        // R maps device coordinates to world (East, North, Up).
        val east = r[0] * m0 + r[1] * m1 + r[2] * m2
        val north = r[3] * m0 + r[4] * m1 + r[5] * m2
        val up = r[6] * m0 + r[7] * m1 + r[8] * m2
        // Optional rotation from the reference north to true north by the declination.
        val d = Math.toRadians(declinationDeg)
        val x = north * cos(d) - east * sin(d)
        val y = north * sin(d) + east * cos(d)
        val z = -up
        val h = hypot(x, y)
        val o = FloatArray(3)
        SensorManager.getOrientation(r, o)
        val az = (Math.toDegrees(o[0].toDouble()) + declinationDeg + 720.0) % 360.0
        val pitch = Math.toDegrees(o[1].toDouble())
        val roll = Math.toDegrees(o[2].toDouble())
        val rd = MagReading(
            mag[0], mag[1], mag[2], x.toFloat(), y.toFloat(), z.toFloat(), f.toFloat(), h.toFloat(),
            Math.toDegrees(atan2(z, h)).toFloat(), Math.toDegrees(atan2(y, x)).toFloat(),
            pitch.toFloat(), roll.toFloat(), az.toFloat(), accuracy, true
        )
        synchronized(lock) {
            sum[0] += m0; sum[1] += m1; sum[2] += m2
            sum[3] += x; sum[4] += y; sum[5] += z; sum[6] += f
            sum[7] += pitch; sum[8] += roll
            n++
        }
        _reading.value = rd
    }

    /** Mean of all oriented readings since the last call (one logged sample), or null if none arrived. */
    fun drain(): MagReading? {
        val cur = _reading.value
        synchronized(lock) {
            if (n == 0) return null
            val k = n.toDouble()
            val x = sum[3] / k; val y = sum[4] / k; val z = sum[5] / k
            val h = hypot(x, y)
            val out = MagReading(
                (sum[0] / k).toFloat(), (sum[1] / k).toFloat(), (sum[2] / k).toFloat(),
                x.toFloat(), y.toFloat(), z.toFloat(), (sum[6] / k).toFloat(), h.toFloat(),
                Math.toDegrees(atan2(z, h)).toFloat(), Math.toDegrees(atan2(y, x)).toFloat(),
                (sum[7] / k).toFloat(), (sum[8] / k).toFloat(), cur.azimuth, cur.accuracy, true
            )
            java.util.Arrays.fill(sum, 0.0); n = 0
            return out
        }
    }

    /** Rotate the world frame about the vertical so that heading 'off' becomes north. */
    private fun applyYawOffset(r: FloatArray, off: Double) {
        val c = cos(off).toFloat(); val s = sin(off).toFloat()
        for (j in 0..2) {
            val e = r[j]; val nn = r[3 + j]
            r[j] = e * c - nn * s
            r[3 + j] = nn * c + e * s
        }
    }
}

package com.daylight.camera.guidance

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.sqrt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class OrientationReading(
    val rollDeg: Float = 0f,
    val pitchDeg: Float = 0f,
    val angularVelocityRadPerSec: Float = 0f,
    val sensorAvailable: Boolean = false,
)

/**
 * Lifecycle-safe IMU orientation tracker using TYPE_ROTATION_VECTOR (with accelerometer fallback)
 * and TYPE_GYROSCOPE for steady-hand / panning detection.
 *
 * Coordinate convention (portrait camera held upright facing forward):
 * - pitchDeg = 0° when phone is vertical looking at the horizon, +/-90° when looking straight up/down.
 * - rollDeg = 0° when horizontal axis is level; positive = tilted clockwise, negative = counter-clockwise.
 */
class HorizonSensorTracker(context: Context) : SensorEventListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val rotationSensor: Sensor? = sensorManager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
    private val accelSensor: Sensor? = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val gyroSensor: Sensor? = sensorManager?.getDefaultSensor(Sensor.TYPE_GYROSCOPE)

    private val rotationMatrix = FloatArray(9)
    private val remappedMatrix = FloatArray(9)
    private val orientationAngles = FloatArray(3)

    private var smoothedRoll = 0f
    private var smoothedPitch = 0f
    private var smoothedGyro = 0f
    private var hasInitializedOrientation = false

    private val _reading = MutableStateFlow(OrientationReading())
    val reading: StateFlow<OrientationReading> = _reading.asStateFlow()

    fun start() {
        val manager = sensorManager ?: return
        hasInitializedOrientation = false
        val primary = rotationSensor ?: accelSensor
        if (primary != null) {
            manager.registerListener(this, primary, SensorManager.SENSOR_DELAY_UI)
        }
        if (gyroSensor != null) {
            manager.registerListener(this, gyroSensor, SensorManager.SENSOR_DELAY_UI)
        }
    }

    fun stop() {
        sensorManager?.unregisterListener(this)
    }

    override fun onSensorChanged(event: SensorEvent) {
        when (event.sensor.type) {
            Sensor.TYPE_ROTATION_VECTOR -> {
                SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
                // Remap for portrait camera upright orientation (Z pointing out the back lens).
                SensorManager.remapCoordinateSystem(
                    rotationMatrix,
                    SensorManager.AXIS_X,
                    SensorManager.AXIS_Z,
                    remappedMatrix,
                )
                SensorManager.getOrientation(remappedMatrix, orientationAngles)
                // orientationAngles[1] = pitch around X (0 when camera faces horizon), [2] = roll around Z
                val rawPitchDeg = Math.toDegrees(orientationAngles[1].toDouble()).toFloat()
                val rawRollDeg = Math.toDegrees(orientationAngles[2].toDouble()).toFloat()
                publishOrientation(rawRollDeg, rawPitchDeg)
            }

            Sensor.TYPE_ACCELEROMETER -> {
                val ax = event.values[0]
                val ay = event.values[1]
                val az = event.values[2]
                val norm = sqrt(ax * ax + ay * ay + az * az).coerceAtLeast(1e-4f)
                // Upright portrait: ay ~ +g, ax ~ 0, az ~ 0.
                val rawRollDeg = Math.toDegrees(atan2(ax.toDouble(), ay.toDouble())).toFloat()
                val rawPitchDeg = Math.toDegrees(asin((az / norm).coerceIn(-1f, 1f).toDouble())).toFloat()
                publishOrientation(rawRollDeg, rawPitchDeg)
            }

            Sensor.TYPE_GYROSCOPE -> {
                val gx = event.values[0]
                val gy = event.values[1]
                val gz = event.values[2]
                val speed = sqrt(gx * gx + gy * gy + gz * gz)
                smoothedGyro = smoothedGyro * 0.72f + speed * 0.28f
                _reading.value = _reading.value.copy(angularVelocityRadPerSec = smoothedGyro)
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun publishOrientation(rawRollDeg: Float, rawPitchDeg: Float) {
        if (!hasInitializedOrientation) {
            smoothedRoll = rawRollDeg
            smoothedPitch = rawPitchDeg
            hasInitializedOrientation = true
        } else {
            // Responsive low-pass filter (faster when moving, steady near 0°)
            val alpha = if (abs(rawRollDeg - smoothedRoll) > 2f) 0.35f else 0.18f
            smoothedRoll += (rawRollDeg - smoothedRoll) * alpha
            smoothedPitch += (rawPitchDeg - smoothedPitch) * alpha
        }
        _reading.value = OrientationReading(
            rollDeg = smoothedRoll,
            pitchDeg = smoothedPitch,
            angularVelocityRadPerSec = smoothedGyro,
            sensorAvailable = true,
        )
    }
}

package com.clearframe.app.hud

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.PI

/**
 * HeadingProvider that uses the PHONE's sensors (accel + magnetometer) to compute azimuth.
 * We start with this because it's robust on all devices; later we can swap in Ultralite sensor feed.
 */
interface HeadingProvider {
    val headingDeg: StateFlow<Float>
    fun start()
    fun stop()
}

class PhoneHeadingProvider(private val context: Context) : HeadingProvider, SensorEventListener {
    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val accel = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val magnet = sensorManager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)

    private val accelVals = FloatArray(3)
    private val magnetVals = FloatArray(3)
    private var haveAccel = false
    private var haveMag = false

    private val _heading = MutableStateFlow(0f)
    override val headingDeg: StateFlow<Float> = _heading

    private var running = false

    override fun onSensorChanged(event: SensorEvent) {
        when (event.sensor.type) {
            Sensor.TYPE_ACCELEROMETER -> {
                System.arraycopy(event.values, 0, accelVals, 0, 3); haveAccel = true
            }
            Sensor.TYPE_MAGNETIC_FIELD -> {
                System.arraycopy(event.values, 0, magnetVals, 0, 3); haveMag = true
            }
        }
        if (haveAccel && haveMag) {
            val R = FloatArray(9)
            val I = FloatArray(9)
            if (SensorManager.getRotationMatrix(R, I, accelVals, magnetVals)) {
                val orient = FloatArray(3)
                SensorManager.getOrientation(R, orient)
                // Azimuth in radians, convert to degrees [0,360)
                var deg = (Math.toDegrees(orient[0].toDouble()) + 360.0) % 360.0
                _heading.value = deg.toFloat()
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    override fun start() {
        if (running) return
        running = true
        val rate = SensorManager.SENSOR_DELAY_GAME
        accel?.let { sensorManager.registerListener(this, it, rate) }
        magnet?.let { sensorManager.registerListener(this, it, rate) }
    }

    override fun stop() {
        if (!running) return
        running = false
        sensorManager.unregisterListener(this)
    }
}

/**
 * Placeholder for a future Ultralite-based heading feed directly from Z100 sensors.
 * Swap to this when you integrate the Vuzix Ultralite SDK's sensor API.
 */
class UltraliteHeadingProvider(private val context: Context) : HeadingProvider {
    private val _heading = MutableStateFlow(0f)
    override val headingDeg: StateFlow<Float> = _heading
    override fun start() {
        // TODO: implement via Vuzix Ultralite SDK sensor stream (gyro+mag fusion)
        // For now, do nothing so you can compile and test the PhoneHeadingProvider path.
    }
    override fun stop() { /* no-op */ }
}

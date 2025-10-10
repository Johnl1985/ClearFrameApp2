package com.clearframe.app

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlin.math.sqrt
import java.lang.Math.toDegrees

/**
 * Emits step counts (1 per detected step) and heading degrees [0,360).
 * Uses TYPE_STEP_DETECTOR when available; falls back to accel heuristic.
 */
class MotionTracker(
    context: Context,
    private val onStep: (Int) -> Unit,
    private val onHeadingUpdate: (Float) -> Unit
) : SensorEventListener {

    private val sm = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager

    // Heading sources
    private val rotVec: Sensor? =
        sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
            ?: sm.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)

    private val accelForHeading: Sensor? = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val magnet: Sensor? = sm.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)
    private var haveA = false
    private var haveM = false
    private var aVals = FloatArray(3)
    private var mVals = FloatArray(3)

    // Step sources
    private val stepDetector: Sensor? = sm.getDefaultSensor(Sensor.TYPE_STEP_DETECTOR)
    private val accelForSteps: Sensor? = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private var lastAccelStepNs = 0L

    private var running = false

    fun start() {
        if (running) return
        running = true

        // Steps
        if (stepDetector != null) {
            sm.registerListener(this, stepDetector, SensorManager.SENSOR_DELAY_GAME)
        } else if (accelForSteps != null) {
            sm.registerListener(this, accelForSteps, SensorManager.SENSOR_DELAY_GAME)
        }

        // Heading
        if (rotVec != null) {
            sm.registerListener(this, rotVec, SensorManager.SENSOR_DELAY_GAME)
        } else {
            if (accelForHeading != null) {
                sm.registerListener(this, accelForHeading, SensorManager.SENSOR_DELAY_GAME)
            }
            if (magnet != null) {
                sm.registerListener(this, magnet, SensorManager.SENSOR_DELAY_GAME)
            }
        }
    }

    fun stop() {
        if (!running) return
        running = false
        sm.unregisterListener(this)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    override fun onSensorChanged(e: SensorEvent) {
        when (e.sensor.type) {
            Sensor.TYPE_STEP_DETECTOR -> onStep(1)

            Sensor.TYPE_ACCELEROMETER -> {
                // Steps fallback
                if (accelForSteps?.type == Sensor.TYPE_ACCELEROMETER) {
                    maybeAccelStep(e.timestamp, e.values)
                }
                // Heading fallback
                if (accelForHeading?.type == Sensor.TYPE_ACCELEROMETER) {
                    aVals = e.values.clone()
                    haveA = true
                    maybeHeadingFallback()
                }
            }

            Sensor.TYPE_ROTATION_VECTOR,
            Sensor.TYPE_GAME_ROTATION_VECTOR -> {
                val R = FloatArray(9)
                SensorManager.getRotationMatrixFromVector(R, e.values)
                val ori = FloatArray(3)
                SensorManager.getOrientation(R, ori)
                val deg = toDegrees(ori[0].toDouble()).toFloat()
                onHeadingUpdate(normalizeDeg(deg))
            }

            Sensor.TYPE_MAGNETIC_FIELD -> {
                mVals = e.values.clone()
                haveM = true
                maybeHeadingFallback()
            }
        }
    }

    private fun maybeAccelStep(tNs: Long, a: FloatArray) {
        // Simple peak detector; tune thresholds if needed.
        val mag = sqrt((a[0]*a[0] + a[1]*a[1] + a[2]*a[2]).toDouble()).toFloat()
        val threshold = 11.2f
        val minGap = 250_000_000L // 250 ms
        if (mag > threshold && (tNs - lastAccelStepNs) > minGap) {
            lastAccelStepNs = tNs
            onStep(1)
        }
    }

    private fun maybeHeadingFallback() {
        if (!haveA || !haveM) return
        val R = FloatArray(9)
        val I = FloatArray(9)
        if (!SensorManager.getRotationMatrix(R, I, aVals, mVals)) return
        val ori = FloatArray(3)
        SensorManager.getOrientation(R, ori)
        val deg = toDegrees(ori[0].toDouble()).toFloat()
        onHeadingUpdate(normalizeDeg(deg))
    }

    private fun normalizeDeg(d: Float): Float {
        var x = d % 360f
        if (x < 0f) x += 360f
        return x
    }
}



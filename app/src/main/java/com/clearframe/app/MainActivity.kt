package com.clearframe.app
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.Manifest
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.MotionEvent
import android.view.Surface
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.doOnLayout
import com.clearframe.app.hud.HudController
import com.clearframe.app.hud.HudParams
import com.clearframe.app.hud.HudPermissions
import com.clearframe.app.hud.LogcatHudClient
import com.clearframe.app.hud.PhoneHeadingProvider
import com.clearframe.app.hud.ThrottledHudSender
import kotlin.math.*

class MainActivity : AppCompatActivity(), SensorEventListener {

    // --- Position mode ---
    private enum class PositionMode { AUTO, GPS_ONLY, STEPS_ONLY }
    private var posMode = PositionMode.AUTO

    private lateinit var root: ViewGroup
    private lateinit var mapView: ImageView
    private lateinit var pointer: ImageView
    private lateinit var debugHud: TextView
    private lateinit var sensorManager: SensorManager
    private lateinit var mapBitmap: Bitmap

    // ---- Configs ----
    private val debugToasts = true
    private var useBottomAnchor = false              // center by default; long-press toggles bottom/center
    private val pxPerStepScreen = 25f                // 4 steps = 100 px → 25 px/step

    // Orientation sensors
    private var accelValues = FloatArray(3)
    private var magnetValues = FloatArray(3)
    private var haveAccel = false
    private var haveMag = false
    private var rotationVectorAvailable = false

    // Accelerometer step-fallback (more sensitive)
    private val gravity = FloatArray(3)
    private val linear = FloatArray(3)
    private var emaMag = 0f
    private var lastStepNs = 0L
    private val stepMinIntervalMs = 240L            // was 280
    private val stepThresh = 0.35f                  // was 0.45 (lower = more sensitive)

    // Anchor (user) in bitmap space, starting image bottom-center
    private var lockNx: Float = 0.5f
    private var lockNy: Float = 1.0f

    // Position in BITMAP px relative to anchor
    private var walkDxBm: Float = 0f
    private var walkDyBm: Float = 0f
    private var totalSteps: Int = 0

    // Step sources: 0 none, 1 detector, 2 counter, 3 accel-fallback
    private var stepSource: Int = 0
    private var lastCounterValue: Float = -1f
    private val REQ_AR = 42
    private val REQ_LOC = 43

    // Heading state
    private var lastRawHeadingDeg: Float = 0f
    private var lastHeadingDeg: Float = 0f
    private var headingOffsetDeg: Float? = null
    private var headingEmaDeg: Float? = null
    private val headingAlpha = 0.18f

    // Location (for AUTO/GPS modes)
    private lateinit var locationManager: LocationManager
    private var originLat: Double? = null
    private var originLon: Double? = null
    private var pixelsPerMeter: Float = 40f         // tune for your PNG scale
    private var mapNorthDeg: Float = 0f             // CW degrees from true north to image "up"

    private val gpsListener = object : LocationListener {
        override fun onLocationChanged(loc: Location) = onLocationFix(loc)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        root = findViewById(R.id.root)
        mapView = findViewById(R.id.schoolMap)
        pointer = findViewById(R.id.pointer)
        debugHud = findViewById(R.id.debugHud)

        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager

        mapBitmap = BitmapFactory.decodeResource(resources, R.drawable.school_map)
        mapView.setImageBitmap(mapBitmap)
        mapView.scaleType = ImageView.ScaleType.MATRIX
        root.doOnLayout { applyMapTransform(lastHeadingDeg) }

        // Tap map to set new image anchor
        mapView.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_UP -> {
                    val inv = Matrix()
                    mapView.imageMatrix.invert(inv)
                    val pts = floatArrayOf(e.x, e.y)
                    inv.mapPoints(pts)
                    val imgX = pts[0].coerceIn(0f, mapBitmap.width.toFloat())
                    val imgY = pts[1].coerceIn(0f, mapBitmap.height.toFloat())
                    lockNx = imgX / mapBitmap.width
                    lockNy = imgY / mapBitmap.height
                    walkDxBm = 0f; walkDyBm = 0f
                    applyMapTransform(lastHeadingDeg)
                    toastDbg("Anchor nx=${"%.3f".format(lockNx)}, ny=${"%.3f".format(lockNy)}")
                }
                MotionEvent.ACTION_DOWN -> {
                    // Long-press toggles CENTER ↔ BOTTOM placement of pointer
                    mapView.postDelayed({
                        if (mapView.isPressed) {
                            useBottomAnchor = !useBottomAnchor
                            applyMapTransform(lastHeadingDeg)
                            toastDbg("Pointer anchor: " + if (useBottomAnchor) "BOTTOM" else "CENTER")
                        }
                    }, 500)
                }
            }
            true
        }

        // Tap triangle to cycle: AUTO → GPS → STEPS
        pointer.setOnClickListener {
            posMode = when (posMode) {
                PositionMode.AUTO -> PositionMode.GPS_ONLY
                PositionMode.GPS_ONLY -> PositionMode.STEPS_ONLY
                PositionMode.STEPS_ONLY -> PositionMode.AUTO
            }
            toastDbg("Mode: $posMode")
            updateHud()
        }
        // Long-press triangle: inject +3 steps (quick test)
        pointer.setOnLongClickListener {
            onSteps(3)
            toastDbg("+3 test steps"); true
        }
    }

    override fun onResume() {
        super.onResume()

        // Accelerometer always (heading + fallback steps)
        sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.also {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
        }
        // Prefer rotation vector for heading; if absent, use magnetometer
        val rot = sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        rotationVectorAvailable = rot != null
        if (rot != null) {
            sensorManager.registerListener(this, rot, SensorManager.SENSOR_DELAY_GAME)
        } else {
            sensorManager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)?.also {
                sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
            }
        }

        // Step sensors
        registerStepSensors()

        // Location
        registerLocation()
    }

    override fun onPause() {
        super.onPause()
        sensorManager.unregisterListener(this)
        haveAccel = false
        haveMag = false
        stepSource = 0
        lastCounterValue = -1f
        try { locationManager.removeUpdates(gpsListener) } catch (_: Exception) {}
    }

    // ---- Sensor events ----
    override fun onSensorChanged(event: SensorEvent) {
        // Steps
        when (event.sensor.type) {
            Sensor.TYPE_STEP_DETECTOR -> {
                val steps = event.values.sum().roundToInt().coerceAtLeast(1)
                if (posMode != PositionMode.GPS_ONLY) {
                    onSteps(steps); toastDbg("StepDetector +$steps")
                }
                return
            }
            Sensor.TYPE_STEP_COUNTER -> {
                val total = event.values[0]
                if (lastCounterValue < 0f) { lastCounterValue = total; return }
                val steps = (total - lastCounterValue).toInt().coerceAtLeast(0)
                lastCounterValue = total
                if (steps > 0 && posMode != PositionMode.GPS_ONLY) {
                    onSteps(steps); toastDbg("StepCounter +$steps")
                }
                return
            }
            Sensor.TYPE_ACCELEROMETER -> {
                if (stepSource == 3 && posMode != PositionMode.GPS_ONLY) processAccelForSteps(event)
            }
        }

        // Heading
        var raw: Float? = null
        if (rotationVectorAvailable && event.sensor.type == Sensor.TYPE_ROTATION_VECTOR) {
            raw = azimuthFromRotationVector(event.values)
        } else if (!rotationVectorAvailable && (event.sensor.type == Sensor.TYPE_ACCELEROMETER || event.sensor.type == Sensor.TYPE_MAGNETIC_FIELD)) {
            if (event.sensor.type == Sensor.TYPE_ACCELEROMETER) {
                System.arraycopy(event.values, 0, accelValues, 0, 3); haveAccel = true
            } else { System.arraycopy(event.values, 0, magnetValues, 0, 3); haveMag = true }
            raw = computeAzimuthIfReady()
        }
        if (raw != null) {
            lastRawHeadingDeg = raw
            val cal = calibratedHeading(raw)
            val smooth = smoothHeading(cal)
            lastHeadingDeg = smooth
            applyMapTransform(smooth)
        }
    }
    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    // ---- Accelerometer fallback steps (more sensitive) ----
    private fun processAccelForSteps(event: SensorEvent) {
        val alpha = 0.8f
        for (i in 0..2) {
            gravity[i] = alpha * gravity[i] + (1 - alpha) * event.values[i]
            linear[i] = event.values[i] - gravity[i]
        }
        val mag = sqrt(linear[0]*linear[0] + linear[1]*linear[1] + linear[2]*linear[2])
        emaMag = 0.92f * emaMag + 0.08f * mag
        val nowMs = event.timestamp / 1_000_000L
        if ((mag - emaMag) > stepThresh && (nowMs - lastStepNs/1_000_000L) > stepMinIntervalMs) {
            lastStepNs = event.timestamp
            onSteps(1); toastDbg("AccelStep +1")
        }
    }

    // ---- Steps → bitmap movement ----
    private fun onSteps(steps: Int) {
        if (posMode == PositionMode.GPS_ONLY) return
        totalSteps += steps
        val scale = currentScale() ?: return
        val pixelsScreen = steps * pxPerStepScreen
        val pixelsBitmap = pixelsScreen / scale
        val rad = Math.toRadians(lastHeadingDeg.toDouble())
        val dx = sin(rad).toFloat() * pixelsBitmap
        val dy = (-cos(rad)).toFloat() * pixelsBitmap
        walkDxBm += dx; walkDyBm += dy
        applyMapTransform(lastHeadingDeg); updateHud()
    }

    private fun currentScale(): Float? {
        val vw = mapView.width.toFloat()
        val vh = mapView.height.toFloat()
        if (vw <= 0f || vh <= 0f) return null
        val bw = mapBitmap.width.toFloat()
        val bh = mapBitmap.height.toFloat()
        return min(vw / bw, vh / bh)
    }

    // ---- Orientation helpers ----
    private fun computeAzimuthIfReady(): Float? {
        if (!haveAccel || !haveMag) return null
        val R = FloatArray(9)
        val I = FloatArray(9)
        return if (SensorManager.getRotationMatrix(R, I, accelValues, magnetValues)) {
            val adj = remapForDisplay(R)
            val orientation = FloatArray(3)
            SensorManager.getOrientation(adj, orientation)
            Math.toDegrees(orientation[0].toDouble()).toFloat()
        } else null
    }
    private fun azimuthFromRotationVector(values: FloatArray): Float {
        val R = FloatArray(9)
        SensorManager.getRotationMatrixFromVector(R, values)
        val adj = remapForDisplay(R)
        val orientation = FloatArray(3)
        SensorManager.getOrientation(adj, orientation)
        return Math.toDegrees(orientation[0].toDouble()).toFloat()
    }
    private fun remapForDisplay(Rin: FloatArray): FloatArray {
        val out = FloatArray(9)
        val rot = if (Build.VERSION.SDK_INT >= 30) display?.rotation ?: Surface.ROTATION_0
                  else @Suppress("DEPRECATION") windowManager.defaultDisplay.rotation
        when (rot) {
            Surface.ROTATION_0   -> SensorManager.remapCoordinateSystem(Rin, SensorManager.AXIS_X,        SensorManager.AXIS_Y,        out)
            Surface.ROTATION_90  -> SensorManager.remapCoordinateSystem(Rin, SensorManager.AXIS_Y,        SensorManager.AXIS_MINUS_X,  out)
            Surface.ROTATION_180 -> SensorManager.remapCoordinateSystem(Rin, SensorManager.AXIS_MINUS_X,  SensorManager.AXIS_MINUS_Y,  out)
            Surface.ROTATION_270 -> SensorManager.remapCoordinateSystem(Rin, SensorManager.AXIS_MINUS_Y,  SensorManager.AXIS_X,        out)
        }
        return out
    }

    /** Keep pointer fixed, rotate map by -heading, translate so anchor sits under pointer. */
    private fun applyMapTransform(headingDeg: Float) {
        val vw = mapView.width.toFloat(); val vh = mapView.height.toFloat()
        if (vw <= 0f || vh <= 0f) return
        val bw = mapBitmap.width.toFloat(); val bh = mapBitmap.height.toFloat()
        val scale = min(vw / bw, vh / bh)

        val px = lockNx * bw + walkDxBm
        val py = lockNy * bh + walkDyBm
        val sx = px * scale; val sy = py * scale

        val cx = vw / 2f
        val ph = pointer.height.toFloat().takeIf { it > 0 } ?: 40f
        val cy = if (useBottomAnchor) (vh - ph / 2f) else (vh / 2f)

        val m = Matrix().apply {
            postScale(scale, scale)
            postRotate(-headingDeg, sx, sy)
            postTranslate(cx - sx, cy - sy)
        }
        mapView.imageMatrix = m
        mapView.invalidate()
        updateHud()
    }

    // ---- Calibration + smoothing ----
    private fun calibratedHeading(raw: Float): Float {
        val offset = headingOffsetDeg ?: run { headingOffsetDeg = normalize(raw); return 0f }
        return normalize(raw - offset)
    }
    private fun smoothHeading(target: Float): Float {
        val prev = headingEmaDeg ?: run { headingEmaDeg = target; return target }
        val delta = shortestDelta(prev, target)
        val next = normalize(prev + headingAlpha * delta)
        headingEmaDeg = next; return next
    }
    private fun normalize(deg: Float): Float { var d = deg % 360f; if (d < 0f) d += 360f; return d }
    private fun shortestDelta(prev: Float, target: Float): Float {
        var d = normalize(target) - normalize(prev)
        if (d > 180f) d -= 360f
        if (d <= -180f) d += 360f
        return d
    }

    // ---- Location: AUTO/GPS modes ----
    private fun registerLocation() {
        if (!ensureLocPermission()) return
        try {
            locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, gpsListener, Looper.getMainLooper())
            locationManager.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 2000L, 0f, gpsListener, Looper.getMainLooper())
            val last = locationManager.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                ?: locationManager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
            if (last != null) onLocationFix(last)
        } catch (_: SecurityException) { /* runtime denial */ }
    }
    private fun ensureLocPermission(): Boolean {
        if (Build.VERSION.SDK_INT < 23) return true
        val fine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (fine || coarse) return true
        ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), REQ_LOC)
        return false
    }

    private fun onLocationFix(loc: Location) {
        // Establish local ENU origin on first fix
        if (originLat == null || originLon == null) { originLat = loc.latitude; originLon = loc.longitude; return }

        val (e, n) = enMetersFromOrigin(loc.latitude, loc.longitude, originLat!!, originLon!!)
        val (gxPx, gyPx) = enToImagePixels(e, n)    // image px offset from origin

        when (posMode) {
            PositionMode.GPS_ONLY -> {
                walkDxBm = gxPx; walkDyBm = gyPx
            }
            PositionMode.AUTO -> {
                // Blend by accuracy: <=6m → full GPS; ≥20m → almost ignore
                val a = loc.accuracy.coerceAtLeast(0f)
                val w = ((20f - a) / 14f).coerceIn(0f, 1f)     // map 6..20m → 1..0
                walkDxBm = (1 - w) * walkDxBm + w * gxPx
                walkDyBm = (1 - w) * walkDyBm + w * gyPx
            }
            PositionMode.STEPS_ONLY -> { /* ignore GPS */ }
        }
        runOnUiThread { applyMapTransform(lastHeadingDeg) }
    }

    private fun enMetersFromOrigin(lat: Double, lon: Double, oLat: Double, oLon: Double): Pair<Double, Double> {
        val R = 6378137.0
        val dLat = Math.toRadians(lat - oLat)
        val dLon = Math.toRadians(lon - oLon)
        val meanLat = Math.toRadians((lat + oLat) / 2.0)
        val n = dLat * R
        val e = dLon * R * cos(meanLat)
        return Pair(e, n)
    }
    private fun enToImagePixels(e: Double, n: Double): Pair<Float, Float> {
        val theta = Math.toRadians(mapNorthDeg.toDouble())
        val xMeters =  e * cos(theta) - n * sin(theta)       // right +
        val yMetersUp =  e * sin(theta) + n * cos(theta)     // up +
        val yMetersDown = -yMetersUp
        return Pair((xMeters * pixelsPerMeter).toFloat(), (yMetersDown * pixelsPerMeter).toFloat())
    }

    // ---- Step sensors ----
    private fun registerStepSensors() {
        if (!ensureArPermission()) { stepSource = 3; toastDbg("AR missing → accel fallback"); return }
        var got = false
        sensorManager.getDefaultSensor(Sensor.TYPE_STEP_DETECTOR)?.also {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL)
            stepSource = 1; got = true; toastDbg("Using STEP_DETECTOR")
        }
        if (!got) {
            sensorManager.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)?.also {
                sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL)
                stepSource = 2; got = true; toastDbg("Using STEP_COUNTER")
            }
        }
        if (!got) { stepSource = 3; toastDbg("Using ACCEL fallback") }
    }
    private fun ensureArPermission(): Boolean {
        if (Build.VERSION.SDK_INT < 29) return true
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.ACTIVITY_RECOGNITION) == PackageManager.PERMISSION_GRANTED
        if (!granted) ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.ACTIVITY_RECOGNITION), REQ_AR)
        return granted
    }

    // ---- HUD / toasts ----
    private fun updateHud() {
        if (!::debugHud.isInitialized) return
        debugHud.text = "mode=$posMode src=$stepSource steps=$totalSteps head=${"%.0f".format(lastHeadingDeg)}° dx=${"%.1f".format(walkDxBm)} dy=${"%.1f".format(walkDyBm)}"
    }
    private fun toastDbg(msg: String) { if (debugToasts) Toast.makeText(this, msg, Toast.LENGTH_SHORT).show() }

    // ---- Settings helpers ----
    private fun openAppSettings() {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", packageName, null)
        }
        startActivity(intent)
    }
    private fun openLocationSettings() { startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_AR) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) registerStepSensors()
            else { stepSource = 3; toastDbg("AR denied → accel fallback") }
        }
        if (requestCode == REQ_LOC) {
            val granted = grantResults.any { it == PackageManager.PERMISSION_GRANTED }
            if (granted) registerLocation() else toastDbg("Location denied")
        }
    }
}



package com.clearframe.app

import androidx.lifecycle.ViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlin.math.abs

/**
 * ViewModel for heading + position state used by the HUD.
 *
 * Coordinate system:
 *  - nx, ny are normalized [0f, 1f] in the map image space.
 *  - headingRawDeg is the uncalibrated azimuth from sensors (+/- 180 or 0..360 depending on source).
 *  - headingDeg is the *calibrated & smoothed* heading (0..360).
 *  - mapRotationDeg = -headingDeg (rotate the map so the pointer stays "forward/up").
 *
 * Lock / Arm behavior:
 *  - Before ARMED: pointer sits at the lock point (lockNx, lockNy).
 *  - After ARMED: pointer follows nx, ny (your tracker updates this via setNormalizedPosition / setPixelPosition).
 */
data class HudState(
    val nx: Float = 0.5f,             // live position x (normalized)
    val ny: Float = 0.5f,             // live position y (normalized)
    val lockNx: Float = 0.5f,         // lock point x (normalized)
    val lockNy: Float = 0.5f,         // lock point y (normalized)
    val armed: Boolean = false,

    val headingRawDeg: Float = 0f,    // raw sensor heading (uncalibrated)
    val headingDeg: Float = 0f,       // calibrated + smoothed heading (0..360)
    val mapRotationDeg: Float = 0f,   // UI convenience: rotate map by this (=-headingDeg)

    val mapWidthPx: Int = 0,          // for pixel<->normalized helpers
    val mapHeightPx: Int = 0
)

class MapViewModel : ViewModel() {

    private val _state = MutableStateFlow(HudState())
    val state: StateFlow<HudState> = _state.asStateFlow()

    // Heading smoothing settings (exponential moving average)
    private val headingAlpha = 0.18f        // 0..1 (higher = snappier; lower = smoother)
    private var headingEmaDeg: Float? = null

    // Calibration: we store an offset so that "alignForward" makes the current facing = 0°
    private var headingOffsetDeg: Float = 0f

    // -------- Public API --------

    /** Arm/disarm. When disarmed, pointer should visually sit at lock point. */
    fun setArmed(armed: Boolean) {
        _state.update { it.copy(armed = armed) }
    }

    /** Toggle armed/disarmed. */
    fun toggleArmed() = _state.update { it.copy(armed = !it.armed) }

    /** Set/replace the lock point (often your red dot). */
    fun setLockPointNormalized(nx: Float, ny: Float) {
        _state.update { it.copy(lockNx = nx.coerceIn(0f, 1f), lockNy = ny.coerceIn(0f, 1f)) }
    }

    /** Convenience for pixel-based lock point setting. */
    fun setLockPointPixels(px: Float, py: Float, mapW: Int? = null, mapH: Int? = null) {
        val w = mapW ?: _state.value.mapWidthPx
        val h = mapH ?: _state.value.mapHeightPx
        if (w <= 0 || h <= 0) return
        setLockPointNormalized(px / w, py / h)
    }

    /** Update the live position (used when ARMED = true). */
    fun setNormalizedPosition(nx: Float, ny: Float) {
        _state.update { it.copy(nx = nx.coerceIn(0f, 1f), ny = ny.coerceIn(0f, 1f)) }
    }

    /** Pixel helper for live position. */
    fun setPixelPosition(px: Float, py: Float, mapW: Int? = null, mapH: Int? = null) {
        val w = mapW ?: _state.value.mapWidthPx
        val h = mapH ?: _state.value.mapHeightPx
        if (w <= 0 || h <= 0) return
        setNormalizedPosition(px / w, py / h)
    }

    /** Drag (only makes sense when DISARMED for placing the lock). */
    fun nudgeLockBy(dxPx: Float, dyPx: Float, mapW: Int, mapH: Int) {
        if (mapW <= 0 || mapH <= 0) return
        _state.update { s ->
            val newLockX = (s.lockNx + dxPx / mapW).coerceIn(0f, 1f)
            val newLockY = (s.lockNy + dyPx / mapH).coerceIn(0f, 1f)
            s.copy(lockNx = newLockX, lockNy = newLockY)
        }
    }

    /** Set the map image size for pixel helpers. */
    fun setMapSizePx(width: Int, height: Int) {
        _state.update { it.copy(mapWidthPx = width, mapHeightPx = height) }
    }

    /**
     * Align forward: zero the heading to current facing.
     * After calling this, the *calibrated* heading becomes ~0°, so the pointer feels "forward".
     */
    fun alignForward(currentRawYawDeg: Float) {
        // Normalize raw to [0, 360)
        val normRaw = normalizeDeg(currentRawYawDeg)
        // We want calibrated = raw + offset == 0  =>  offset = -raw
        headingOffsetDeg = -normRaw
        // Reset smoothing to avoid a long settle after alignment
        headingEmaDeg = null
        // Immediately publish a zeroed heading
        val calibrated = normalizeDeg(normRaw + headingOffsetDeg)
        publishHeading(normRaw, calibrated)
    }

    /**
     * Sensor update entry. Pass raw yaw (azimuth) degrees here.
     * Handles normalization, calibration offset, and EMA smoothing.
     */
    fun onYawDegrees(rawYawDeg: Float) {
        val raw = normalizeDeg(rawYawDeg)
        val calibrated = normalizeDeg(raw + headingOffsetDeg)
        val smoothed = smoothHeading(calibrated)
        publishHeading(raw, smoothed)
    }

    /** Hard reset of heading smoothing & calibration. */
    fun resetHeading() {
        headingOffsetDeg = 0f
        headingEmaDeg = null
        _state.update { it.copy(headingRawDeg = 0f, headingDeg = 0f, mapRotationDeg = 0f) }
    }

    // -------- Internal helpers --------

    private fun publishHeading(raw: Float, calibratedSmoothed: Float) {
        _state.update {
            it.copy(
                headingRawDeg = raw,
                headingDeg = calibratedSmoothed,
                mapRotationDeg = -calibratedSmoothed // rotate map opposite to keep pointer fixed "up"
            )
        }
    }

    /**
     * Normalize angle to [0, 360).
     */
    private fun normalizeDeg(deg: Float): Float {
        var d = deg % 360f
        if (d < 0f) d += 360f
        return d
    }

    /**
     * Exponential moving average for circular data (degrees).
     * We unwrap the shortest angular difference before blending.
     */
    private fun smoothHeading(targetDeg: Float): Float {
        val prev = headingEmaDeg
        if (prev == null) {
            headingEmaDeg = targetDeg
            return targetDeg
        }
        val delta = shortestDeltaDeg(prev, targetDeg)
        val next = normalizeDeg(prev + headingAlpha * delta)
        headingEmaDeg = next
        return next
    }

    /**
     * Smallest signed angular difference prev->target in degrees (-180..+180].
     */
    private fun shortestDeltaDeg(prev: Float, target: Float): Float {
        var d = normalizeDeg(target) - normalizeDeg(prev)
        if (d > 180f) d -= 360f
        if (d <= -180f) d += 360f
        return d
    }
}


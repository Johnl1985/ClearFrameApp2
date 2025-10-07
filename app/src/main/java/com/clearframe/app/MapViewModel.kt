package com.clearframe.app

import androidx.lifecycle.ViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlin.math.roundToInt

data class HudState(
    val nx: Float = 0.5f,          // normalized X (0..1) inside the map
    val ny: Float = 0.5f,          // normalized Y (0..1)
    val headingDeg: Float = 0f,    // arrow rotation
    val armed: Boolean = false
)

class MapViewModel : ViewModel() {
    private val _state = MutableStateFlow(HudState())
    val state: StateFlow<HudState> = _state.asStateFlow()

    fun toggleArmed() = _state.update { it.copy(armed = !it.armed) }

    fun alignForward(currentYawDeg: Float) {
        // Zero the heading to current facing
        _state.update { it.copy(headingDeg = 0f) }
    }

    // Drag -> move triangle while disarmed
    fun nudgeBy(dxPx: Float, dyPx: Float, mapW: Int, mapH: Int) {
        if (mapW <= 0 || mapH <= 0) return
        _state.update { s ->
            val nx = (s.nx + dxPx / mapW).coerceIn(0f, 1f)
            val ny = (s.ny + dyPx / mapH).coerceIn(0f, 1f)
            s.copy(nx = nx, ny = ny)
        }
    }

    // From sensors: rotate only, never translate
    fun onYawDegrees(yaw: Float) {
        _state.update { it.copy(headingDeg = yaw) }
    }
}

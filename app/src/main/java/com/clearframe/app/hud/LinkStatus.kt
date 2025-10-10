package com.clearframe.app.hud

/**
 * Simple value object for the Vuzix link state.
 * Keep exactly one definition of this class in the project.
 */
data class LinkStatus(
    val connected: Boolean = false,
    val linked: Boolean = false,
    val controlledByMe: Boolean = false
)


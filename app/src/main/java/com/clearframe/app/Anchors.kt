package com.clearframe.app

data class Anchor(val nx: Float, val ny: Float)

object Anchors {
    // Bottom edge, centered across the width
    val BottomCenter = Anchor(0.5f, 1.0f)
    // Add more named anchors here as needed:
    // val FrontDoor = Anchor(0.512f, 0.273f)
}

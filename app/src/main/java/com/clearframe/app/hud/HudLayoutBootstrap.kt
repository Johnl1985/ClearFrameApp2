package com.clearframe.app.hud

import android.graphics.Point

/**
 * Small helpers for HUD geometry. Written to avoid nullable Array<> pitfalls.
 */
object HudLayoutBootstrap {

    /** Return null if [points] is null or empty, otherwise the same array. */
    fun normalize(points: Array<Point>?): Array<Point>? {
        val p = points ?: return null
        return if (p.isEmpty()) null else p
    }

    /** Full-screen quad for the given frame size. */
    fun fullFrame(width: Int, height: Int): Array<Point> =
        arrayOf(
            Point(0, 0),
            Point(width - 1, 0),
            Point(width - 1, height - 1),
            Point(0, height - 1)
        )

    /** Ensure at least 3 points (triangle) or return null. */
    fun ensureTri(points: Array<Point>?): Array<Point>? {
        val p = points ?: return null
        return if (p.size >= 3) p else null
    }
}


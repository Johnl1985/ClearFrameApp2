package com.clearframe.app.hud

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import kotlin.math.min

/**
 * Builds 640x400 HUD frames from a full-res map bitmap.
 * - Centers view around (posXpx, posYpx) in *map pixel* space
 * - Rotates so the user's heading points UP on the HUD
 * - Scales so a window of [windowMetersW x windowMetersH] is visible
 */
class HudMirrorRenderer(
    private val baseMap: Bitmap,
    private val pixelsPerMeter: Float,
    private val hudWidth: Int = 640,
    private val hudHeight: Int = 400,
    private val windowMetersW: Float = 20f,
    private val windowMetersH: Float = 10f
) {
    private val windowPxW = windowMetersW * pixelsPerMeter
    private val windowPxH = windowMetersH * pixelsPerMeter

    // Reuse the output bitmap/canvas each frame to avoid GC churn
    private val outBitmap: Bitmap =
        Bitmap.createBitmap(hudWidth, hudHeight, Bitmap.Config.ARGB_8888)
    private val outCanvas = Canvas(outBitmap)

    private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val triFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val triStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK; style = Paint.Style.STROKE; strokeWidth = 3f
    }

    /**
     * @param posXpx, posYpx Current position in *baseMap pixel coordinates*
     * @param headingRadClockwise Heading (clockwise, radians). 0 means "up".
     */
    fun buildFrame(
        posXpx: Float,
        posYpx: Float,
        headingRadClockwise: Float
    ): Bitmap {
        // Clear to black
        outCanvas.drawColor(Color.BLACK, PorterDuff.Mode.SRC)

        // World -> screen transform
        val m = Matrix().apply {
            // 1) move player to origin
            postTranslate(-posXpx, -posYpx)
            // 2) rotate world so heading faces up
            val degCW = Math.toDegrees(headingRadClockwise.toDouble()).toFloat()
            postRotate(-degCW)
            // 3) scale so window fits HUD
            val sx = hudWidth / windowPxW
            val sy = hudHeight / windowPxH
            val s = min(sx, sy)
            postScale(s, s)
            // 4) center on HUD
            postTranslate(hudWidth / 2f, hudHeight / 2f)
        }

        // Draw map with transform (clipped to HUD)
        outCanvas.drawBitmap(baseMap, m, bmpPaint)

        // Optional “you are here” arrow at center
        val cx = hudWidth / 2f
        val cy = hudHeight / 2f
        val tri = Path().apply {
            moveTo(cx, cy - 20f)
            lineTo(cx - 12f, cy + 12f)
            lineTo(cx + 12f, cy + 12f)
            close()
        }
        outCanvas.drawPath(tri, triFill)
        outCanvas.drawPath(tri, triStroke)

        return outBitmap
    }
}



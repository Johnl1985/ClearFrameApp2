package com.clearframe.app.hud

import android.graphics.*
import kotlin.math.min

data class HudParams(
    val outWidth: Int = 320,
    val outHeight: Int = 240,
    val cropRadiusPx: Float = 220f,
    val arrowSizePx: Float = 14f,
    val strokePx: Float = 2f
)

object HudMirrorRenderer {

    /**
     * Render a rotated, cropped HUD from the source map with a triangle centered (user).
     * headingDeg: 0 = facing north. We rotate the MAP by -heading so the triangle points up.
     * userX/Y are pixel coords in the source map's space.
     */
    fun render(
        sourceMap: Bitmap,
        userX: Float,
        userY: Float,
        headingDeg: Float,
        params: HudParams = HudParams()
    ): Bitmap {
        val crop = cropSquare(sourceMap, userX, userY, params.cropRadiusPx)
        val rotated = rotateBitmap(crop, -headingDeg)
        val scaled = Bitmap.createScaledBitmap(rotated, params.outWidth, params.outHeight, true)
        val canvas = Canvas(scaled)
        drawUserTriangle(canvas, scaled.width / 2f, scaled.height / 2f, params)
        return scaled
    }

    private fun cropSquare(src: Bitmap, cx: Float, cy: Float, radius: Float): Bitmap {
        val left = (cx - radius).coerceIn(0f, src.width.toFloat())
        val top  = (cy - radius).coerceIn(0f, src.height.toFloat())
        val right = (cx + radius).coerceIn(0f, src.width.toFloat())
        val bottom = (cy + radius).coerceIn(0f, src.height.toFloat())
        val w = (right - left).toInt().coerceAtLeast(1)
        val h = (bottom - top).toInt().coerceAtLeast(1)
        return Bitmap.createBitmap(
            src,
            left.toInt(),
            top.toInt(),
            min(w, src.width - left.toInt()),
            min(h, src.height - top.toInt())
        )
    }

    private fun rotateBitmap(src: Bitmap, degrees: Float): Bitmap {
        val m = Matrix()
        m.postRotate(degrees)
        return Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
    }

    private fun drawUserTriangle(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        params: HudParams
    ) {
        val paintFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.WHITE
        }
        val paintStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = params.strokePx
            color = Color.BLACK
        }

        val s = params.arrowSizePx
        val p1 = PointF(cx, cy - s)           // tip up (forward)
        val p2 = PointF(cx - s * 0.6f, cy + s * 0.8f)
        val p3 = PointF(cx + s * 0.6f, cy + s * 0.8f)

        val path = Path()
        path.moveTo(p1.x, p1.y)
        path.lineTo(p2.x, p2.y)
        path.lineTo(p3.x, p3.y)
        path.close()

        canvas.drawPath(path, paintFill)
        canvas.drawPath(path, paintStroke)
    }
}

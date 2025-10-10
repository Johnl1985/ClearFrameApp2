package com.clearframe.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View

class TriangleOverlayView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {
    // Triangle scaled down to 35% (65% smaller)
    private val SCALE = 0.35f


    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF2ECC71.toInt() // green
        style = Paint.Style.FILL
    }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt() // white outline
        style = Paint.Style.STROKE
        strokeWidth = resources.displayMetrics.density * 3f
    }
    private val path = Path()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat(); val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        path.reset()
        path.moveTo(w * 0.5f, 0f) // tip up (forward)
        path.lineTo(0f, h)
        path.lineTo(w, h)
        path.close()
        canvas.drawPath(path, fill)
        canvas.drawPath(path, stroke)
    }
}



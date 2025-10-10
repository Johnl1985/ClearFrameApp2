package com.clearframe.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream

object ImageChunker {
    /**
     * Load a drawable resource, optionally scale down (if huge), and encode as JPEG/PNG.
     * Return bytes <= targetMaxBytes where possible.
     */
    fun bytesFromDrawable(
        context: Context,
        drawableRes: Int,
        targetMaxBytes: Int = 512 * 1024,
        jpegQuality: Int = 80
    ): ByteArray? {
        val opts = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        val bmp = BitmapFactory.decodeResource(context.resources, drawableRes, opts) ?: return null

        // If very large, scale to a sane bound to avoid multi-MB payloads over BLE.
        val maxDim = 1024 // adjust if your glasses expect a specific size
        val scaled = if (bmp.width > maxDim || bmp.height > maxDim) {
            val ratio = minOf(maxDim.toFloat() / bmp.width, maxDim.toFloat() / bmp.height)
            Bitmap.createScaledBitmap(bmp, (bmp.width * ratio).toInt(), (bmp.height * ratio).toInt(), true)
        } else bmp

        val out = ByteArrayOutputStream()
        // Prefer JPEG for smaller payload; switch to PNG if your device expects PNG
        scaled.compress(Bitmap.CompressFormat.JPEG, jpegQuality, out)
        var data = out.toByteArray()

        // Try a second pass with lower quality if still very large
        if (data.size > targetMaxBytes) {
            out.reset()
            scaled.compress(Bitmap.CompressFormat.JPEG, 65, out)
            data = out.toByteArray()
        }

        if (scaled !== bmp) bmp.recycle()
        return data
    }
}


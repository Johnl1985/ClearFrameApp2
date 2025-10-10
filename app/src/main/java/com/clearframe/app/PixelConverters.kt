package com.clearframe.app

import android.graphics.Bitmap
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.min

object PixelConverters {

    /** ARGB_8888 -> RGB565 (2 bytes/px). */
    fun argb8888ToRgb565(bmp: Bitmap): ByteBuffer {
        require(bmp.config == Bitmap.Config.ARGB_8888) { "Bitmap must be ARGB_8888" }
        val w = bmp.width; val h = bmp.height
        val argb = IntArray(w * h)
        bmp.getPixels(argb, 0, w, 0, 0, w, h)

        val buf = ByteBuffer.allocateDirect(w * h * 2).order(ByteOrder.BIG_ENDIAN)
        for (c in argb) {
            val r = (c ushr 16) and 0xFF
            val g = (c ushr 8) and 0xFF
            val b = c and 0xFF
            val r5 = (r ushr 3) and 0x1F
            val g6 = (g ushr 2) and 0x3F
            val b5 = (b ushr 3) and 0x1F
            val v = (r5 shl 11) or (g6 shl 5) or b5
            buf.put((v ushr 8).toByte()); buf.put((v and 0xFF).toByte())
        }
        buf.flip(); return buf
    }

    /** ARGB_8888 -> 8-bit luma (A8/L8). */
    fun argb8888ToA8(bmp: Bitmap): ByteBuffer {
        require(bmp.config == Bitmap.Config.ARGB_8888)
        val w = bmp.width; val h = bmp.height
        val argb = IntArray(w * h)
        bmp.getPixels(argb, 0, w, 0, 0, w, h)

        val buf = ByteBuffer.allocateDirect(w * h)
        for (c in argb) {
            val r = (c ushr 16) and 0xFF
            val g = (c ushr 8) and 0xFF
            val b = c and 0xFF
            val y = (0.299f * r + 0.587f * g + 0.114f * b).toInt()
            buf.put(y.toByte())
        }
        buf.flip(); return buf
    }

    /** Keep aspect; scale to target WxH. */
    fun scaleTo(bmp: Bitmap, targetW: Int, targetH: Int): Bitmap {
        val sx = targetW / bmp.width.toFloat()
        val sy = targetH / bmp.height.toFloat()
        val s = min(sx, sy)
        return Bitmap.createScaledBitmap(
            bmp,
            (bmp.width * s).toInt().coerceAtLeast(1),
            (bmp.height * s).toInt().coerceAtLeast(1),
            true
        )
    }
}


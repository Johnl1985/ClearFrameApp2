package com.clearframe.app

import android.graphics.Bitmap

/** Minimal surface for Z100 streaming. */
interface UltraliteTransport {
    fun connect(): Boolean
    fun isConnected(): Boolean
    fun sendBitmap(bmp: Bitmap): Boolean
    fun disconnect()
}

/** Logger transport so you can run even before SDK binding is confirmed. */
class LogTransport : UltraliteTransport {
    override fun connect() = true
    override fun isConnected() = true
    override fun sendBitmap(bmp: Bitmap): Boolean {
        android.util.Log.d("ULT_TRANSPORT", "sendBitmap ${bmp.width}x${bmp.height}")
        return true
    }
    override fun disconnect() {}
}


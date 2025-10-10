package com.clearframe.app.hud

import android.content.Context
import android.graphics.Bitmap
import android.util.Log

/** Abstraction so the app compiles without the vendor SDK. */
interface UltraliteSDK {
    fun connect(context: Context): Boolean
    fun sendImage(frame: Bitmap)
    fun disconnect()
}

/** Default no-SDK client: logs instead of sending to glasses. */
class LogOnlyClient : UltraliteSDK {
    override fun connect(context: Context) = true
    override fun sendImage(frame: Bitmap) {
        Log.d("Z100HUD", "frame ${frame.width}x${frame.height} sent (log-only)")
    }
    override fun disconnect() {}
}

/** Placeholder for a real Vuzix client. */
class VuzixUltraliteClient : UltraliteSDK {
    override fun connect(context: Context): Boolean {
        // TODO: Initialize Ultralite SDK, requestControl(), return true on success
        return false
    }
    override fun sendImage(frame: Bitmap) {
        // TODO: sdk.sendImage(frame)
    }
    override fun disconnect() {
        // TODO: sdk.disconnect()
    }
}


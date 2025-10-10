package com.clearframe.app.hud

import android.graphics.Bitmap
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

/**
 * Interface to deliver frames to the Z100.
 * Replace LogcatHudClient with an Ultralite SDK client when you add the SDK.
 */
interface Z100HudClient {
    suspend fun sendFrame(bitmap: Bitmap): Unit
}

/**
 * Temporary client: logs payload size to verify the pipeline.
 * NOTE: Block-bodied function returning Unit avoids type-inference issues.
 */
class LogcatHudClient : Z100HudClient {
    override suspend fun sendFrame(bitmap: Bitmap) {
        // Do the work on IO dispatcher, but do not return its result
        withContext(Dispatchers.IO) {
            val bos = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, bos)
            val bytes = bos.toByteArray()
            Log.i("Z100HudClient", "Sim send frame: ${bytes.size} bytes")
        }
        // Implicit Unit return
    }
}

/**
 * Simple throttle to cap BLE throughput (~3 fps by default).
 */
class ThrottledHudSender(
    private val client: Z100HudClient,
    private val minIntervalMs: Long = 350L
) {
    @Volatile private var lastSent = 0L

    suspend fun maybeSend(bitmap: Bitmap) {
        val now = System.currentTimeMillis()
        if (now - lastSent >= minIntervalMs) {
            lastSent = now
            client.sendFrame(bitmap)
        }
    }
}

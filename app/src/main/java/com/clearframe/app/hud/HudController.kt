package com.clearframe.app.hud

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import androidx.annotation.DrawableRes
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs

/**
 * Orchestrates: heading + position -> render -> throttled send.
 * This version is NULL-SAFE for the map bitmap and will not crash if the resource is missing.
 */
class HudController(
    private val context: Context,
    @DrawableRes private val mapRes: Int,
    private val headingProvider: HeadingProvider,
    private val sender: ThrottledHudSender,
    private val params: HudParams = HudParams()
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val userPos = AtomicReference(Pair(500f, 500f))

    // Null-safe load (decodeResource may return null); we log and avoid crashing.
    private val srcBitmap: Bitmap? by lazy {
        try {
            BitmapFactory.decodeResource(context.resources, mapRes).also {
                if (it == null) Log.e("HudController", "school_map decode failed (null). Check res/drawable(-nodpi)/school_map.png")
            }
        } catch (t: Throwable) {
            Log.e("HudController", "Exception decoding school_map: ${t.message}", t)
            null
        }
    }

    @Volatile private var lastHeading = 0f
    @Volatile private var lastSentHeading = 0f

    fun start() {
        headingProvider.start()
        scope.launch {
            headingProvider.headingDeg.collectLatest { hdg ->
                lastHeading = hdg
                maybeRenderAndSend(reason = "heading")
            }
        }
    }

    fun stop() {
        headingProvider.stop()
        scope.coroutineContext.cancelChildren()
    }

    fun setUserPosition(x: Float, y: Float) {
        userPos.set(Pair(x, y))
        scope.launch { maybeRenderAndSend(reason = "position") }
    }

    fun onStep(dxPx: Float = 0f, dypx: Float = -25f) {
        val (x, y) = userPos.get()
        setUserPosition(x + dxPx, y + dypx)
    }

    private suspend fun maybeRenderAndSend(reason: String) {
        // Avoid spinning when we can't render
        val base = srcBitmap ?: run {
            Log.w("HudController", "No map bitmap available; skipping HUD send.")
            return
        }

        if (reason == "heading" && abs(angularDelta(lastHeading, lastSentHeading)) < 5f) {
            return
        }

        val (ux, uy) = userPos.get()

        try {
            val bmp = HudMirrorRenderer.render(
                sourceMap = base,
                userX = ux,
                userY = uy,
                headingDeg = lastHeading,
                params = params
            )
            sender.maybeSend(bmp)
            lastSentHeading = lastHeading
            Log.d("HudController", "Sent HUD ($reason) at heading=$lastHeading")
        } catch (t: Throwable) {
            Log.e("HudController", "Render/send failed: ${t.message}", t)
        }
    }

    private fun angularDelta(a: Float, b: Float): Float {
        var d = (a - b + 540f) % 360f - 180f
        if (d < -180f) d += 360f
        return d
    }
}

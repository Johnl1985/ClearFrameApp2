package com.clearframe.app

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/**
 * Minimal, XML-free Activity:
 * - No AppCompat, no lifecycle deps
 * - Programmatic UI (no res/layout needed)
 * - Hooks to Z100HudMirror for Start / Checkerboard / Map
 */
class MainActivity : Activity() {

    companion object {
        private const val TAG = "MainActivity"
    }

    private lateinit var hud: Z100HudMirror

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Build UI in code
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(20))
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        val statusText = TextView(this).apply {
            text = "Ready. Tap Start HUD."
            textSize = 16f
            setPadding(0, 0, 0, dp(12))
        }
        root.addView(statusText, ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        val btnStart = Button(this).apply { text = "Start HUD" }
        root.addView(btnStart, ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        root.addView(spacer())

        val btnChecker = Button(this).apply { text = "Send Checkerboard" }
        root.addView(btnChecker, ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        root.addView(spacer())

        val btnMap = Button(this).apply { text = "Send Map (school_map)" }
        root.addView(btnMap, ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        setContentView(root)

        // Mirror driver
        hud = Z100HudMirror(applicationContext)

        btnStart.setOnClickListener {
            if (hud.start()) {
                Log.i(TAG, "HUD stream started.")
                toast("HUD stream started.")
                statusText.text = "HUD connected."
            } else {
                Log.i(TAG, "HUD start failed (initial). Tap Start HUD when the glasses are ready.")
                toast("HUD start failed. Ensure glasses are connected, then tap Start HUD.")
                statusText.text = "Not connected. Pair glasses and tap Start HUD."
            }
        }

        btnChecker.setOnClickListener {
            Log.i(TAG, "HUD push checkerboard (640x400)")
            val ok = hud.pushCheckerboard()
            toast(if (ok) "Checkerboard sent." else "Checkerboard not confirmed.")
        }

        btnMap.setOnClickListener {
            val bmp = loadBitmap("school_map")
            if (bmp == null) {
                toast("No map found. Add school_map.png to res/drawable or assets.")
                return@setOnClickListener
            }
            Log.i(TAG, "HUD push school_map (${bmp.width}x${bmp.height})")
            val ok = hud.pushBitmap(bmp)
            if (!ok) Log.w(TAG, "Map push did not confirm on any path.")
            toast(if (ok) "Map sent." else "Map not confirmed.")
        }
    }

    override fun onStop() {
        super.onStop()
        if (this::hud.isInitialized) hud.stop()
    }

    /* -------------------- helpers -------------------- */

    private fun spacer(): View = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(12)
        )
    }

    private fun dp(px: Int): Int =
        (px * resources.displayMetrics.density).toInt()

    private fun toast(msg: String) {
        Log.i(TAG, msg)
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    /**
     * Tries both res/drawable (by name) and assets (name.png).
     * Returns null if neither exists.
     */
    private fun loadBitmap(baseName: String): Bitmap? {
        // Try drawable resource (e.g., R.drawable.school_map)
        val resId = resources.getIdentifier(baseName, "drawable", packageName)
        if (resId != 0) {
            return BitmapFactory.decodeResource(resources, resId)
        }

        // Try assets (e.g., assets/school_map.png)
        return try {
            assets.open("$baseName.png").use { input ->
                BitmapFactory.decodeStream(input)
            }
        } catch (e: Exception) {
            null
        }
    }
}

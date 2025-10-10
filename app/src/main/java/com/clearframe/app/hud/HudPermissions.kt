package com.clearframe.app.hud

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

/**
 * Centralized Bluetooth runtime-permission helper for the HUD pipeline.
 */
object HudPermissions {
    const val REQ = 8802

    /** Return the set of permissions we may need at runtime. */
    fun requiredPermissions(): Array<String> {
        val list = mutableListOf<String>()
        // BLUETOOTH is a normal permission on modern Android; no runtime grant required, but harmless here.
        list.add(Manifest.permission.BLUETOOTH)

        if (Build.VERSION.SDK_INT >= 31) { // Android 12+
            list.add(Manifest.permission.BLUETOOTH_CONNECT)
            list.add(Manifest.permission.BLUETOOTH_SCAN)
            // Do NOT request location just to scan; we use scan without location (neverForLocation in manifest).
        }
        return list.toTypedArray()
    }

    /** Request any missing permissions. Safe to call in onStart(). */
    fun ensure(activity: Activity) {
        val missing = requiredPermissions().filter {
            ContextCompat.checkSelfPermission(activity, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            ActivityCompat.requestPermissions(activity, missing.toTypedArray(), REQ)
        }
    }
}

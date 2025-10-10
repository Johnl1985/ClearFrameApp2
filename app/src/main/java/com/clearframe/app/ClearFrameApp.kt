package com.clearframe.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build

/**
 * Ensures a notification channel exists as soon as the app starts.
 * This makes the system "Allow notifications" toggle available on Samsung.
 */
class ClearFrameApp : Application() {
    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= 26) {
            val mgr = getSystemService(NotificationManager::class.java)
            val ch = NotificationChannel(
                "cf_default",          // keep this id; the app will use it for debug pings
                "ClearFrame",          // visible name in system settings
                NotificationManager.IMPORTANCE_HIGH
            )
            mgr.createNotificationChannel(ch)
        }
    }
}


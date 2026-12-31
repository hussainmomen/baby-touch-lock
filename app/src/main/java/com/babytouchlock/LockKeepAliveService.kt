/*
 * Baby Touch Lock
 * Copyright (C) 2026 Davide Micieli
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.babytouchlock

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder

/**
 * Keeps the process alive so the touch lock can be re-applied at any time.
 *
 * This is the belt to the accessibility service's braces: a foreground service is not subject to
 * the background-service limits that stop an ordinary service minutes after the app goes idle, so
 * the lock state, the retry chain and the barrier keep working after a reboot and after an OEM
 * task killer has been through.
 *
 * It is deliberately quiet: the notification channel has IMPORTANCE_MIN, no sound, no vibration,
 * no badge and it is hidden from the lockscreen, and the notification itself is ongoing so it
 * cannot be swiped away. Nothing is ever drawn over the screen.
 */
class LockKeepAliveService : Service() {

    override fun onCreate() {
        super.onCreate()
        createChannel()
        startForeground(NOTIFICATION_ID, buildNotification())
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Re-assert on every start, including a sticky restart by the system.
        startForeground(NOTIFICATION_ID, buildNotification())
        if (PreferencesManager.isLocked(this)) {
            BabyTouchLockAccessibilityService.instance?.reapplyPersistedLock()
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    /**
     * Swiping the app out of recents must never stop the lock: the service is started (not bound)
     * and stopWithTask is false, so it simply keeps running.
     */
    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        if (PreferencesManager.isLocked(this)) {
            BabyTouchLockAccessibilityService.instance?.reapplyPersistedLock()
        }
    }

    private fun createChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.keepalive_channel_name),
            NotificationManager.IMPORTANCE_MIN
        ).apply {
            setShowBadge(false)
            setSound(null, null)
            enableVibration(false)
            enableLights(false)
            // Not shown on the lockscreen at all.
            lockscreenVisibility = Notification.VISIBILITY_SECRET
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_baby_touch_lock)
            .setContentTitle(getString(R.string.keepalive_title))
            .setContentText(getString(R.string.keepalive_text))
            .setOngoing(true)
            .setAutoCancel(false)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setPriority(Notification.PRIORITY_MIN)
            .setSound(null)
            .setVibrate(null)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "keep_alive"
        private const val NOTIFICATION_ID = 4702

        /** Starts the service; harmless when it is already running. Never throws. */
        fun start(context: Context) {
            try {
                val intent = Intent(context, LockKeepAliveService::class.java)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (_: Exception) {
            }
        }
    }
}

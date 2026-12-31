/*
 * Baby Touch Lock
 * Copyright (C) 2026 Davide Micieli
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.babytouchlock

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock

/**
 * Brings the touch lock back after a reboot, after an in-place update, and after any moment the
 * lock is lost.
 *
 * Nothing an app draws can appear before the user unlocks the device, and the system does not
 * bind an accessibility service until then either, so the job here is to be ready and to keep
 * trying: a chain of alarms runs for the first minutes after boot and re-applies the saved lock
 * the moment the accessibility service is connected. The receiver is direct-boot aware so the
 * chain starts at LOCKED_BOOT_COMPLETED, before the device is unlocked at all.
 */
class BabyTouchLockBootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return

        if (action == ACTION_TICK) {
            tick(context)
            return
        }
        if (action !in BOOT_ACTIONS) return
        if (!PreferencesManager.isLocked(context)) return

        // Re-assert the saved state first, so nothing that runs later can see it half cleared.
        PreferencesManager.setLocked(context, true)
        LockKeepAliveService.start(context)
        startRetryChain(context)
        RelockJobService.schedule(context)
        tick(context)
    }

    /** One attempt: re-assert the state, and re-apply it if the service is up. */
    private fun tick(context: Context) {
        if (!PreferencesManager.isLocked(context)) return
        BabyTouchLockAccessibilityService.instance?.reapplyPersistedLock()
    }

    /**
     * Chain of one-shot alarms over the first ~15 minutes after boot. Each fire wakes the process,
     * which is also what lets the system hand the accessibility service back to us sooner.
     */
    private fun startRetryChain(context: Context) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        val start = SystemClock.elapsedRealtime()
        RETRY_DELAYS_MS.forEachIndexed { index, delay ->
            val pending = tickIntent(context, index)
            val at = start + delay
            try {
                am.setExact(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pending)
            } catch (_: Exception) {
                try {
                    am.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pending)
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun tickIntent(context: Context, index: Int): PendingIntent {
        val intent = Intent(context, BabyTouchLockBootReceiver::class.java).apply {
            action = ACTION_TICK
        }
        var flags = PendingIntent.FLAG_UPDATE_CURRENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flags = flags or PendingIntent.FLAG_IMMUTABLE
        return PendingIntent.getBroadcast(context, 1000 + index, intent, flags)
    }

    companion object {
        const val ACTION_TICK = "com.babytouchlock.action.RELOCK_TICK"

        /** Boot, vendor quick boot, in-place update. */
        private val BOOT_ACTIONS = setOf(
            Intent.ACTION_LOCKED_BOOT_COMPLETED,
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            "android.intent.action.QUICKBOOT_POWERON",
            "com.htc.intent.action.QUICKBOOT_POWERON",
            "android.intent.action.HTC_QUICKBOOT_POWERON"
        )

        /** 2 s to 15 min: dense at first, then sparse, so a slow rebind is still caught. */
        private val RETRY_DELAYS_MS = longArrayOf(
            2_000L, 5_000L, 10_000L, 20_000L, 40_000L, 60_000L,
            120_000L, 180_000L, 300_000L, 600_000L, 900_000L
        )
    }
}

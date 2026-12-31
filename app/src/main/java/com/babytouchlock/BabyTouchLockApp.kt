/*
 * Baby Touch Lock
 * Copyright (C) 2026 Davide Micieli
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.babytouchlock

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat

/**
 * Registers the unlock/screen-on listener as soon as the process exists.
 *
 * The system never binds an accessibility service before the user unlocks the device, so the
 * fastest an app can do anything is the moment the user is unlocked. These three broadcasts are
 * the earliest signals available to a normal app, and a runtime registration receives them even
 * though the manifest cannot (they are not on the implicit-broadcast exemption list).
 */
class BabyTouchLockApp : Application() {

    override fun onCreate() {
        super.onCreate()
        try {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_USER_UNLOCKED)
                addAction(Intent.ACTION_USER_PRESENT)
                addAction(Intent.ACTION_SCREEN_ON)
            }
            ContextCompat.registerReceiver(
                this,
                RelockOnWakeReceiver(),
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
        } catch (_: Exception) {
        }
    }
}

/**
 * Re-applies the saved lock the instant the device is unlocked or the screen wakes up.
 * No-op when the saved state is unlocked or the accessibility service is not connected yet
 * (the retry chain and onServiceConnected cover that case).
 */
class RelockOnWakeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (!PreferencesManager.isLocked(context)) return
        BabyTouchLockAccessibilityService.instance?.reapplyPersistedLock()
    }
}

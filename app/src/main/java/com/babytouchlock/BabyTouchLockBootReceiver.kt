/*
 * Baby Touch Lock
 * Copyright (C) 2026 Davide Micieli
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package com.babytouchlock

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Brings the touch lock back after the phone reboots, and after the app is updated in place.
 *
 * The overlay can only be drawn by the accessibility service, and only the system can bind
 * that service, so this receiver never tries to start it. What it does is keep the saved
 * state authoritative (a reboot can never leave it half cleared) and re-apply the lock
 * immediately when the service is already connected in this process. When the service is not
 * connected yet, the system binds it during boot and its own onServiceConnected reads the
 * saved state and puts the lock back on.
 */
class BabyTouchLockBootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action !in BOOT_ACTIONS) return
        if (!PreferencesManager.isLocked(context)) return

        // Re-write the saved state so it is on disk before anything else can run.
        PreferencesManager.setLocked(context, true)

        // If the service is already up in this process, re-apply right now instead of waiting
        // for the next reconnect. No-op when the service is not connected.
        BabyTouchLockAccessibilityService.instance?.reapplyPersistedLock()
    }

    companion object {
        /**
         * Standard boot, the vendor quick-boot variants used by several OEM ROMs, and the
         * in-place update broadcast so installing a new version does not drop the lock.
         */
        private val BOOT_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            "android.intent.action.QUICKBOOT_POWERON",
            "com.htc.intent.action.QUICKBOOT_POWERON",
            "android.intent.action.HTC_QUICKBOOT_POWERON"
        )
    }
}

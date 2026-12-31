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

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.Display
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import androidx.core.content.ContextCompat

/**
 * Core Accessibility Service providing touch interception.
 *
 * The lock is a single full-screen, fully transparent, non-focusable barrier
 * ([BabyTouchLockBackgroundView]) laid over the display. It swallows every touch, so
 * taps and swipes do nothing, while the screen keeps showing exactly what the app
 * underneath is showing: no hint, no handle, no dim, no toast.
 *
 * Hardware keys are never consumed. Volume presses are only observed, to recognise the
 * unlock sequence and the emergency gesture, and they still reach the system so the
 * volume works normally. Every other key (numeric keypad, D-pad, OK, call and end keys)
 * is passed through untouched and reaches the app underneath, so the phone stays
 * fully usable with the keypad while the touchscreen is dead.
 */
class BabyTouchLockAccessibilityService : AccessibilityService() {

    private var windowManager: WindowManager? = null

    // Single window: the invisible full-screen touch barrier.
    private var backgroundView: BabyTouchLockBackgroundView? = null
    private var backgroundViewLayoutParams: WindowManager.LayoutParams? = null

    // PIN pad, shown only after the unlock sequence is completed and a PIN is set.
    // The same instance is reused for the whole lock session so failed-attempt lockout persists.
    private var pinPadView: PinPadView? = null
    private var pinPadAttached = false

    private val handler = Handler(Looper.getMainLooper())

    private var pendingLockRunnable: Runnable? = null

    // Bounded retries for attaching the barrier, used when the system refuses the overlay.
    private var lockRetryCount = 0

    private val gestureDetector = VolumeGestureDetector()

    private var vibrator: Vibrator? = null

    val isPendingLockActive: Boolean
        get() = pendingLockRunnable != null

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            ContextCompat.getSystemService(this, Vibrator::class.java)
        }
        BabyTouchLockTileService.updateTile(this, isLocked)

        // The system never binds an accessibility service before the user unlocks the device, so
        // this is the earliest moment the barrier can exist. Apply at once, and once more shortly
        // after, in case the window is not ready yet on a slow device.
        reapplyPersistedLock()
        handler.postDelayed({ reapplyPersistedLock() }, 1500L)
    }

    /**
     * Re-applies the saved lock state, when it says locked.
     *
     * Called when the accessibility service connects (including the reconnect the system does
     * after a reboot or after it killed our process) and from the boot receiver. Silent and
     * invisible, exactly like every other lock path.
     */
    fun reapplyPersistedLock() {
        if (!PreferencesManager.isLocked(this)) return
        if (isLocked && backgroundView != null) return
        if (isLocked) {
            // A previous attempt marked itself locked but no barrier is attached: the system
            // refused the overlay, which happens while it is still starting up. Start clean.
            isLocked = false
            gestureDetector.reset()
        }
        lock()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        pendingLockRunnable?.let { handler.removeCallbacks(it) }
        pendingLockRunnable = null
        if (isLocked) {
            hideLockWindows(persistUnlock = false)
        }
        BabyTouchLockTileService.updateTile(this, false)
        instance = null
        return super.onUnbind(intent)
    }

    override fun onInterrupt() {
        // No-op
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Zero overhead (no global accessibility event dispatching)
    }

    override fun onDestroy() {
        pendingLockRunnable?.let { handler.removeCallbacks(it) }
        pendingLockRunnable = null
        if (isLocked) {
            hideLockWindows(persistUnlock = false)
        }
        BabyTouchLockTileService.updateTile(this, false)
        instance = null
        super.onDestroy()
    }

    /**
     * Activates the invisible touch barrier, optionally after a specified delay.
     *
     * @param delayMs Delay in milliseconds before showing the lock windows.
     *                Useful when triggered from Quick Settings to allow the notification shade
     *                to finish its collapse animation smoothly.
     */
    fun lock(delayMs: Long = 0L) {
        pendingLockRunnable?.let { handler.removeCallbacks(it) }
        pendingLockRunnable = null

        if (delayMs <= 0L) {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                showLockWindows()
            } else {
                handler.post { showLockWindows() }
            }
        } else {
            val runnable = Runnable {
                pendingLockRunnable = null
                showLockWindows()
            }
            pendingLockRunnable = runnable
            handler.postDelayed(runnable, delayMs)
        }
    }

    /**
     * Deactivates the touch barrier. Silent: no toast, no sound.
     */
    fun unlock() {
        pendingLockRunnable?.let { handler.removeCallbacks(it) }
        pendingLockRunnable = null

        if (Looper.myLooper() == Looper.getMainLooper()) {
            hideLockWindows(persistUnlock = true)
        } else {
            handler.post { hideLockWindows(persistUnlock = true) }
        }
    }

    /**
     * Closes the notification shade / Quick Settings drawer across all Android versions.
     * Uses Android 12+ (API 31+) Global Action, or StatusBarManager reflection / broadcast on Android 11 and below.
     */
    fun collapseSystemUI() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
            } else {
                // 1. Try reflection on StatusBarManager.collapsePanels (supported on Android <= 11)
                try {
                    val statusBarManager = getSystemService("statusbar")
                    val collapseMethod = Class.forName("android.app.StatusBarManager")
                        .getMethod("collapsePanels")
                    collapseMethod.isAccessible = true
                    collapseMethod.invoke(statusBarManager)
                } catch (_: Exception) {}

                // 2. Broadcast fallback for legacy AOSP builds
                try {
                    @Suppress("DEPRECATION")
                    val closeIntent = Intent(Intent.ACTION_CLOSE_SYSTEM_DIALOGS)
                    sendBroadcast(closeIntent)
                } catch (_: Exception) {}
            }
        } catch (_: Exception) {}
    }

    @SuppressLint("InflateParams")
    private fun showLockWindows() {
        if (isLocked) return
        isLocked = true
        // The saved state outlives the process: it is what brings the lock back after a reboot.
        PreferencesManager.setLocked(this, true)
        gestureDetector.pattern = PreferencesManager.getUnlockPattern(this)
        gestureDetector.windowMs = PreferencesManager.getUnlockWindowMs(this)
        gestureDetector.reset()
        BabyTouchLockTileService.updateTile(this, true)

        val wm = windowManager ?: (getSystemService(WINDOW_SERVICE) as WindowManager).also { windowManager = it }

        // Proactively collapse notification shade if opened from Quick Settings tile
        collapseSystemUI()
        val shortDelay = resources.getInteger(R.integer.collapse_delay_short_ms).toLong()
        val longDelay = resources.getInteger(R.integer.collapse_delay_long_ms).toLong()
        handler.postDelayed({ collapseSystemUI() }, shortDelay)
        handler.postDelayed({ collapseSystemUI() }, longDelay)

        val displaySize = getRealDisplaySize(wm)

        // Full-screen barrier: transparent, non-focusable, and with no dimming.
        // FLAG_NOT_FOCUSABLE keeps the window out of the input focus path, so hardware
        // keys keep going to the app underneath and only touches are swallowed here.
        backgroundViewLayoutParams = WindowManager.LayoutParams(
            displaySize.x,
            displaySize.y,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        )

        backgroundView = BabyTouchLockBackgroundView(this) {
            collapseSystemUI()
        }

        try {
            wm.addView(backgroundView, backgroundViewLayoutParams)
            backgroundView?.requestApplyInsets()
            lockRetryCount = 0
        } catch (_: Exception) {
            // Refused: the saved state stays locked, and the attach is retried shortly. Never
            // leave the app believing it is locked while nothing is on screen.
            backgroundView = null
            backgroundViewLayoutParams = null
            isLocked = false
            gestureDetector.reset()
            BabyTouchLockTileService.updateTile(this, false)
            scheduleLockRetry()
        }
    }

    /**
     * Shows the PIN pad overlay on top of the barrier. Only reachable after the unlock
     * sequence is completed, and only when PIN protection is enabled.
     */
    @SuppressLint("InflateParams")
    private fun showPinPad() {
        if (!isLocked || pinPadAttached) return
        val wm = windowManager ?: return

        val pad = pinPadView ?: (LayoutInflater.from(this)
            .inflate(R.layout.view_pin_pad, null) as PinPadView).also { pad ->
            pad.setCallbacks(
                verifier = { pin -> PreferencesManager.verifyPin(this, pin) },
                onSuccess = { unlock() },
                onCancel = { hidePinPad() }
            )
            pinPadView = pad
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER
        }

        try {
            pad.prepareForDisplay()
            wm.addView(pad, params)
            pinPadAttached = true
        } catch (_: Exception) {
            pad.stopTimers()
        }
    }

    /**
     * Removes the PIN pad overlay and returns to the silent locked state.
     */
    private fun hidePinPad() {
        removePinPadWindow()
    }

    private fun removePinPadWindow() {
        val pad = pinPadView ?: return
        pad.stopTimers()
        if (pinPadAttached) {
            try {
                windowManager?.removeView(pad)
            } catch (_: Exception) {}
            pinPadAttached = false
        }
    }

    /**
     * Removes the lock windows.
     *
     * [persistUnlock] is true only when the user unlocked on purpose (pattern, emergency
     * gesture or PIN): that is the only path that clears the saved state. When the system
     * tears the service down we keep the saved state, so the lock comes back on its own.
     */
    private fun hideLockWindows(persistUnlock: Boolean) {
        if (!isLocked) return
        isLocked = false
        gestureDetector.reset()
        BabyTouchLockTileService.updateTile(this, false)

        removePinPadWindow()
        pinPadView = null

        val wm = windowManager
        if (wm != null && backgroundView != null) {
            try {
                wm.removeView(backgroundView)
            } catch (_: Exception) {}
        }
        backgroundView = null
        backgroundViewLayoutParams = null

        lockRetryCount = 0
        if (persistUnlock) {
            PreferencesManager.setLocked(this, false)
            vibrateUnlockFeedback()
        }
    }

    /**
     * Retries attaching the barrier shortly after a refused attach. The saved state is still
     * locked, so this keeps going until the barrier is really on screen (bounded, so a device
     * that can never show it does not spin).
     */
    private fun scheduleLockRetry() {
        if (lockRetryCount >= MAX_LOCK_RETRIES) return
        lockRetryCount++
        handler.postDelayed({ reapplyPersistedLock() }, 1500L)
    }

    private fun onVolumePress(key: Char) {
        when (gestureDetector.onPress(key, SystemClock.elapsedRealtime())) {
            VolumeGestureDetector.Result.EMERGENCY -> {
                // Emergency gesture: always unlocks, PIN included.
                unlock()
            }
            VolumeGestureDetector.Result.PATTERN -> {
                if (PreferencesManager.isPinEnabled(this)) {
                    showPinPad()
                } else {
                    unlock()
                }
            }
            VolumeGestureDetector.Result.NONE -> Unit
        }
    }

    /**
     * Returns the full physical display size (including system bar areas).
     * Uses [WindowManager.getCurrentWindowMetrics] on Android 11+ and [DisplayManager] below,
     * avoiding the deprecated [WindowManager.getDefaultDisplay].
     */
    private fun getRealDisplaySize(wm: WindowManager): Point {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.currentWindowMetrics.bounds
            return Point(bounds.width(), bounds.height())
        }
        val size = Point()
        val displayManager = getSystemService(DisplayManager::class.java)
        val display = displayManager?.getDisplay(Display.DEFAULT_DISPLAY)
        // Display.getRealSize is only deprecated from API 31; this branch runs on API 26-29 only.
        @Suppress("DEPRECATION")
        display?.getRealSize(size)
        return size
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val wm = windowManager ?: return
        val bg = backgroundView ?: return
        val bgParams = backgroundViewLayoutParams ?: return

        val displaySize = getRealDisplaySize(wm)
        bgParams.width = displaySize.x
        bgParams.height = displaySize.y

        if (isLocked) {
            try {
                wm.updateViewLayout(bg, bgParams)
                bg.requestApplyInsets()
            } catch (_: Exception) {}
        }
    }

    /**
     * Short, silent confirmation that the lock is released. Nothing visible, no sound.
     */
    private fun vibrateUnlockFeedback() {
        val v = vibrator ?: return
        if (!v.hasVibrator()) return
        val duration = resources.getInteger(R.integer.vibration_feedback_duration_ms).toLong()
        try {
            v.vibrate(VibrationEffect.createOneShot(duration, VibrationEffect.DEFAULT_AMPLITUDE))
        } catch (_: Exception) {}
    }

    /**
     * Observes hardware keys while locked. Nothing is ever consumed:
     * - volume keys keep working and also feed the unlock gesture detector;
     * - every other key (keypad, D-pad, OK, call/end, power) is left completely alone,
     *   so the app underneath receives it exactly as if no lock were present.
     */
    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (isLocked && event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_VOLUME_UP -> onVolumePress(VolumeGestureDetector.KEY_UP)
                KeyEvent.KEYCODE_VOLUME_DOWN -> onVolumePress(VolumeGestureDetector.KEY_DOWN)
            }
        }
        return super.onKeyEvent(event)
    }

    companion object {
        var instance: BabyTouchLockAccessibilityService? = null
        var isLocked = false
        private const val MAX_LOCK_RETRIES = 40
    }
}

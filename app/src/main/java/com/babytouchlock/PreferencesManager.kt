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

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Helper object for managing application preferences and persistence via [SharedPreferences].
 */
object PreferencesManager {
    private const val PREFS_NAME = "baby_touch_lock_prefs"
    const val PREF_TILE_ADDED = "pref_tile_added"
    const val PREF_PIN_ENABLED = "pref_pin_enabled"
    private const val PREF_PIN_HASH = "pref_pin_hash"
    private const val PREF_PIN_SALT = "pref_pin_salt"
    private const val PREF_PIN_LENGTH = "pref_pin_length"
    private const val PREF_UNLOCK_PATTERN = "pref_unlock_pattern"
    private const val PREF_UNLOCK_WINDOW_MS = "pref_unlock_window_ms"
    private const val PREF_LOCKED = "pref_locked"

    const val PIN_MIN_LENGTH = 3
    const val PIN_MAX_LENGTH = 8

    private fun getPrefs(context: Context): SharedPreferences {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    /**
     * Volume-key sequence that unlocks the screen, as a string of 'U' and 'D'.
     * Default: Volume Up, Volume Down, Volume Up, Volume Down.
     */
    fun getUnlockPattern(context: Context): String {
        val stored = getPrefs(context).getString(PREF_UNLOCK_PATTERN, null)
        if (stored == null || !isValidPattern(stored)) {
            return VolumeGestureDetector.DEFAULT_PATTERN
        }
        return stored
    }

    /**
     * Stores a new unlock sequence. Invalid input is ignored.
     */
    fun setUnlockPattern(context: Context, pattern: String) {
        if (!isValidPattern(pattern)) return
        getPrefs(context).edit().putString(PREF_UNLOCK_PATTERN, pattern).apply()
    }

    /**
     * Time window, in milliseconds, allowed for the whole unlock sequence.
     */
    fun getUnlockWindowMs(context: Context): Long {
        val stored = getPrefs(context).getLong(PREF_UNLOCK_WINDOW_MS, -1L)
        if (stored < VolumeGestureDetector.MIN_WINDOW_MS || stored > VolumeGestureDetector.MAX_WINDOW_MS) {
            return VolumeGestureDetector.DEFAULT_WINDOW_MS
        }
        return stored
    }

    fun setUnlockWindowMs(context: Context, windowMs: Long) {
        val clamped = windowMs.coerceIn(
            VolumeGestureDetector.MIN_WINDOW_MS,
            VolumeGestureDetector.MAX_WINDOW_MS
        )
        getPrefs(context).edit().putLong(PREF_UNLOCK_WINDOW_MS, clamped).apply()
    }

    fun isValidPattern(pattern: String): Boolean {
        if (pattern.length < VolumeGestureDetector.MIN_PATTERN_LENGTH ||
            pattern.length > VolumeGestureDetector.MAX_PATTERN_LENGTH
        ) {
            return false
        }
        return pattern.all { it == VolumeGestureDetector.KEY_UP || it == VolumeGestureDetector.KEY_DOWN }
    }

    /**
     * Checks if a PIN code is required after the unlock sequence is completed.
     * Default: false (disabled).
     */
    fun isPinEnabled(context: Context): Boolean {
        val prefs = getPrefs(context)
        return prefs.getBoolean(PREF_PIN_ENABLED, false) && prefs.getString(PREF_PIN_HASH, null) != null
    }

    /**
     * Stores a new PIN (as a salted SHA-256 hash) and enables PIN protection.
     */
    fun setPin(context: Context, pin: String) {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val saltB64 = Base64.encodeToString(salt, Base64.NO_WRAP)
        getPrefs(context).edit()
            .putString(PREF_PIN_SALT, saltB64)
            .putString(PREF_PIN_HASH, hashPin(pin, saltB64))
            .putInt(PREF_PIN_LENGTH, pin.length)
            .putBoolean(PREF_PIN_ENABLED, true)
            .apply()
    }

    /**
     * Disables PIN protection and erases the stored PIN hash.
     */
    fun clearPin(context: Context) {
        getPrefs(context).edit()
            .remove(PREF_PIN_SALT)
            .remove(PREF_PIN_HASH)
            .remove(PREF_PIN_LENGTH)
            .putBoolean(PREF_PIN_ENABLED, false)
            .apply()
    }

    /**
     * Length of the stored PIN (used to auto-submit on the overlay keypad), or 0 if none.
     */
    fun getPinLength(context: Context): Int {
        return getPrefs(context).getInt(PREF_PIN_LENGTH, 0)
    }

    /**
     * Verifies the given PIN against the stored hash.
     */
    fun verifyPin(context: Context, pin: String): Boolean {
        val prefs = getPrefs(context)
        val salt = prefs.getString(PREF_PIN_SALT, null) ?: return false
        val expected = prefs.getString(PREF_PIN_HASH, null) ?: return false
        return MessageDigest.isEqual(
            expected.toByteArray(Charsets.UTF_8),
            hashPin(pin, salt).toByteArray(Charsets.UTF_8)
        )
    }

    private fun hashPin(pin: String, saltB64: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(Base64.decode(saltB64, Base64.NO_WRAP))
        val hash = digest.digest(pin.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(hash, Base64.NO_WRAP)
    }

    /**
     * Whether the touch lock was on when the app last wrote its state.
     *
     * This is the state that survives process death and a reboot: locking writes it,
     * unlocking through the pattern, the emergency gesture or the PIN clears it.
     */
    fun isLocked(context: Context): Boolean {
        // Device-encrypted copy first: it is readable during Direct Boot, before the user has
        // unlocked the phone, which is exactly when the boot path needs to know.
        try {
            val de = devicePrefs(context)
            if (de.contains(PREF_LOCKED)) return de.getBoolean(PREF_LOCKED, false)
        } catch (_: Exception) {
        }
        // Fall back to the credential-encrypted copy (state written by 1.3.0 and earlier).
        return try {
            getPrefs(context).getBoolean(PREF_LOCKED, false)
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Stores the lock state. Committed synchronously: the value has to be on disk before the
     * process can be killed, and a reboot is exactly the case this state exists for.
     */
    fun setLocked(context: Context, locked: Boolean) {
        try {
            devicePrefs(context).edit().putBoolean(PREF_LOCKED, locked).commit()
        } catch (_: Exception) {
        }
        try {
            getPrefs(context).edit().putBoolean(PREF_LOCKED, locked).commit()
        } catch (_: Exception) {
        }
    }

    /** Device-encrypted store: available during Direct Boot, before the first unlock. */
    private fun devicePrefs(context: Context): SharedPreferences {
        return context.createDeviceProtectedStorageContext()
            .getSharedPreferences(PREFS_NAME + "_de", Context.MODE_PRIVATE)
    }

    /**
     * Checks if the Quick Settings tile was added to the active status bar tiles.
     */
    fun isTileAdded(context: Context): Boolean {
        return getPrefs(context).getBoolean(PREF_TILE_ADDED, false)
    }

    /**
     * Updates whether the Quick Settings tile was added.
     */
    fun setTileAdded(context: Context, added: Boolean) {
        getPrefs(context).edit().putBoolean(PREF_TILE_ADDED, added).apply()
    }
}

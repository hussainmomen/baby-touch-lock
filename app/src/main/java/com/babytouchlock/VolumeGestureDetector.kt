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

/**
 * Recognises the volume-key unlock pattern and the emergency gesture.
 *
 * Only volume keys are ever fed to this class; no other hardware key takes part in
 * the gesture, so typing on the physical keypad can never unlock the screen.
 *
 * The pattern is a short sequence of volume presses, for example "UDUD"
 * (Volume Up, Volume Down, Volume Up, Volume Down). The whole sequence must be
 * completed inside [windowMs]. Matching is done on the tail of the recent presses,
 * so a stray press before the sequence does not block it, and a wrong press simply
 * shifts the window instead of locking the user out for a while.
 *
 * The emergency gesture is fixed: [EMERGENCY_PRESS_COUNT] Volume Up presses inside
 * [EMERGENCY_WINDOW_MS]. It is independent of the configured pattern and always
 * unlocks, so a forgotten or mistyped pattern cannot strand the phone.
 *
 * Pure logic, no Android dependencies, so the behaviour is easy to reason about and
 * costs nothing while the screen is locked.
 */
class VolumeGestureDetector {

    /** Sequence of [KEY_UP] / [KEY_DOWN] characters that unlocks. */
    var pattern: String = DEFAULT_PATTERN

    /** Maximum time from the first to the last press of the sequence. */
    var windowMs: Long = DEFAULT_WINDOW_MS

    private val presses = ArrayDeque<Long>()
    private val sequence = StringBuilder()

    /**
     * Feeds one volume press. [nowMs] is a monotonic timestamp in milliseconds.
     */
    fun onPress(key: Char, nowMs: Long): Result {
        presses.addLast(nowMs)
        sequence.append(key)

        // Keep the buffer long enough for whichever gesture needs the wider window.
        val keepMs = maxOf(windowMs, EMERGENCY_WINDOW_MS)
        while (presses.isNotEmpty() && nowMs - presses.first() > keepMs) {
            presses.removeFirst()
            sequence.deleteCharAt(0)
        }

        if (isEmergency(nowMs)) {
            reset()
            return Result.EMERGENCY
        }

        if (matchesPattern()) {
            reset()
            return Result.PATTERN
        }

        // Never hold more presses than the longest gesture we look for.
        val limit = maxOf(pattern.length, EMERGENCY_PRESS_COUNT) - 1
        while (sequence.length > limit) {
            sequence.deleteCharAt(0)
            presses.removeFirst()
        }

        return Result.NONE
    }

    /** Forgets everything seen so far, for example when the lock is released. */
    fun reset() {
        presses.clear()
        sequence.setLength(0)
    }

    private fun matchesPattern(): Boolean {
        val length = pattern.length
        if (length < MIN_PATTERN_LENGTH || sequence.length < length) return false
        if (sequence.substring(sequence.length - length) != pattern) return false
        val first = presses.elementAt(presses.size - length)
        return presses.last() - first <= windowMs
    }

    private fun isEmergency(nowMs: Long): Boolean {
        if (sequence.length < EMERGENCY_PRESS_COUNT) return false
        if (sequence.substring(sequence.length - EMERGENCY_PRESS_COUNT) != EMERGENCY_PATTERN) return false
        val first = presses.elementAt(presses.size - EMERGENCY_PRESS_COUNT)
        return nowMs - first <= EMERGENCY_WINDOW_MS
    }

    enum class Result {
        /** Nothing recognised yet. */
        NONE,

        /** The configured pattern was completed. */
        PATTERN,

        /** The emergency gesture was completed. */
        EMERGENCY
    }

    companion object {
        const val KEY_UP = 'U'
        const val KEY_DOWN = 'D'

        /** Volume Up, Volume Down, Volume Up, Volume Down. */
        const val DEFAULT_PATTERN = "UDUD"

        /** The whole sequence must fit in three seconds. */
        const val DEFAULT_WINDOW_MS = 3000L

        const val MIN_PATTERN_LENGTH = 2
        const val MAX_PATTERN_LENGTH = 6
        const val MIN_WINDOW_MS = 500L
        const val MAX_WINDOW_MS = 8000L

        /** Five Volume Up presses inside three seconds always unlock. */
        const val EMERGENCY_PRESS_COUNT = 5
        const val EMERGENCY_WINDOW_MS = 3000L
        private const val EMERGENCY_PATTERN = "UUUUU"
    }
}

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

import android.content.Intent
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.CompoundButton
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.babytouchlock.databinding.ActivityMainBinding
import com.babytouchlock.databinding.DialogPinInputBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * Main Activity providing the configuration dashboard, accessibility permission setup,
 * Quick Settings tile shortcut helper, unlock gesture settings, and lock testing.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupGestureSettings()
        setupPinSwitch()
        setupButtons()
        setupBackgroundSettings()
        checkPermissionsUI()
        // Watchdog plus the quiet foreground service: both survive reboots and task killers.
        RelockJobService.schedule(this)
        LockKeepAliveService.start(this)
    }

    override fun onResume() {
        super.onResume()
        checkPermissionsUI()
        updateGestureUI()
        updateBatteryUI()
        updateSavedLockUI()
    }

    // ---------------------------------------------------------------- unlock gesture

    private fun setupGestureSettings() {
        updateGestureUI()

        binding.btnEditPattern.setOnClickListener {
            showPatternDialog()
        }

        binding.btnWindowMinus.setOnClickListener {
            changeWindow(-WINDOW_STEP_MS)
        }

        binding.btnWindowPlus.setOnClickListener {
            changeWindow(WINDOW_STEP_MS)
        }
    }

    private fun updateGestureUI() {
        binding.tvUnlockPattern.text = describePattern(PreferencesManager.getUnlockPattern(this))
        binding.tvUnlockWindow.text =
            getString(R.string.unlock_window_value, PreferencesManager.getUnlockWindowMs(this).toInt())

        val windowMs = PreferencesManager.getUnlockWindowMs(this)
        binding.btnWindowMinus.isEnabled = windowMs > VolumeGestureDetector.MIN_WINDOW_MS
        binding.btnWindowPlus.isEnabled = windowMs < VolumeGestureDetector.MAX_WINDOW_MS
    }

    private fun describePattern(pattern: String): String {
        return pattern.map {
            getString(if (it == VolumeGestureDetector.KEY_UP) R.string.key_up_short else R.string.key_down_short)
        }.joinToString(", ")
    }

    private fun changeWindow(deltaMs: Long) {
        val updated = (PreferencesManager.getUnlockWindowMs(this) + deltaMs).coerceIn(
            VolumeGestureDetector.MIN_WINDOW_MS,
            VolumeGestureDetector.MAX_WINDOW_MS
        )
        PreferencesManager.setUnlockWindowMs(this, updated)
        updateGestureUI()
    }

    /**
     * Lets the user record a new volume-key sequence: every tap on "Volume Up" or
     * "Volume Down" appends one press to the sequence shown above the buttons.
     */
    private fun showPatternDialog() {
        val sequence = StringBuilder(PreferencesManager.getUnlockPattern(this))

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(4))
        }

        val hint = TextView(this).apply {
            text = getString(
                R.string.pattern_dialog_hint,
                VolumeGestureDetector.MIN_PATTERN_LENGTH,
                VolumeGestureDetector.MAX_PATTERN_LENGTH
            )
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
        }

        val preview = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.text_primary))
            setPadding(0, dp(12), 0, dp(12))
        }

        val keysRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }

        val btnUp = Button(this).apply {
            text = getString(R.string.pattern_key_up)
            setOnClickListener {
                appendPress(sequence, VolumeGestureDetector.KEY_UP)
                renderPreview(preview, sequence)
            }
        }
        val btnDown = Button(this).apply {
            text = getString(R.string.pattern_key_down)
            setOnClickListener {
                appendPress(sequence, VolumeGestureDetector.KEY_DOWN)
                renderPreview(preview, sequence)
            }
        }
        val btnClear = Button(this).apply {
            text = getString(R.string.pattern_clear)
            setOnClickListener {
                sequence.setLength(0)
                renderPreview(preview, sequence)
            }
        }

        keysRow.addView(btnUp, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        keysRow.addView(btnDown, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        keysRow.addView(btnClear, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        container.addView(hint)
        container.addView(preview)
        container.addView(keysRow)
        renderPreview(preview, sequence)

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.pattern_dialog_title)
            .setView(container)
            .setPositiveButton(R.string.pattern_save, null)
            .setNegativeButton(R.string.dialog_consent_cancel, null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (sequence.length < VolumeGestureDetector.MIN_PATTERN_LENGTH) {
                    Toast.makeText(
                        this,
                        getString(R.string.pattern_too_short, VolumeGestureDetector.MIN_PATTERN_LENGTH),
                        Toast.LENGTH_SHORT
                    ).show()
                    return@setOnClickListener
                }
                PreferencesManager.setUnlockPattern(this, sequence.toString())
                updateGestureUI()
                Toast.makeText(this, R.string.pattern_saved, Toast.LENGTH_SHORT).show()
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    private fun appendPress(sequence: StringBuilder, key: Char) {
        if (sequence.length >= VolumeGestureDetector.MAX_PATTERN_LENGTH) return
        sequence.append(key)
    }

    private fun renderPreview(preview: TextView, sequence: StringBuilder) {
        preview.text = if (sequence.isEmpty()) {
            getString(R.string.pattern_preview_empty)
        } else {
            describePattern(sequence.toString())
        }
    }

    private fun dp(value: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value.toFloat(),
        resources.displayMetrics
    ).toInt()

    // ---------------------------------------------------------------------- PIN

    private val pinSwitchListener = CompoundButton.OnCheckedChangeListener { _, isChecked ->
        // Revert the visual state until the dialog flow confirms the change
        setPinSwitchChecked(!isChecked)
        if (isChecked) {
            showSetPinDialog(isChange = false)
        } else {
            showVerifyPinDialog {
                PreferencesManager.clearPin(this)
                updatePinUI()
                showSettingToast(R.string.pin_switch_label, false)
            }
        }
    }

    private fun setupPinSwitch() {
        updatePinUI()
        binding.switchRequirePin.setOnCheckedChangeListener(pinSwitchListener)
        binding.tvChangePin.setOnClickListener {
            showVerifyPinDialog { showSetPinDialog(isChange = true) }
        }
    }

    private fun setPinSwitchChecked(checked: Boolean) {
        binding.switchRequirePin.setOnCheckedChangeListener(null)
        binding.switchRequirePin.isChecked = checked
        binding.switchRequirePin.setOnCheckedChangeListener(pinSwitchListener)
    }

    private fun updatePinUI() {
        val enabled = PreferencesManager.isPinEnabled(this)
        setPinSwitchChecked(enabled)
        binding.tvChangePin.visibility = if (enabled) View.VISIBLE else View.GONE
    }

    private fun showSettingToast(labelRes: Int, isOn: Boolean) {
        val state = getString(if (isOn) R.string.state_on else R.string.state_off)
        val msg = getString(R.string.setting_state_format, getString(labelRes), state)
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    /**
     * Prompts for a new PIN (entered twice) and stores it on success.
     */
    private fun showSetPinDialog(isChange: Boolean) {
        val dialogBinding = DialogPinInputBinding.inflate(layoutInflater)
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(if (isChange) R.string.pin_change_dialog_title else R.string.pin_set_dialog_title)
            .setMessage(getString(R.string.pin_set_dialog_message, PreferencesManager.PIN_MIN_LENGTH, PreferencesManager.PIN_MAX_LENGTH))
            .setView(dialogBinding.root)
            .setPositiveButton(R.string.pin_save, null)
            .setNegativeButton(R.string.dialog_consent_cancel, null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val pin = dialogBinding.etPin.text?.toString().orEmpty()
                val confirm = dialogBinding.etPinConfirm.text?.toString().orEmpty()
                dialogBinding.tilPin.error = null
                dialogBinding.tilPinConfirm.error = null

                when {
                    pin.length !in PreferencesManager.PIN_MIN_LENGTH..PreferencesManager.PIN_MAX_LENGTH ||
                            !pin.all { it in '0'..'9' } -> {
                        dialogBinding.tilPin.error = getString(
                            R.string.pin_error_length,
                            PreferencesManager.PIN_MIN_LENGTH,
                            PreferencesManager.PIN_MAX_LENGTH
                        )
                    }
                    pin != confirm -> {
                        dialogBinding.tilPinConfirm.error = getString(R.string.pin_error_mismatch)
                    }
                    else -> {
                        PreferencesManager.setPin(this, pin)
                        updatePinUI()
                        if (isChange) {
                            Toast.makeText(this, R.string.pin_changed_toast, Toast.LENGTH_SHORT).show()
                        } else {
                            showSettingToast(R.string.pin_switch_label, true)
                        }
                        dialog.dismiss()
                    }
                }
            }
        }
        dialog.show()
        dialogBinding.etPin.requestFocus()
    }

    /**
     * Asks for the current PIN before allowing it to be disabled or changed.
     */
    private fun showVerifyPinDialog(onVerified: () -> Unit) {
        val dialogBinding = DialogPinInputBinding.inflate(layoutInflater)
        dialogBinding.tilPinConfirm.visibility = View.GONE
        dialogBinding.tilPin.hint = getString(R.string.pin_current_hint)

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.pin_verify_dialog_title)
            .setView(dialogBinding.root)
            .setPositiveButton(R.string.pin_confirm, null)
            .setNegativeButton(R.string.dialog_consent_cancel, null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val pin = dialogBinding.etPin.text?.toString().orEmpty()
                if (PreferencesManager.verifyPin(this, pin)) {
                    dialog.dismiss()
                    onVerified()
                } else {
                    dialogBinding.tilPin.error = getString(R.string.pin_wrong)
                    dialogBinding.etPin.text = null
                }
            }
        }
        dialog.show()
        dialogBinding.etPin.requestFocus()
    }

    // ----------------------------------------------------------------- background

    /**
     * Battery optimisation exemption.
     *
     * Doze and the OEM task killers are what actually stop an accessibility service in the
     * background, and an exemption is the only lever an app has without showing a
     * foreground-service notification. The prompt is a system dialog, so nothing is ever
     * drawn over the locked screen.
     */
    private fun setupBackgroundSettings() {
        updateBatteryUI()
        binding.btnBatteryAllow.setOnClickListener {
            if (isIgnoringBatteryOptimizations()) {
                updateBatteryUI()
                return@setOnClickListener
            }
            requestBatteryExemption()
        }
    }

    private fun isIgnoringBatteryOptimizations(): Boolean {
        val powerManager = getSystemService(PowerManager::class.java) ?: return false
        return powerManager.isIgnoringBatteryOptimizations(packageName)
    }

    private fun requestBatteryExemption() {
        try {
            startActivity(
                Intent(
                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:$packageName")
                )
            )
            return
        } catch (_: Exception) {
            // Some ROMs refuse the direct request; fall back to the battery optimisation list.
        }
        try {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        } catch (_: Exception) {
            Toast.makeText(this, R.string.battery_opt_unavailable, Toast.LENGTH_LONG).show()
        }
    }

    private fun updateBatteryUI() {
        val exempt = isIgnoringBatteryOptimizations()
        binding.tvBatteryDesc.setText(
            if (exempt) R.string.battery_opt_allowed_desc else R.string.battery_opt_desc
        )
        binding.btnBatteryAllow.setText(
            if (exempt) R.string.battery_opt_allowed else R.string.battery_opt_allow
        )
        binding.btnBatteryAllow.isEnabled = !exempt
        binding.btnBatteryAllow.alpha = if (exempt) 0.6f else 1.0f
    }

    /**
     * Escape hatch for the saved state.
     *
     * If a lock is saved but the service is not running, the phone is not actually locked
     * (nothing is drawing the barrier), so the saved state can be cleared here without any
     * gesture. Hidden whenever the service is active, because then the lock is real.
     */
    private fun updateSavedLockUI() {
        val serviceInactive = BabyTouchLockAccessibilityService.instance == null
        val show = serviceInactive && PreferencesManager.isLocked(this)
        binding.tvClearSavedLock.visibility = if (show) View.VISIBLE else View.GONE
    }

    // -------------------------------------------------------------------- actions

    private fun setupButtons() {
        // Prominent Disclosure before navigating to system accessibility settings
        binding.btnGrantAccessibility.setOnClickListener {
            showAccessibilityConsentDialog()
        }

        binding.tvPrivacyInfo.setOnClickListener {
            showPrivacyDisclosureDialog()
        }

        binding.btnAddQsTile.setOnClickListener {
            if (PreferencesManager.isTileAdded(this)) {
                Toast.makeText(this, R.string.tile_already_present, Toast.LENGTH_SHORT).show()
                updateTileButtonUI()
                return@setOnClickListener
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val statusBarManager = getSystemService(android.app.StatusBarManager::class.java)
                val componentName = android.content.ComponentName(this, BabyTouchLockTileService::class.java)
                val icon = android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_baby_touch_lock)
                statusBarManager?.requestAddTileService(
                    componentName,
                    getString(R.string.tile_label),
                    icon,
                    mainExecutor
                ) { result ->
                    when (result) {
                        android.app.StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED -> {
                            PreferencesManager.setTileAdded(this, true)
                            updateTileButtonUI()
                            Toast.makeText(this, R.string.tile_added_success, Toast.LENGTH_SHORT).show()
                        }
                        android.app.StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> {
                            PreferencesManager.setTileAdded(this, true)
                            updateTileButtonUI()
                            Toast.makeText(this, R.string.tile_already_present, Toast.LENGTH_SHORT).show()
                        }
                        android.app.StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED -> {
                            // User cancelled the prompt
                        }
                    }
                }
            } else {
                // Show step-by-step manual guide dialog for Android 12 and below
                showManualAddGuideDialog()
            }
        }

        binding.tvClearSavedLock.setOnClickListener {
            PreferencesManager.setLocked(this, false)
            updateSavedLockUI()
            Toast.makeText(this, R.string.saved_lock_cleared, Toast.LENGTH_SHORT).show()
        }

        binding.btnTestLock.setOnClickListener {
            val service = BabyTouchLockAccessibilityService.instance
            if (service == null) {
                Toast.makeText(this, R.string.accessibility_needed_toast, Toast.LENGTH_LONG).show()
                showAccessibilityConsentDialog()
                return@setOnClickListener
            }

            service.lock()
            moveTaskToBack(true)
        }
    }

    /**
     * Prominent Disclosure Dialog compliant with Google Play Store & F-Droid policies:
     * - Discloses required permissions and privacy guarantees prior to activation.
     * - Requests explicit user consent before opening Android Accessibility Settings.
     */
    private fun showAccessibilityConsentDialog() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.disclosure_dialog_title)
            .setIcon(R.drawable.ic_status_shield)
            .setMessage(R.string.disclosure_dialog_text)
            .setPositiveButton(R.string.dialog_consent_agree) { dialog, _ ->
                dialog.dismiss()
                val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                startActivity(intent)
            }
            .setNegativeButton(R.string.dialog_consent_cancel) { dialog, _ ->
                dialog.dismiss()
            }
            .show()
    }

    private fun showPrivacyDisclosureDialog() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.disclosure_dialog_title)
            .setIcon(R.drawable.ic_status_shield)
            .setMessage(R.string.disclosure_dialog_text)
            .setPositiveButton(R.string.dialog_ok) { dialog, _ ->
                dialog.dismiss()
            }
            .show()
    }

    private fun showManualAddGuideDialog() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.manual_add_dialog_title)
            .setIcon(R.drawable.ic_baby_touch_lock)
            .setMessage(R.string.manual_add_dialog_message)
            .setPositiveButton(R.string.dialog_ok) { dialog, _ ->
                dialog.dismiss()
            }
            .show()
    }

    private fun checkPermissionsUI() {
        val isAccessibilityActive = BabyTouchLockAccessibilityService.instance != null
        if (isAccessibilityActive) {
            binding.cardStatus.setCardBackgroundColor(ContextCompat.getColor(this, R.color.status_ok_container))
            binding.cardStatus.strokeColor = ContextCompat.getColor(this, R.color.status_ok_stroke)
            binding.ivStatusIcon.setImageResource(R.drawable.ic_status_shield)
            binding.ivStatusIcon.imageTintList = ColorStateList.valueOf(ContextCompat.getColor(this, R.color.status_ok))
            binding.tvStatusTitle.setText(R.string.status_active_title)
            binding.tvStatusTitle.setTextColor(ContextCompat.getColor(this, R.color.status_ok_text))
            binding.tvStatusDesc.setText(R.string.status_active_desc)
            binding.tvStatusDesc.setTextColor(ContextCompat.getColor(this, R.color.status_ok_text))
            binding.btnGrantAccessibility.visibility = View.GONE
        } else {
            binding.cardStatus.setCardBackgroundColor(ContextCompat.getColor(this, R.color.status_warning_container))
            binding.cardStatus.strokeColor = ContextCompat.getColor(this, R.color.status_warning_stroke)
            binding.ivStatusIcon.setImageResource(R.drawable.ic_status_warning)
            binding.ivStatusIcon.imageTintList = ColorStateList.valueOf(ContextCompat.getColor(this, R.color.status_warning))
            binding.tvStatusTitle.setText(R.string.status_inactive_title)
            binding.tvStatusTitle.setTextColor(ContextCompat.getColor(this, R.color.status_warning_text))
            binding.tvStatusDesc.setText(R.string.status_inactive_desc)
            binding.tvStatusDesc.setTextColor(ContextCompat.getColor(this, R.color.status_warning_text))
            binding.btnGrantAccessibility.visibility = View.VISIBLE
            binding.btnGrantAccessibility.text = getString(R.string.grant_permission)
            binding.btnGrantAccessibility.isEnabled = true
        }

        updateTileButtonUI()
    }

    private fun updateTileButtonUI() {
        val isAdded = PreferencesManager.isTileAdded(this)
        if (isAdded) {
            binding.btnAddQsTile.text = getString(R.string.btn_tile_added)
            binding.btnAddQsTile.isEnabled = false
            binding.btnAddQsTile.alpha = 0.6f
        } else {
            binding.btnAddQsTile.text = getString(R.string.btn_add_tile)
            binding.btnAddQsTile.isEnabled = true
            binding.btnAddQsTile.alpha = 1.0f
        }
    }

    companion object {
        private const val WINDOW_STEP_MS = 500L
    }
}

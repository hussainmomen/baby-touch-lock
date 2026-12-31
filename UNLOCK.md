# Stealth touch lock: what this fork changes

Fork of [Baby Touch Lock](https://github.com/dmici/baby-touch-lock) (GPL-3.0-or-later), rebuilt as an
invisible touch lock for a keypad phone (Digit Z1 4G class, Android 8/9, armeabi-v7a, 1 GB RAM).

The app name, launcher label, Settings label and Quick Settings tile are all **Utilities**.

## Unlock

Default pattern: **Volume Up, Volume Down, Volume Up, Volume Down**, all inside **3 seconds**.
Both the sequence (2-6 presses) and the window (500-8000 ms) are editable in the app.

Emergency, always works and skips the PIN: **press Volume Up 5 times quickly** (within 3 seconds).

If a PIN is set, the PIN pad appears after the pattern. The emergency gesture still unlocks.

The physical keypad, D-pad, OK, call and end keys keep working the whole time. Only touch is blocked.
That is also the last-resort escape: open Settings with the D-pad and turn the service off.

## Survives a restart

The lock state is saved on disk (`pref_locked`), so the lock is not tied to the process that drew it.

- Locking writes the state; unlocking through the pattern, the emergency gesture or the PIN clears it.
- `BabyTouchLockBootReceiver` listens for `BOOT_COMPLETED`, the vendor quick-boot actions
  (`QUICKBOOT_POWERON`, HTC variant) and `MY_PACKAGE_REPLACED`, and re-asserts the saved state.
  It also re-applies the lock immediately when the service is already connected.
- The accessibility service itself re-applies the saved state in `onServiceConnected`, so a service
  restart in the middle of the day puts the lock back too.
- If the system tears the service down, the saved state is deliberately **kept**: only a real unlock
  clears it. That is what makes the lock come back instead of quietly disappearing.

The overlay can only be drawn by the accessibility service, and only the system can bind it. So after a
reboot the lock returns as soon as Android re-binds the service, which it does on its own for an enabled
accessibility service. On ROMs with an autostart manager (Xiaomi, Huawei, Oppo, Vivo) allow "Autostart"
for **Utilities**, otherwise the ROM can delay or block that rebind.

Battery optimisation exemption: the app asks for it with `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` and the
**Allow** button in the BACKGROUND section. Without it Doze and OEM task killers can stop the service
while the screen is off. There is still no foreground-service notification anywhere in the app.

## Before the first unlock

Android does not let any normal app draw anything before the user unlocks the device: only
direct-boot-aware components run at all, only device-encrypted storage is readable, the system does
not bind accessibility services, and no app window can appear above the keyguard. So the lock cannot
be drawn on the lockscreen, before the device PIN. That needs root or a system/device-owner app.
The keyguard is itself a full touch barrier, so the phone is already touch-dead while it is showing.

What 1.3.1 does instead, to make the gap after the unlock as short as possible:

- The boot receiver is direct-boot aware, so the retry chain starts at `LOCKED_BOOT_COMPLETED`,
  before the device is unlocked.
- The saved state is mirrored into device-encrypted storage, so it is readable before unlock.
- `ACTION_USER_UNLOCKED`, `ACTION_USER_PRESENT` and `ACTION_SCREEN_ON` are received at runtime and
  re-apply the lock the moment the device is unlocked.
- The accessibility service now requests window-state events, so the system keeps it bound instead
  of dropping it, and re-binds it when the launcher window appears after the unlock. That is what
  makes `onServiceConnected` fire early instead of on the next app launch.
- A chain of alarms runs for the first 15 minutes after boot, and a persisted JobScheduler job
  re-checks every 15 minutes for as long as the lock is saved.
- A refused overlay attach is retried instead of leaving the app thinking it is locked.

## The one visible thing

1.4.0 adds a foreground service, because it is the only way an app can keep running in the
background without being stopped minutes after the screen goes off. Android requires it to show a
notification, so there is now exactly one line in the notification shade:

- channel "Running", importance MIN (collapsed at the bottom of the shade), no sound, no vibration,
  no badge, and hidden from the lockscreen
- title "Utilities", text "Running"
- ongoing: it cannot be swiped away, and swiping the app out of recents does not stop it

Nothing is drawn over the screen: no overlay, no hint, no dim, no toast. The lock itself is still
the same invisible accessibility barrier.

## If you get stuck

In order, cheapest first:

1. Emergency gesture: **Volume Up 5 times quickly**. Always unlocks, even with a PIN set.
2. Keypad: open Settings with the D-pad and turn the **Utilities** accessibility service off. The
   overlay disappears at once. The saved state stays locked, so unlocking properly is still step 1
   before you turn the service back on, or it will re-lock.
3. Clear the saved state: with the service off, open **Utilities** and tap the "A saved lock is
   waiting for the service" line on the status card. That clears `pref_locked` without a gesture.
4. Last resort: Settings > Apps > **Utilities** > Storage > **Clear data**. Removes the saved state
   and the PIN.

## What changed against upstream

- **Invisible.** The floating unlock handle, the slide-up hint, the dim, the unlock toast, the
  volume-block switch, the power-wake switch and the system-bar hiding are all gone. The lock is a
  single fully transparent, non-focusable full-screen accessibility overlay. Nothing on screen changes.
- **Volume-key unlock** replaces the on-screen slider: `VolumeGestureDetector` matches the tail of
  recent volume presses, so a stray press before the pattern does not block it.
- **Emergency gesture** of five Volume Up presses, independent of the configured pattern.
- **No key consumption.** `onKeyEvent` observes volume keys and returns `super` for everything else,
  so nothing is consumed: volume keeps working normally, and keypad/D-pad/OK/call/end reach the app
  underneath untouched. The overlay is `FLAG_NOT_FOCUSABLE`, so it never takes input focus.
- **No foreground notification.** This is an AccessibilityService, not a foreground service, so there
  is no notification at all.
- **Lock survives process death and reboot.** The lock state is persisted, a boot receiver re-applies it
  after `BOOT_COMPLETED` / quick-boot / in-place update, and `onServiceConnected` re-applies it whenever
  the service comes back. Battery optimisation exemption is offered with one tap in the app.
- **Light.** One transparent surface, no dim, no animations, no redraw loop, 40 ms haptic on unlock
  only, no native libraries (no ABI payload).
- Localisations dropped: the old translations still described the slider, so the app is English-only.

## Version

1.3.0 (versionCode 6). Installs straight over 1.2.0 (versionCode 5): same application id, same signing key.

## Build

`.github/workflows/android-release.yml` builds a signed release APK on every push to `main` and
attaches it to the fixed release tag `apk-latest`, so the download link stays stable:

https://github.com/hussainmomen/baby-touch-lock/releases/download/apk-latest/app-release.apk

Signing uses a keystore kept in the repository secrets (`KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`,
`KEY_ALIAS`, `KEY_PASSWORD`), so every build installs over the previous one. The workflow verifies the
signature with `apksigner` and fails if the APK contains any native `.so`.

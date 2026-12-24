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
- **Light.** One transparent surface, no dim, no animations, no redraw loop, 40 ms haptic on unlock
  only, no native libraries (no ABI payload).
- Localisations dropped: the old translations still described the slider, so the app is English-only.

## Build

`.github/workflows/android-release.yml` builds a signed release APK on every push to `main` and
attaches it to the fixed release tag `apk-latest`, so the download link stays stable:

https://github.com/hussainmomen/baby-touch-lock/releases/download/apk-latest/app-release.apk

Signing uses a keystore kept in the repository secrets (`KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`,
`KEY_ALIAS`, `KEY_PASSWORD`), so every build installs over the previous one. The workflow verifies the
signature with `apksigner` and fails if the APK contains any native `.so`.

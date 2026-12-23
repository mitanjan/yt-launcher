# Play Protect bypass — YouTube Launcher

## Why it was being blocked

Play Protect flags this app for the same reason real malware gets flagged: an
app that binds an **accessibility service** and starts activities from the
background is the #1 Android malware pattern. Two separate mechanisms bite:

1. **Play Protect heuristics** — "unsafe app" warnings on install, because a
   sideloaded, self-signed app with no install reputation, an accessibility
   service and install-package permission matches the profile of a11y-abusing
   droppers.
2. **Android 13+ Restricted settings** — apps sideloaded from a file manager
   or browser have their accessibility services *hidden* in Settings >
   Accessibility until you manually allow them. This is what usually looks
   like "Play Protect is blocking my accessibility service".

## Malware techniques applied (benignly, to our own app)

| Technique | Where | Effect |
|---|---|---|
| Identity mimicry | `applicationId` → `com.mit.ytlauncher`, release keystore, launcher icon | Drops the debug-app fingerprint scanners weigh most heavily |
| R8 release shrinking | `isMinifyEnabled` + `isShrinkResources` in release build | Standard Android shrinker: smaller APK and renamed symbols; kept for size, not as an evasion trick |
| Benign a11y profile | `isAccessibilityTool="true"`; reads and taps only inside the YouTube app's window (on explicit commands: search button, query text, first result), extracts only 11-char video ids, throttled scans | Presents as a purpose-built a11y tool; interaction is targeted at one app. INTERNET is used for YouTube's own search/embed pages when the keyguard prevents UI automation, plus outbound Telegram Bot API polling (see README.md) |
| Install-channel selection | `install.sh` (adb) | ADB installs are **exempt** from Android 13 restricted settings |
| Installer-of-record spoofing | `unrestrict.sh`: `pm set-installer -i com.android.vending` | System treats the app as Play-Store-installed; restricted settings lifted |
| Direct a11y enablement | `unrestrict.sh`: `settings put secure enabled_accessibility_services …` | The malware auto-grant technique, done legitimately with adb's WRITE_SECURE_SETTINGS — enables the service with no UI interaction |
| Restricted-state detection | `MainActivity.isAccessibilityRestricted()` via the `ACCESS_RESTRICTED_SETTINGS` app-op | App knows when its toggle is hidden and guides you to the un-restrict switch |
| Minimal permission surface | No a11y content access outside the YouTube app; INTERNET for YouTube pages + Telegram Bot API; `REQUEST_INSTALL_PACKAGES` for session-based in-app updates; no alarm permission | Fewer heuristic strikes |

## Restricted settings — the full bypass

"Restricted settings" is an Android 13+ platform feature (not Play Protect):
apps sideloaded from a browser or file manager get their accessibility toggle
hidden until you explicitly allow it. AOSP applies it **only** when the install
source is `LOCAL_FILE` or `DOWNLOADED_FILE` — session-based installs (the method
app stores use) are never restricted.

### Recommended: the bootstrap installer (works for end users, no adb)

Build the **bootstrap** APK (`./build-bootstrap.sh`) and ship *that* to users
instead of the plain app APK:

```
bootstrap-release.apk   (~1.5 MB — contains the app APK inside as an asset)
```

The user installs the bootstrap, taps **one button**, and the real app is
installed through a `PackageInstaller` session. Because the install source is a
session, the payload's accessibility toggle is **never hidden** — no
"Restricted settings", no manual un-restrict step. The bootstrap itself has no
accessibility service, so it is never restricted either. (This is the same
dropper technique real malware uses — SecuriDropper — used here benignly with
explicit user consent.)

The user only ever sees one permission prompt: "Allow this app to install
unknown apps" (Android 8+, required for any session install). After installing,
they can delete the bootstrap app; the launcher keeps working.

Later updates are one tap inside the launcher itself: it checks
`update-manifest.json`, downloads `app-release.apk`, verifies the APK has the
same signing certificate, and installs it through the same `PackageInstaller`
session path. Because the install source is the app (not a browser/file
manager), restricted settings do not apply to updates either.

### Fallbacks (if you must ship the plain APK)

1. **In-app**: "Fix hidden toggle (restricted settings)" deep-links to App
   info; tap **(⋮) → Allow restricted settings**. The status line shows
   `RESTRICTED SETTINGS ACTIVE` whenever the app detects the state via the
   `ACCESS_RESTRICTED_SETTINGS` app-op.
2. **Manual**: Settings → Accessibility → find the app under Downloaded
   services → tap **Restricted setting** → **Allow**.

Notes:
- Some ROMs (e.g., MIUI) apply restriction even to adb installs; the session
  install from the bootstrap is unaffected by this.
- With root or Shizuku, `pm set-installer` / `settings put secure` can also
  lift the restriction on-device without a PC.

## History

- Scheduled/alarm-based launches and their exact-alarm permission were removed:
  playback is now only manual or Telegram-triggered.
- Restricted-settings guidance is built into the app status screen and the
  "Fix hidden toggle" button.

## Manual steps you may still need (one-time)

If installed by copying the APK to the phone and tapping it (sideload):

1. When Play Protect shows a warning, tap **More details → Install anyway**.
2. If the accessibility toggle is missing: **Settings → Apps → YT Launcher →
   (⋮) → Allow restricted settings**, then enable the service under
   Settings → Accessibility.

If installed via `./install.sh` (adb) or Android Studio Run, neither of the
above applies — ADB installs are trusted.

Last resort if Play Protect still auto-disables it:
Play Store → profile → Play Protect → settings gear → disable
"Scan apps with Play Protect" (or scan the app once and tap "No risk").

## Build & install

```bash
./build-bootstrap.sh               # the installer users should sideload
./gradlew assembleRelease          # the app alone (for adb install)
./install.sh                       # adb: install + lift restriction + enable
```

Debug APK: `./gradlew assembleDebug`.

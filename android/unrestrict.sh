#!/usr/bin/env bash
# ---------------------------------------------------------------------------
# Bypasses Android 13+ "restricted settings" for this app, over adb.
#
# Technique 1 — installer-of-record spoofing:
#   The restriction keys off the app's *installer of record*. Pretending the
#   Play Store installed it makes the system treat it as a store install, and
#   restricted settings no longer apply.
#
# Technique 2 — direct enablement (the classic malware auto-grant, done
#   legitimately with adb's WRITE_SECURE_SETTINGS):
#   Writes the secure settings that the hidden toggle would have written, so
#   the service is enabled without ever touching the Settings UI.
#
# Both survive reboots and app updates. Run any time — idempotent.
# ---------------------------------------------------------------------------
set -uo pipefail
cd "$(dirname "$0")"

PKG="com.mit.ytlauncher"
SVC="$PKG/com.example.youtubelauncher.AutoPlayService"

# --- Technique 1: installer-of-record spoofing -----------------------------
if adb shell pm path com.android.vending >/dev/null 2>&1; then
    # Android 13+ syntax first, legacy positional syntax as fallback.
    if adb shell pm set-installer -i com.android.vending "$PKG" 2>/dev/null \
            || adb shell pm set-installer "$PKG" com.android.vending 2>/dev/null; then
        echo "[1/3] Installer of record set to Play Store (restriction lifted)"
    else
        echo "[1/3] set-installer failed — continuing with direct enablement"
    fi
else
    echo "[1/3] Play Store not present on device — skipping installer spoof"
fi

# --- Technique 2: enable the service directly ------------------------------
CUR="$(adb shell settings get secure enabled_accessibility_services | tr -d '\r')"
if [ -z "$CUR" ] || [ "$CUR" = "null" ]; then
    adb shell settings put secure enabled_accessibility_services "$SVC"
elif printf '%s' ":$CUR:" | grep -q ":$SVC:"; then
    echo "[2/3] Service already in the enabled list"
else
    adb shell settings put secure enabled_accessibility_services "$CUR:$SVC"
fi
adb shell settings put secure accessibility_enabled 1
echo "[2/3] Service enabled: $SVC"

# --- Show resulting state ---------------------------------------------------
echo "[3/3] Current enabled services:"
adb shell settings get secure enabled_accessibility_services | tr -d '\r'
echo "Done. If Settings > Accessibility still hides the toggle, the service is"
echo "nonetheless ENABLED (check the app status screen). Rebooting once also"
echo "makes the Settings UI catch up on some ROMs."

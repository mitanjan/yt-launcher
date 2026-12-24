#!/usr/bin/env bash
# Build and install one edition over adb:
#   ./install.sh admin   (default — command center)
#   ./install.sh fleet   (minimal fleet node)
set -euo pipefail
cd "$(dirname "$0")"

FLAVOR="${1:-admin}"
case "$FLAVOR" in
    admin|fleet) ;;
    *) echo "Usage: $0 [admin|fleet]" >&2; exit 2 ;;
esac

./build.sh
APK="app/build/outputs/apk/${FLAVOR}/release/app-${FLAVOR}-release.apk"
PKG="com.mit.ytlauncher"
[ "$FLAVOR" = "fleet" ] && PKG="com.mit.ytlauncher.fleet"

# -d <SERIAL> works with adb's standard device selector via ADB_SERIAL env.
ADB=(adb)
if [ -n "${ADB_SERIAL:-}" ]; then
    ADB=(adb -s "$ADB_SERIAL")
fi
"${ADB[@]}" install -r "$APK"

# Optional adb provisioning of the two runtime permissions normally granted
# through Settings by the user. Harmless if the device does not support appops.
"${ADB[@]}" shell appops set "$PKG" SYSTEM_ALERT_WINDOW allow || true
"${ADB[@]}" shell appops set "$PKG" REQUEST_INSTALL_PACKAGES allow || true
echo "Installed $PKG ($FLAVOR). Configure its Telegram bot in the app."

#!/usr/bin/env bash
# Build both signed release APKs:
#   admin — the command center (com.mit.ytlauncher)
#   fleet — minimal fleet node with no command center (com.mit.ytlauncher.fleet)
set -euo pipefail
cd "$(dirname "$0")"

JAVA_HOME="${JAVA_HOME:-/home/mit/.local/share/mise/installs/java/temurin-17}" \
  ./gradlew assembleRelease --console=plain -q

APK_ADMIN=app/build/outputs/apk/admin/release/app-admin-release.apk
APK_FLEET=app/build/outputs/apk/fleet/release/app-fleet-release.apk
ls -la "$APK_ADMIN" "$APK_FLEET"

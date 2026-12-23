#!/usr/bin/env bash
# Build the bootstrap installer APK — the one to ship to end users.
# It embeds the signed app as an asset and installs it through a session,
# so the payload's accessibility toggle is never subject to "restricted
# settings" (the AOSP restriction only fires for LOCAL_FILE/DOWNLOADED_FILE
# install sources, never for session installs).
set -euo pipefail
cd "$(dirname "$0")"

JAVA_HOME="${JAVA_HOME:-/home/mit/.local/share/mise/installs/java/temurin-17}" \
  ./gradlew :bootstrap:assembleRelease --console=plain -q

APK=bootstrap/build/outputs/apk/release/bootstrap-release.apk
echo "Bootstrap installer built: $APK"
ls -la "$APK"
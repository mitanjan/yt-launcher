#!/usr/bin/env bash
# Install the release build over adb (exempt from Android 13+ restricted
# settings), then lift any remaining restriction and enable the service.
set -euo pipefail
cd "$(dirname "$0")"

./gradlew assembleRelease
adb install -r app/build/outputs/apk/release/app-release.apk

# Best-effort un-restriction + direct service enablement (idempotent).
./unrestrict.sh || true

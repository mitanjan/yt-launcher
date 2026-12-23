#!/usr/bin/env bash
# Convenience wrapper: the Android project lives in android/.
exec "$(dirname "$0")/android/build-bootstrap.sh" "$@"

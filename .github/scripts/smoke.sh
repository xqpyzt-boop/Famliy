#!/usr/bin/env bash
# Checks on the running emulator that the builds people install open and stay open, then runs the
# end-to-end test on the e2e builds.
set -euo pipefail

for app in child parent; do
    package="com.famliy.$app"
    adb install -r "apps/$app/build/outputs/apk/debug/$app-debug.apk"
    adb logcat -b crash -c
    adb shell am start -W -n "$package/.MainActivity"
    sleep 8
    if adb logcat -b crash -d | grep -q "$package"; then
        adb logcat -b crash -d
        echo "::error::$package crashed"
        exit 1
    fi
    if ! adb shell pidof "$package" >/dev/null; then
        echo "::error::$package is not running"
        exit 1
    fi
    echo "$package opened"
done

python3 e2e/run.py

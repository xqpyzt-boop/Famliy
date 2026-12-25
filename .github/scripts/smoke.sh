#!/usr/bin/env bash
# Installs both apps on the running emulator and checks that each one opens and stays open.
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
    mkdir -p screenshots
    adb exec-out screencap -p > "screenshots/$app.png"
    echo "$package opened"
done

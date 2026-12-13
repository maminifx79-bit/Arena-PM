#!/usr/bin/env bash
set -euo pipefail
pkg=ir.avayekar.daily5
(cd delivery && sha256sum -c SHA256SUMS.txt)
adb install delivery/Avaye-Kar.apk
adb shell am start -S -W -n "$pkg/ir.avayekar.MainActivity" > "$RUNNER_TEMP/launch.txt"
grep -q 'Status: ok' "$RUNNER_TEMP/launch.txt"
grep 'TotalTime:' "$RUNNER_TEMP/launch.txt" | sed 's/^/::notice::/'
for attempt in 1 2 3 4; do
    adb shell uiautomator dump /sdcard/ui.xml >/dev/null || continue
    adb exec-out cat /sdcard/ui.xml > "$RUNNER_TEMP/window.xml"
    if grep -q 'یادداشت' "$RUNNER_TEMP/window.xml" && grep -q 'یادآورها' "$RUNNER_TEMP/window.xml" && grep -q 'امروز' "$RUNNER_TEMP/window.xml" && grep -q 'ثبت با صدا' "$RUNNER_TEMP/window.xml" && grep -q 'کار جدید' "$RUNNER_TEMP/window.xml"; then
        adb shell pidof "$pkg"
        echo '::notice::Persian dashboard and new task action visible on API 34'
        exit 0
    fi
done
echo '::error::Dashboard not visible after install'
exit 1

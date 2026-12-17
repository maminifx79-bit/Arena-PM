#!/usr/bin/env bash
set -euo pipefail
trap 'echo "::error::Offline setup failed at line $LINENO"' ERR
[[ "$(adb shell getprop ro.kernel.qemu)" == 1 ]]
adb shell svc wifi disable || { sleep 3; adb shell svc wifi disable; }
adb shell svc data disable || { sleep 3; adb shell svc data disable; }

if [[ "$(adb shell getprop ro.build.version.sdk)" -lt 30 ]]; then
    adb shell settings put global airplane_mode_on 1
    adb shell su 0 am broadcast -a android.intent.action.AIRPLANE_MODE --ez state true
else
    adb shell cmd connectivity airplane-mode enable
fi
[[ "$(adb shell settings get global airplane_mode_on)" == 1 ]]
echo '::notice::Airplane mode enabled before install; Wi-Fi and cellular disabled'

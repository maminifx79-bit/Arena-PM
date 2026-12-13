#!/usr/bin/env bash
set -euo pipefail
[[ "$(adb shell getprop ro.kernel.qemu)" == 1 ]]
adb shell svc wifi disable
adb shell svc data disable
adb shell settings put global airplane_mode_on 1
adb shell am broadcast -a android.intent.action.AIRPLANE_MODE --ez state true
[[ "$(adb shell settings get global airplane_mode_on)" == 1 ]]
echo '::notice::Airplane mode enabled before install; Wi-Fi and cellular disabled'

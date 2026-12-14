#!/usr/bin/env bash
# Use explicit handset geometry instead of the runner's generic AVD. This
# changes Monkey coordinates, not the event mix, seed, rate or crash policy.
set -euo pipefail
[[ $(adb shell getprop ro.kernel.qemu) == 1 ]]
case $(adb shell getprop ro.build.version.sdk) in
    30|35)
        adb shell wm size 720x1600
        adb shell wm density 320
        adb shell am wait-for-broadcast-idle
        adb shell wm size
        adb shell wm density
        ;;
esac

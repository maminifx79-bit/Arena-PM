#!/usr/bin/env bash
# Use explicit handset geometry instead of the runner's generic AVD. This
# changes Monkey coordinates, not the event mix, seed, rate or crash policy.
set -euo pipefail
[[ $(adb shell getprop ro.kernel.qemu) == 1 ]]
case $(adb shell getprop ro.build.version.sdk) in
    30)
        # Exercise Android 11 gesture navigation instead of legacy three-button
        # SystemUI (its Assistant constructor crashes on a background thread).
        adb shell cmd overlay enable-exclusive --category com.android.internal.systemui.navbar.gestural
        adb shell am wait-for-broadcast-idle
        adb shell cmd overlay list | grep -F '[x] com.android.internal.systemui.navbar.gestural'
        ;;
    35)
        adb shell wm size 720x1600
        adb shell wm density 320
        adb shell am wait-for-broadcast-idle
        adb shell wm size
        adb shell wm density
        ;;
esac

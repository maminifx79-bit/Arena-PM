#!/usr/bin/env bash
set -euo pipefail
# Only disposable test devices. Do not send random events to personal data.
[[ "$(adb shell getprop ro.kernel.qemu)" == 1 ]]
pkg=${1:-ir.projectmanager}
seed=${2:-2403}
count=${3:-5000}
[[ "$pkg" == ir.projectmanager || "$pkg" =~ ^ir\.projectmanager\.preview[0-9]+$ ]]
[[ "$seed" =~ ^[0-9]+$ && "$count" =~ ^[1-9][0-9]*$ ]]
logs=${RUNNER_TEMP:-/tmp}/monkey.txt
adb logcat -c
result=0
adb shell monkey -p "$pkg" -s "$seed" --throttle 15 -v "$count" > "$logs" 2>&1 || result=$?
if ((result != 0)) || ! grep -q "Events injected: $count" "$logs" || grep -Eq 'ANR in ir.projectmanager|CRASH: ir.projectmanager|NOT RESPONDING: ir.projectmanager|Monkey aborted' "$logs"; then
    echo "::error::Monkey failed (status $result, seed $seed)"
    tail -15 "$logs" | cut -c1-220 | sed 's/^/::notice::/'
    adb logcat -b events -d | grep -E 'am_anr|am_crash' | tail -6 | sed 's/^/::notice::/' || true
    adb logcat -d | grep -E 'ANR in |Reason: Input dispatching|FATAL EXCEPTION|am_crash|Fatal signal' | tail -8 | cut -c1-360 | sed 's/^/::notice::/' || true
    grep -E 'ANR in |CRASH: |NOT RESPONDING: |Monkey aborted|Events injected:|Exception|// Reason:' "$logs" | tail -12 | cut -c1-300 | sed 's/^/::notice::/' || true
    exit 1
fi
adb shell dumpsys meminfo "$pkg" > "${RUNNER_TEMP:-/tmp}/memory.txt"
echo "::notice::Monkey injected $count events into $pkg (seed $seed)"

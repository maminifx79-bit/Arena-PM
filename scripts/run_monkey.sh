#!/usr/bin/env bash
set -euo pipefail
logs=${RUNNER_TEMP:-/tmp}/monkey.txt
adb logcat -c
adb shell monkey -p ir.projectmanager -s 2403 --throttle 15 -v 5000 > "$logs" 2>&1
grep -q 'Events injected: 5000' "$logs"
if grep -Eq 'ANR in ir.projectmanager|CRASH: ir.projectmanager|NOT RESPONDING: ir.projectmanager|Monkey aborted' "$logs"; then
    echo '::error::Monkey detected a crash or ANR'
    exit 1
fi
adb shell dumpsys meminfo ir.projectmanager > "${RUNNER_TEMP:-/tmp}/memory.txt"

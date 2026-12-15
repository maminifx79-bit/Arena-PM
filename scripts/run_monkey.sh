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
# The complementary touch profile exercises taps, drags and pinches only;
# the mixed profile still includes keyboard, trackball, system and app switches.
args=()
if [[ "${4:-mixed}" == touch ]]; then
    args=(--pct-touch 55 --pct-motion 35 --pct-pinchzoom 10)
fi
adb shell monkey "${args[@]}" -p "$pkg" -s "$seed" --throttle 15 -v "$count" > "$logs" 2>&1 || result=$?
if ((result != 0)) || ! grep -q "Events injected: $count" "$logs" || grep -Eq 'ANR in ir.projectmanager|CRASH: ir.projectmanager|NOT RESPONDING: ir.projectmanager|Monkey aborted' "$logs"; then
    echo "::error::Monkey failed (status $result, seed $seed)"
    # Preserve the app exception and top stack frames before less specific diagnostics.
    adb logcat -b crash -d -v brief | grep -A 12 -F "Process: $pkg," | head -13 | tr '\n' ' ' | cut -c1-1800 | sed 's/^/::notice::App exception: /' || true
    adb shell dumpsys window lastanr | grep -E 'mCurrentFocus=|mFocusedApp=|AtchDlg:|mLastFocus=' | cut -c1-220 | head -10 | sed 's/^/::notice::/' || true
    adb shell dumpsys gfxinfo "$pkg" | grep -E 'DecorView|PopupLayout|Window: ' | head -12 | cut -c1-180 | sed 's/^/::notice::/' || true
    # Retain only the tested process main stack from this disposable emulator.
    adb shell dumpsys activity lastanr-traces > "$RUNNER_TEMP/lastanr.txt" || true
    adb shell "su 0 sh -c 'cat /data/anr/anr_*'" >> "$RUNNER_TEMP/lastanr.txt" 2>/dev/null || true
    python - "$RUNNER_TEMP/lastanr.txt" "$pkg" <<'PYTHON'
import sys, re, pathlib
traces=open(sys.argv[1],errors='replace').read()
for chunk in re.split('----- pid ',traces):
    if 'Cmd line: '+sys.argv[2] not in chunk: continue
    match=re.search(r'^"main" .*?(?=\n\n)',chunk,re.S|re.M)
    if match:
        with pathlib.Path(sys.argv[1]).with_name('pm-main.txt').open('a') as out:
            print(match.group(),file=out)
        print('::notice::Main stack: '+' '.join(match.group().split())[:3700])
PYTHON
    rm -f "$RUNNER_TEMP/lastanr.txt"
    grep -E 'ANR in |CRASH: |NOT RESPONDING: |Reason: |Events injected:|appears to have crashed' "$logs" | tail -8 | cut -c1-450 | sed 's/^/::notice::/' || true
    adb logcat -b events -d | grep -E 'am_anr|am_crash' | tail -6 | sed 's/^/::notice::/' || true
    adb logcat -d | grep -E 'ANR in |Reason: Input dispatching|FATAL EXCEPTION|am_crash|Fatal signal' | tail -8 | cut -c1-360 | sed 's/^/::notice::/' || true
    grep -A 25 -F "// CRASH: $pkg" "$logs" | head -26 | tr '\n' ' ' | cut -c1-1800 | sed 's/^/::notice::Monkey crash: /' || true
    grep -E 'ANR in |CRASH: |NOT RESPONDING: |Monkey aborted|Events injected:|Exception|// Reason:|// Short Msg:|// Long Msg:' "$logs" | tail -16 | cut -c1-300 | sed 's/^/::notice::/' || true
    exit 1
fi
adb shell dumpsys meminfo "$pkg" > "${RUNNER_TEMP:-/tmp}/memory.txt"
echo "::notice::Monkey injected $count events into $pkg (seed $seed)"

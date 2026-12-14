#!/usr/bin/env bash
set -euo pipefail
pkg=${PM_TEST_PACKAGE:-ir.projectmanager.preview2}
(cd delivery && sha256sum -c SHA256SUMS.txt)
python - <<'PYTHON'
import subprocess,time
start=time.monotonic_ns()
subprocess.run(['adb','install','delivery/Project-Manager.apk'],check=True)
print(f'::notice::adb install including transfer {round((time.monotonic_ns()-start)/1e6)} ms')
PYTHON
adb shell am start -S -W -n "$pkg/ir.projectmanager.MainActivity" > "$RUNNER_TEMP/launch.txt"
grep -q 'Status: ok' "$RUNNER_TEMP/launch.txt"
grep 'TotalTime:' "$RUNNER_TEMP/launch.txt" | sed 's/^/::notice::/'
# A 16 KiB emulator may finish am start before its accessibility tree is ready.
# Wait without relaunching, and never accept the previous dump on an idle timeout.
deadline=$((SECONDS + 40))
while ((SECONDS < deadline)); do
    adb shell uiautomator dump /sdcard/ui.xml | grep -qi 'dumped' || continue
    adb exec-out cat /sdcard/ui.xml > "$RUNNER_TEMP/window.xml"
    if grep -q 'Notes' "$RUNNER_TEMP/window.xml" && grep -q 'Reminders' "$RUNNER_TEMP/window.xml" && grep -q 'Today' "$RUNNER_TEMP/window.xml" && grep -q 'Voice capture' "$RUNNER_TEMP/window.xml" && grep -q 'New task' "$RUNNER_TEMP/window.xml"; then
        adb shell pidof "$pkg"
        echo '::notice::English dashboard and new task action visible'
        if [ "$(adb shell getprop ro.build.version.sdk)" -lt 33 ]; then
            scripts/profile_launch.sh "$pkg"
            exit 0
        fi
        perm=android.permission.POST_NOTIFICATIONS
        adb shell pm grant "$pkg" "$perm"
        adb shell pm revoke "$pkg" "$perm"
        adb shell dumpsys package "$pkg" > "$RUNNER_TEMP/perms.txt"
        grep -q "$perm: granted=false" "$RUNNER_TEMP/perms.txt"
        adb shell am start -W -n "$pkg/ir.projectmanager.MainActivity" > "$RUNNER_TEMP/denied.txt"
        grep -q "Status: ok" "$RUNNER_TEMP/denied.txt"
        adb shell pm grant "$pkg" "$perm"
        adb shell dumpsys package "$pkg" > "$RUNNER_TEMP/perms.txt"
        grep -q "$perm: granted=true" "$RUNNER_TEMP/perms.txt"
        echo "::notice::Notification permission revoked, app launched, permission restored"
        scripts/profile_launch.sh "$pkg"
        adb shell dumpsys meminfo "$pkg" > "$RUNNER_TEMP/rcmem.txt"
        grep "TOTAL PSS:" "$RUNNER_TEMP/rcmem.txt" | sed "s/^/::notice::/"
        exit 0
    fi
done
adb shell dumpsys window windows | grep -E 'mCurrentFocus|mFocusedApp' | head -2 | cut -c1-220 | sed 's/^/::notice::/' || true
adb logcat -b events -d | grep -F "$pkg" | grep -E 'am_anr|am_crash|am_proc_died' | tail -4 | cut -c1-220 | sed 's/^/::notice::/' || true
echo '::error::Dashboard not visible after install'
exit 1

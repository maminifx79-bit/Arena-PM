#!/usr/bin/env bash
set -euo pipefail
# Only for disposable CI emulators. Verify actual release files alongside each other.
[[ "$(adb shell getprop ro.kernel.qemu)" == 1 ]]
trap 'echo "::error::Installation matrix failed at line $LINENO"' ERR
apk=delivery/Project-Manager.apk
pkg=${PM_TEST_PACKAGE:-ir.projectmanager.preview2}
(cd delivery && sha256sum -c SHA256SUMS.txt)
api=$(adb shell getprop ro.build.version.sdk)
page=$(adb shell getconf PAGE_SIZE 2>/dev/null || echo unavailable)
echo "::notice::API $api, page size $page, ABI $(adb shell getprop ro.product.cpu.abilist)"
if [[ "$api" == 35 ]]; then test "$page" = 16384; fi
install() {
    local log
    if ! log=$(adb install "$@" 2>&1); then
        echo "::error::PackageInstaller: ${log//$'\n'/ }"
        return 1
    fi
    grep -q Success <<< "$log"
}
for file in rc-5.apk rc-6.apk rc-7.apk previous.apk pm1.apk pm2.apk pm3.apk pm4.apk pm5.apk pm6.apk pm8.apk pm9.apk; do
    install --no-streaming "$file"
done
install --no-streaming "$apk"
install -r "$apk"
for file in rc-5.apk rc-6.apk rc-7.apk previous.apk pm1.apk pm2.apk pm3.apk pm4.apk pm5.apk pm6.apk pm8.apk pm9.apk "$apk"; do
    installed=$(aapt dump badging "$file" | sed -n "s/^package: name='\([^']*\)'.*/\1/p")
    test -n "$installed"
    adb shell pm path "$installed" | grep -q base.apk
done
echo '::notice::Side by side with twelve previous releases and same-signature reinstall succeeded'
adb uninstall "$pkg"
if [[ "$api" == 34 ]]; then
    python scripts/files_install.py
    python scripts/smoke_locale.py
    python scripts/smoke_voice.py
    adb uninstall "$pkg"
fi

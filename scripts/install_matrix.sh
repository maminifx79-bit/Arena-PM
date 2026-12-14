#!/usr/bin/env bash
set -euo pipefail
# Only for disposable CI emulators. Verify actual release files alongside each other.
[[ "$(adb shell getprop ro.kernel.qemu)" == 1 ]]
trap 'echo "::error::Installation matrix failed at line $LINENO"' ERR
apk=delivery/Avaye-Kar.apk
pkg=ir.avayekar.rc8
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
install --no-streaming rc-5/Avaye-Kar.apk
install --no-streaming rc-6/Avaye-Kar.apk
install --no-streaming rc-7/Avaye-Kar-RC7.apk
install --no-streaming "$apk"
install -r "$apk"
for n in 5 6 7 8; do adb shell pm path "ir.avayekar.rc$n" | grep -q base.apk; done
echo '::notice::Local RC5 + RC6 + RC7 + current installation and streamed same-signature reinstall succeeded'
adb uninstall "$pkg"
if [[ "$api" == 34 ]]; then
    python scripts/files_install.py
    python scripts/smoke_voice.py
    adb uninstall "$pkg"
fi

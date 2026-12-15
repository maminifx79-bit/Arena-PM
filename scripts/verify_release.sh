#!/usr/bin/env bash
# Validate the entire install set before staging it for device tests.
set -euo pipefail
version=${1:?version required}
[[ $version =~ ^([0-9]+)\.([0-9]+)\.([0-9]+)$ ]]
code=$((10#${BASH_REMATCH[1]} * 10000 + 10#${BASH_REMATCH[2]} * 100 + 10#${BASH_REMATCH[3]}))
tools=$(find "$ANDROID_HOME/build-tools" -name apksigner | sort -V | tail -1 | xargs dirname)
mkdir delivery
certificate=''
for abi in arm64-v8a armeabi-v7a x86 x86_64; do
    name=project-manager-$version-$abi.apk
    if [[ $abi == arm64-v8a ]]; then name=project-manager-$version.apk; fi
    apk=delivery/$name
    cp "android/app/build/outputs/apk/release/app-$abi-release.apk" "$apk"
    bytes=$(stat -c %s "$apk")
    echo "::notice::$abi: $bytes bytes"
    ((bytes > 0 && bytes <= 60000000))
    "$tools/apksigner" verify --verbose --print-certs "$apk" > "$RUNNER_TEMP/signature.txt"
    grep -q 'Verified using v3 scheme .*: true' "$RUNNER_TEMP/signature.txt"
    fingerprint=$(sed -n 's/^Signer #1 certificate SHA-256 digest: //p' "$RUNNER_TEMP/signature.txt")
    [[ $fingerprint =~ ^[a-fA-F0-9]{64}$ && ${certificate:-$fingerprint} == "$fingerprint" ]]
    certificate=$fingerprint
    "$tools/apksigner" verify --min-sdk-version 24 --max-sdk-version 27 --verbose "$apk" | grep 'Verified using v2 scheme .*: true'
    "$tools/zipalign" -c -P 16 4 "$apk"
    "$tools/aapt" dump badging "$apk" > "$RUNNER_TEMP/badging.txt"
    grep -Fq "package: name='ir.projectmanager' versionCode='$code' versionName='$version'" "$RUNNER_TEMP/badging.txt"
    if grep -Fq 'application-debuggable' "$RUNNER_TEMP/badging.txt"; then exit 1; fi
    grep -Fq "uses-permission: name='android.permission.INTERNET'" "$RUNNER_TEMP/badging.txt"
    "$tools/aapt" dump xmltree "$apk" AndroidManifest.xml > "$RUNNER_TEMP/manifest.txt"
    grep -Eq 'extractNativeLibs.*0xffffffff' "$RUNNER_TEMP/manifest.txt"
    python scripts/check_native.py "$apk" "$abi"
    python scripts/scan_apk.py "$apk" "$abi"
done
(cd delivery && sha256sum *.apk > SHA256SUMS.txt)

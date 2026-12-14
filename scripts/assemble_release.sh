#!/usr/bin/env bash
# Called with a temporary keystore path. The caller owns cleanup.
set -euo pipefail
: "${PM_SIGNING_FILE:?}" "${ANDROID_KEYSTORE_PASSWORD:?}" "${ANDROID_KEY_ALIAS:?}" "${ANDROID_KEY_PASSWORD:?}"
cd android
./gradlew --no-daemon -PpmPerAbi=true :app:assembleRelease
signer=$(find "$ANDROID_HOME/build-tools" -name apksigner | sort -V | tail -1)
# With minSdk 28 some toolchains omit v2 when v3 is enabled. Keep the
# compatibility signature without changing the minimum Android version.
for apk in app/build/outputs/apk/release/app-*-release.apk; do
    if ! "$signer" verify --min-sdk-version 24 --max-sdk-version 27 "$apk"; then
        "$signer" sign --ks "$PM_SIGNING_FILE" --ks-key-alias "$ANDROID_KEY_ALIAS" \
            --ks-pass env:ANDROID_KEYSTORE_PASSWORD --key-pass env:ANDROID_KEY_PASSWORD \
            --min-sdk-version 24 --v1-signing-enabled false --v2-signing-enabled true \
            --v3-signing-enabled true --v4-signing-enabled false "$apk"
    fi
done

#!/usr/bin/env bash
# Verify release packaging locally without production credentials or publishing.
set -euo pipefail
cd "$(git rev-parse --show-toplevel)"
[[ ! -e delivery ]] || { echo 'Move the existing delivery directory first.'; exit 1; }
: "${ANDROID_HOME:?Set ANDROID_HOME to a local Android SDK 36 installation}"
umask 077
RUNNER_TEMP=$(mktemp -d)
export RUNNER_TEMP
trap 'rm -rf -- "$RUNNER_TEMP"' EXIT
unset ANDROID_KEYSTORE_B64
export PM_SIGNING_FILE="$RUNNER_TEMP/rehearsal.jks"
export ANDROID_KEY_ALIAS=rehearsal
ANDROID_KEYSTORE_PASSWORD=$(openssl rand -hex 32)
export ANDROID_KEYSTORE_PASSWORD
export ANDROID_KEY_PASSWORD="$ANDROID_KEYSTORE_PASSWORD"
keytool -genkeypair -storetype JKS -keystore "$PM_SIGNING_FILE" -alias rehearsal \
    -keyalg RSA -keysize 3072 -validity 7 -dname 'CN=Project Manager Rehearsal Only' \
    -storepass:env ANDROID_KEYSTORE_PASSWORD -keypass:env ANDROID_KEY_PASSWORD
scripts/assemble_release.sh
version=$(sed -n 's/^ *versionName = "\([0-9.]*\)"$/\1/p' android/app/build.gradle.kts)
scripts/verify_release.sh "$version"
(cd delivery && sha256sum -c SHA256SUMS.txt)
echo 'Rehearsal only. Do not distribute or install on a personal device.'

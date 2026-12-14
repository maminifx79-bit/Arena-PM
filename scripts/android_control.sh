#!/usr/bin/env bash
# Disposable CI control only: no Project Manager code, dex, assets or permissions.
set -euo pipefail
[[ $(adb shell getprop ro.kernel.qemu) == 1 ]]
cd "$RUNNER_TEMP"
tools=$(find "$ANDROID_HOME/build-tools" -name aapt | sort -V | tail -1 | xargs dirname)
cat > AndroidManifest.xml <<'XML'
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="ir.projectmanager.preview0">
    <uses-sdk android:minSdkVersion="28" android:targetSdkVersion="36"/>
    <application android:hasCode="false" android:theme="@android:style/Theme.Material.Light.NoActionBar">
        <activity android:name="android.app.Activity" android:exported="true">
            <intent-filter>
                <action android:name="android.intent.action.MAIN"/>
                <category android:name="android.intent.category.LAUNCHER"/>
            </intent-filter>
        </activity>
    </application>
</manifest>
XML
"$tools/aapt" package -M AndroidManifest.xml -I "$(find "$ANDROID_HOME/platforms" -name android.jar | sort -V | tail -1)" -F blank.apk
keytool -genkeypair -keystore control.jks -storepass android -keypass android -alias blank -keyalg RSA -dname CN=Control
"$tools/apksigner" sign --ks control.jks --ks-pass pass:android blank.apk
adb install blank.apk
adb shell am start -W -n ir.projectmanager.preview0/android.app.Activity

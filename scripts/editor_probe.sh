#!/usr/bin/env bash
# API 28's uiautomator dump can wait forever for a blinking editor to idle.
# Read the current accessibility tree directly from a separate test-only APK.
set -euo pipefail
[[ $(adb shell getprop ro.kernel.qemu) == 1 ]]
cd "$RUNNER_TEMP"
tools=$(find "$ANDROID_HOME/build-tools" -name aapt | sort -V | tail -1 | xargs dirname)
platform=$(find "$ANDROID_HOME/platforms" -name android.jar | sort -V | tail -1)
cat > AndroidManifest.xml <<'XML'
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="qa.pmprobe">
  <uses-sdk android:minSdkVersion="28" android:targetSdkVersion="35" />
  <application android:debuggable="true"/>
  <instrumentation android:name=".Probe" android:targetPackage="qa.pmprobe" />
</manifest>
XML
cat > Probe.java <<'JAVA'
package qa.pmprobe;
import android.os.Bundle;
import android.view.accessibility.AccessibilityNodeInfo;
public class Probe extends android.app.Instrumentation {
    private boolean exact;
    private String seen = "No editor in the active window";
    public void onCreate(Bundle args) {
        super.onCreate(args);
        exact = "yes".equals(args.getString("exact"));
        start();
    }
    private boolean found(AccessibilityNodeInfo n) {
        if (n == null) return false;
        if (n.isEditable() && "ir.projectmanager.preview6".equals(n.getPackageName())) {
            String text = String.valueOf(n.getText());
            seen = "focused=" + n.isFocused() + " length=" + text.length() + " match=" + "pm6789".equals(text);
        }
        if ("ir.projectmanager.preview6".contentEquals(String.valueOf(n.getPackageName()))
                && n.isEditable() && n.isFocused() && (!exact || "pm6789".equals(String.valueOf(n.getText())))) return true;
        for (int i=0; i<n.getChildCount(); i++) if (found(n.getChild(i))) return true;
        return false;
    }
    public void onStart() {
        android.app.UiAutomation ui = getUiAutomation();
        for (int i=0; i<60; i++) {
            if (found(ui.getRootInActiveWindow())) { finish(-1,new Bundle()); return; }
            android.os.SystemClock.sleep(150);
        }
        Bundle b = new Bundle(); b.putString("reason",seen); finish(0,b);
    }
}
JAVA
if [[ ${PM_TEST_PACKAGE:-} == ir.projectmanager ]]; then
    sed -i "s/ir\\.projectmanager\\.preview6/ir.projectmanager/g" Probe.java
elif [[ ${PM_TEST_PACKAGE:-} == ir.projectmanager.preview8 ]]; then
    sed -i 's/preview6/preview8/g' Probe.java
elif [[ ${PM_TEST_PACKAGE:-} == ir.projectmanager.preview9 ]]; then
    sed -i 's/preview6/preview9/g' Probe.java
elif [[ ${PM_TEST_PACKAGE:-} == ir.projectmanager.preview10 ]]; then
    sed -i 's/preview6/preview10/g' Probe.java
elif [[ ${PM_TEST_PACKAGE:-} == ir.projectmanager.preview11 ]]; then
    sed -i 's/preview6/preview11/g' Probe.java
elif [[ ${PM_TEST_PACKAGE:-} == ir.projectmanager.preview12 ]]; then
    sed -i 's/preview6/preview12/g' Probe.java
elif [[ ${PM_TEST_PACKAGE:-} == ir.projectmanager.preview13 ]]; then
    sed -i 's/preview6/preview13/g' Probe.java
elif [[ ${PM_TEST_PACKAGE:-} == ir.projectmanager.preview14 ]]; then
    sed -i 's/preview6/preview14/g' Probe.java
elif [[ ${PM_TEST_PACKAGE:-} == ir.projectmanager.preview15 ]]; then
    sed -i 's/preview6/preview15/g' Probe.java
elif [[ ${PM_TEST_PACKAGE:-} == ir.projectmanager.preview16 ]]; then
    sed -i 's/preview6/preview16/g' Probe.java
elif [[ ${PM_TEST_PACKAGE:-} == ir.projectmanager.preview17 ]]; then
    sed -i 's/preview6/preview17/g' Probe.java
elif [[ ${PM_TEST_PACKAGE:-} == ir.projectmanager.preview18 ]]; then
    sed -i 's/preview6/preview18/g' Probe.java
elif [[ ${PM_TEST_PACKAGE:-} == ir.projectmanager.preview19 ]]; then
    sed -i 's/preview6/preview19/g' Probe.java
elif [[ ${PM_TEST_PACKAGE:-} == ir.projectmanager.preview20 ]]; then
    sed -i 's/preview6/preview20/g' Probe.java
elif [[ ${PM_TEST_PACKAGE:-} == ir.projectmanager.preview21 ]]; then
    sed -i 's/preview6/preview21/g' Probe.java
elif [[ ${PM_TEST_PACKAGE:-} == ir.projectmanager.preview22 ]]; then
    sed -i 's/preview6/preview22/g' Probe.java
elif [[ ${PM_TEST_PACKAGE:-} == ir.projectmanager.preview23 ]]; then
    sed -i 's/preview6/preview23/g' Probe.java
elif [[ ${PM_TEST_PACKAGE:-} == ir.projectmanager.preview24 ]]; then
    sed -i 's/preview6/preview24/g' Probe.java
elif [[ ${PM_TEST_PACKAGE:-} == ir.projectmanager.preview25 ]]; then
    sed -i 's/preview6/preview25/g' Probe.java
elif [[ ${PM_TEST_PACKAGE:-} == ir.projectmanager.preview26 ]]; then
    sed -i 's/preview6/preview26/g' Probe.java
elif [[ ${PM_TEST_PACKAGE:-} == ir.projectmanager.preview27 ]]; then
    sed -i 's/preview6/preview27/g' Probe.java
elif [[ ${PM_TEST_PACKAGE:-} == ir.projectmanager.preview28 ]]; then
    sed -i 's/preview6/preview28/g' Probe.java
fi
javac --release 11 -classpath "$platform" -d . Probe.java
"$tools/d8" --min-api 28 --lib "$platform" qa/pmprobe/Probe.class
"$tools/aapt" package -M AndroidManifest.xml -I "$platform" -F probe.apk
zip -q probe.apk classes.dex
keytool -genkeypair -keystore probe.jks -storepass android -keypass android -alias qa -keyalg RSA -dname CN=Test
"$tools/apksigner" sign --ks probe.jks --ks-pass pass:android probe.apk
adb install probe.apk

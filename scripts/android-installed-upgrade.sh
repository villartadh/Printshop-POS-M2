#!/usr/bin/env bash
set -euo pipefail
app=ph.printshop.pos.preview
runner="$app.test/ph.printshop.pos.NativeQuoteSmoke"
previous="$RUNNER_TEMP/pos-android-upgrade-base/android-native/app/build/outputs/apk/debug/app-debug.apk"
candidate=android-native/app/build/outputs/apk/debug/app-debug.apk
instrumentation=android-native/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
mkdir -p android-evidence
sha256sum "$previous" "$candidate" > android-evidence/native-upgrade-apk-sha256.txt
adb install "$previous"
adb install "$instrumentation"
check_phase() {
  local phase="$1" evidence="android-evidence/native-upgrade-$1.txt"
  adb shell am instrument -w -r -e upgrade_phase "$phase" "$runner" | tr -d '\r' | tee "$evidence"
  grep -Ex "(INSTRUMENTATION_RESULT: stream=)?NATIVE_M5_UPGRADE_${phase^^}_PASS" "$evidence"
  grep -Fx 'INSTRUMENTATION_CODE: -1' "$evidence"
}
check_phase seed
adb shell am force-stop "$app"
adb install -r "$candidate"
check_phase resume
# Leave the emulator empty for the independent fresh-install regression suite.
adb uninstall "$app.test"
adb uninstall "$app"

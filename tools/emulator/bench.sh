#!/usr/bin/env bash
# The same timings for several versions of the keyboard on one emulator, in turns.
set -u
OUT=out; rm -rf "$OUT"; mkdir -p "$OUT"
PKG=com.garrietta.crescent
adb wait-for-device
adb shell settings put secure show_ime_with_hard_keyboard 1
adb shell settings put global hidden_api_policy 1
adb shell settings put global hide_error_dialogs 1
adb shell settings put secure immersive_mode_confirmations confirmed
for s in window_animation_scale transition_animation_scale animator_duration_scale; do adb shell settings put global $s 0; done
adb logcat -G 16M
for round in 1 2 3; do
  for v in old new; do
    adb shell am force-stop $PKG
    adb install -r -t -d apks/$v.apk; adb install -r -t -d apks/$v-test.apk
    adb shell pm clear $PKG; sleep 3
    adb shell ime enable $PKG/.CrescentIME; adb shell ime set $PKG/.CrescentIME; sleep 3
    adb logcat -c
    timeout 400 adb shell am instrument -w -r -e class $PKG.Vitals $PKG.test/androidx.test.runner.AndroidJUnitRunner > "$OUT/$v-$round.instrument.txt"
    adb logcat -d -v time | grep -E "VITALS|FATAL|AndroidRuntime" > "$OUT/$v-$round.txt"
    grep -h "typing keys\|frames=" "$OUT/$v-$round.txt"
  done
done
exit 0

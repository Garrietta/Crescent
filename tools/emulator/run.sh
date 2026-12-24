#!/usr/bin/env bash
# Installs the debug build on the running emulator, drives the keyboard, and collects
# screenshots, the test report and the log into out/.
set -u
OUT=out; rm -rf "$OUT"; mkdir -p "$OUT"
FILTER="${1:-}"
adb wait-for-device
adb shell settings put global window_animation_scale 0
adb shell settings put global transition_animation_scale 0
adb shell settings put global animator_duration_scale 0
adb shell settings put secure show_ime_with_hard_keyboard 1
adb shell rm -rf /data/local/tmp/shots; adb shell mkdir -p /data/local/tmp/shots; adb shell chmod 777 /data/local/tmp/shots
adb install -r -t app/build/outputs/apk/debug/app-debug.apk
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb logcat -G 16M; adb logcat -c
ARGS=""; [ -n "$FILTER" ] && ARGS="-e class $FILTER"
timeout 1500 adb shell am instrument -w -r $ARGS com.garrietta.crescent.test/androidx.test.runner.AndroidJUnitRunner | tee "$OUT/instrument.txt"
adb logcat -d -v time > "$OUT/logcat_full.txt" || true
grep -E "HUNT|VITALS|CRESCENT|AndroidRuntime|FATAL|DEBUG   :|ANR in|InputMethodManagerService|am_crash|tombstone" "$OUT/logcat_full.txt" | tail -600 > "$OUT/logcat.txt" || true
adb pull /data/local/tmp/shots "$OUT/shots" || true
adb shell dumpsys gfxinfo com.garrietta.crescent > "$OUT/gfxinfo.txt" || true
adb shell dumpsys meminfo com.garrietta.crescent > "$OUT/meminfo.txt" || true
gzip -f "$OUT/logcat_full.txt" || true
# smaller screenshots travel faster
for f in "$OUT"/shots/*.png; do [ -f "$f" ] && convert "$f" -resize 50% -quality 80 "${f%.png}.jpg" && rm "$f"; done 2>/dev/null
ls -la "$OUT" "$OUT/shots" 2>/dev/null | head -80
grep -q "FAILURES\|Process crashed\|INSTRUMENTATION_FAILED\|INSTRUMENTATION_ABORTED" "$OUT/instrument.txt" && exit 1
grep -q "OK (" "$OUT/instrument.txt"

#!/usr/bin/env bash
# Puts Crescent on the running emulator and uses it: every part of the keyboard and the app by
# touch, random hands through every layout, timings, and then the release build itself: typed on
# from outside, used in somebody else's app (tools/emulator/guest, if it was built), installed
# over the release people have (apks/Crescent-N.apk, if it is there), signed with another key, and
# updated from inside the app (apks/older.apk, this build under an older number).
# Screenshots, the report, the log and the timings end up in out/.
set -u
OUT=out; rm -rf "$OUT"; mkdir -p "$OUT/shots"
FILTER="${1:-}"
PKG=com.garrietta.crescent
IME=$PKG/.CrescentIME
adb wait-for-device
adb shell settings put secure show_ime_with_hard_keyboard 1
adb shell settings put global hide_error_dialogs 1

# An app that stalled while Android was starting (the launcher, mostly) leaves a dialog over everything,
# and no keyboard comes up under it.
calm() {
  local who i
  for i in 1 2 3 4 5 6; do
    who=$(adb shell dumpsys window windows | sed -n 's/.*Application Not Responding: \([A-Za-z0-9_.]*\).*/\1/p' | head -1)
    [ -n "$who" ] || return 0
    echo "calm: $who is not responding"; adb shell am force-stop "$who"; sleep 3
  done
}
sleep 15; calm
adb shell settings put global hidden_api_policy 1
adb shell settings put secure immersive_mode_confirmations confirmed # Android's own "Viewing full screen" card would cover the thumb measuring
adb shell rm -rf /data/local/tmp/shots; adb shell mkdir -p /data/local/tmp/shots; adb shell chmod 777 /data/local/tmp/shots
adb install -r -t app/build/outputs/apk/debug/app-debug.apk
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb logcat -G 16M; adb logcat -c

tests() { # tests <class or nothing>
  calm
  local args=""; [ -n "$1" ] && args="-e class $1"
  timeout "$2" adb shell am instrument -w -r $args $PKG.test/androidx.test.runner.AndroidJUnitRunner | tee -a "$OUT/instrument.txt"
}

if [ -n "$FILTER" ]; then
  tests "$FILTER" 1500
  FILTER=""
else
  tests "$PKG.CarriesOver" 200
  tests "$PKG.KeyboardTour,$PKG.AppTour,$PKG.VoiceTour,$PKG.ReviewTour,$PKG.StoneTour,$PKG.EvenTour" 2400
  tests "$PKG.LayoutFuzz" 900
  # timings on a clean install, without animations, as the baseline was taken
  adb shell pm clear $PKG
  for s in window_animation_scale transition_animation_scale animator_duration_scale; do adb shell settings put global $s 0; done
  tests "$PKG.Vitals" 600 # not VitalsHere: that is for a real phone
  adb shell dumpsys gfxinfo $PKG > "$OUT/gfxinfo.txt" || true
  for s in window_animation_scale transition_animation_scale animator_duration_scale; do adb shell settings put global $s 1; done
  adb shell pm clear $PKG
  tests "$PKG.KeyMap" 200
fi

# ---- the build people install, driven from outside
release() {
  local apk=app/build/outputs/apk/release/app-release.apk
  [ -f "$apk" ] || return 0
  adb shell am force-stop $PKG; adb shell pm clear $PKG
  adb install -r "$apk" || return 1
  adb shell wm size 1248x1972; adb shell wm density 420; sleep 3
  adb shell ime enable $IME; adb shell ime set $IME
  adb shell am start -W -n $PKG/.SettingsActivity | tee "$OUT/release.txt"
  sleep 3
  adb exec-out screencap -p > "$OUT/shots/release_home.png"
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; adb pull -q /sdcard/ui.xml "$OUT/ui1.xml" >/dev/null 2>&1
  local at; at=$(python3 tools/emulator/find.py "$OUT/ui1.xml" "Search settings") || { echo "release: no search button" | tee -a "$OUT/release.txt"; return 1; }
  adb shell input tap $at; sleep 3
  local map; map=$(adb logcat -d -s KEYMAP:I | tail -1)
  for c in v i b r; do
    local p; p=$(echo "$map" | tr ' ' '\n' | sed -n "s/^$c://p" | tr ',' ' ')
    [ -n "$p" ] && adb shell input tap $p
    sleep 0.3
  done
  sleep 1
  adb exec-out screencap -p > "$OUT/shots/release_typed.png"
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; adb pull -q /sdcard/ui.xml "$OUT/ui2.xml" >/dev/null 2>&1
  if python3 tools/emulator/find.py "$OUT/ui2.xml" "Vibration" >/dev/null; then echo "release: typed “vibr” and found Vibration" | tee -a "$OUT/release.txt"
  else echo "release: WRONG, typing “vibr” did not find Vibration" | tee -a "$OUT/release.txt"; return 1; fi
  adb shell dumpsys meminfo $PKG > "$OUT/release_meminfo.txt" || true
  adb shell dumpsys gfxinfo $PKG > "$OUT/release_gfxinfo.txt" || true
  adb logcat -d -s Crescent:I | tee -a "$OUT/release.txt"
  # started again cold, a few times
  for i in 1 2 3; do adb shell am force-stop $PKG; sleep 1; adb shell am start -W -n $PKG/.SettingsActivity | grep TotalTime | tee -a "$OUT/release.txt"; sleep 2; done
}
REL=0
[ -z "$FILTER" ] && { release || REL=1; }
GUEST=tools/emulator/guest/build/outputs/apk/debug/guest-debug.apk
[ -z "$FILTER" ] && [ -f "$GUEST" ] && { python3 tools/emulator/guest.py "$GUEST" "$OUT" || REL=1; }

adb logcat -d -v time > "$OUT/logcat_full.txt" || true
grep -E "VITALS|CRESCENT|KEYMAP|AndroidRuntime|FATAL|DEBUG   :|ANR in|InputMethodManagerService|am_crash|tombstone" "$OUT/logcat_full.txt" | tail -1200 > "$OUT/logcat.txt" || true
adb pull /data/local/tmp/shots/. "$OUT/shots" || true
gzip -f "$OUT/logcat_full.txt" || true

if [ -z "$FILTER" ] && ls apks/Crescent-*.apk >/dev/null 2>&1; then
  python3 tools/emulator/upgrade.py apks/Crescent-*.apk app/build/outputs/apk/release/app-release.apk "$OUT" || REL=1
  bash tools/emulator/newkey.sh app/build/outputs/apk/release/app-release.apk "$OUT" || REL=1
  if [ -f apks/older.apk ]; then
    python3 tools/emulator/selfupdate.py apks/older.apk "$(ls apks | sed -n 's/^Crescent-\([0-9]*\)\.apk$/\1/p')" "$OUT" || REL=1
  fi
fi

for f in "$OUT"/shots/*.png; do [ -f "$f" ] && convert "$f" -resize 60% -quality 84 "${f%.png}.jpg" && rm "$f"; done 2>/dev/null
ls "$OUT" "$OUT/shots" 2>/dev/null | head -120
if grep -q "FATAL EXCEPTION" "$OUT/logcat.txt"; then echo "something crashed"; exit 1; fi
grep -q "FAILURES\|Process crashed\|INSTRUMENTATION_FAILED\|INSTRUMENTATION_ABORTED" "$OUT/instrument.txt" && exit 1
[ $REL = 0 ] || exit 1
grep -q "OK (" "$OUT/instrument.txt"

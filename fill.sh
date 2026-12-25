mkdir -p out/shots
adb root; sleep 2; adb wait-for-device
adb shell settings put secure show_ime_with_hard_keyboard 1
adb shell settings put global hide_error_dialogs 1
adb shell settings put secure immersive_mode_confirmations confirmed
sleep 20
for i in 1 2 3; do w=$(adb shell dumpsys window windows | sed -n 's/.*Application Not Responding: \([A-Za-z0-9_.]*\).*/\1/p' | head -1); [ -n "$w" ] && adb shell am force-stop $w; sleep 2; done
adb shell rm -rf /data/local/tmp/shots; adb shell mkdir -p /data/local/tmp/shots; adb shell chmod 777 /data/local/tmp/shots
adb install -r -t apks/debug.apk; adb install -r -t apks/test.apk
adb logcat -G 16M; adb logcat -c
timeout 900 adb shell am instrument -w -r -e class com.garrietta.crescent.KeyboardTour#h_byName,com.garrietta.crescent.KeyboardTour#i_spellChecker,com.garrietta.crescent.ReviewTour,com.garrietta.crescent.AppTour#c_typingTest com.garrietta.crescent.test/androidx.test.runner.AndroidJUnitRunner | tee out/instrument.txt
R=0
adb pull /data/local/tmp/shots/. out/shots
adb logcat -d -v time > out/logcat.txt; grep "CRESCENT" out/logcat.txt | sed 's/.*CRESCENT[^:]*: */tour: /'; gzip out/logcat.txt
grep -q "OK (" out/instrument.txt || R=1
adb uninstall com.garrietta.crescent; adb install -r apks/release.apk
python3 tools/emulator/guest.py apks/guest.apk out || R=1
exit $R

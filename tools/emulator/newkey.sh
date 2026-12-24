#!/usr/bin/env bash
# newkey.sh <apk> <out>: the change of signing key, rehearsed with a throwaway one. The same two
# scripts as the real thing; Android has to take the build signed with both keys, keep what is
# stored, and refuse the old key from then on.
set -uo pipefail
PKG=com.garrietta.crescent
REPORT="$2/newkey.txt"; : > "$REPORT"
TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
BAD=0
say() { echo "newkey: $1"; echo "$1" >> "$REPORT"; }
ok() { if [ "$2" = "$3" ]; then say "ok    $1"; else say "WRONG $1: $3, not $2"; BAD=1; fi; }
put() { adb install -r "$1" 2>&1 | tr '\n' ' ' | grep -o "Success\|INSTALL_FAILED_[A-Z_]*" | head -1; }
keyboard() { adb shell settings get secure default_input_method | tr -d '\r'; }
SIGNER="$(command -v apksigner || ls "$ANDROID_HOME"/build-tools/*/apksigner | sort -V | tail -1)"

cp "$1" "$TMP/old.apk"
"$SIGNER" sign --ks app/crescent-debug.keystore --ks-key-alias androiddebugkey --ks-pass pass:android "$TMP/old.apk" || exit 1
bash tools/new_key.sh "$TMP/key" < /dev/null | sed "s|$TMP|…|" || exit 1
cp "$TMP/old.apk" "$TMP/new.apk"
SIGNING_KEY="$(cat "$TMP/key/SIGNING_KEY.txt")" SIGNING_PASSWORD="$(cat "$TMP/key/SIGNING_PASSWORD.txt")" \
  SIGNING_LINEAGE="$(cat "$TMP/key/SIGNING_LINEAGE.txt")" bash tools/sign.sh "$TMP/new.apk" || exit 1

adb root >/dev/null 2>&1; adb wait-for-device
adb uninstall $PKG >/dev/null 2>&1
ok "a build signed with the old key is on the phone" Success "$(put "$TMP/old.apk")"
adb shell "echo kept > /data/data/$PKG/newkey_probe.txt"
for i in 1 2 3 4 5 6 7 8; do # Android needs a moment to notice a new keyboard
  adb shell ime enable $PKG/.CrescentIME >/dev/null 2>&1; adb shell ime set $PKG/.CrescentIME >/dev/null 2>&1; sleep 1
  [ "$(keyboard)" = "$PKG/.CrescentIME" ] && break
done
ok "it is the keyboard in use" "$PKG/.CrescentIME" "$(keyboard)"
ok "the one signed with both keys installs over it" Success "$(put "$TMP/new.apk")"
sleep 3
ok "what was stored is still there" kept "$(adb shell cat /data/data/$PKG/newkey_probe.txt 2>/dev/null | tr -d '\r')"
ok "it is still the keyboard in use" "$PKG/.CrescentIME" "$(keyboard)"
ok "another one signed with both keys installs over that" Success "$(put "$TMP/new.apk")"
ok "one signed with the old key alone is refused" INSTALL_FAILED_UPDATE_INCOMPATIBLE "$(put "$TMP/old.apk")"
adb uninstall $PKG >/dev/null 2>&1
exit $BAD

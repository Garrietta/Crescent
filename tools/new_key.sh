#!/usr/bin/env bash
# new_key.sh [folder]: makes a signing key that only you have.
#
# Run it on your own computer, in a copy of this repository. The key in here is public, so anybody
# can sign an update your phone would take for Crescent. This makes a new key and has the old one
# vouch for it. Builds are signed with both from then on: they install over the ones people have,
# and once one is installed, Android refuses anything signed with the old key alone.
#
# The folder (~/crescent-key) gets the three things the builds need, each in a file named after the
# secret it belongs in. Nothing is sent anywhere unless you say yes at the end.
set -euo pipefail
HERE="$(cd "$(dirname "$0")/.." && pwd)"
OUT="${1:-$HOME/crescent-key}"
OLD=(--ks "$HERE/app/crescent-debug.keystore" --ks-key-alias androiddebugkey --ks-pass pass:android)

SIGNER="$(command -v apksigner || ls "${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}"/build-tools/*/apksigner 2>/dev/null | sort -V | tail -1 || true)"
[ -n "$SIGNER" ] || { echo "apksigner isn't here. It comes with Android's build tools: set ANDROID_HOME to your SDK."; exit 1; }
command -v keytool >/dev/null || { echo "keytool isn't here. It comes with Java."; exit 1; }
umask 077
mkdir -p "$OUT"
OUT="$(cd "$OUT" && pwd)"
case "$OUT/" in "$HERE"/*) echo "Choose a folder outside this repository, which is public."; exit 1 ;; esac
[ ! -e "$OUT/crescent.jks" ] || { echo "There is a key in $OUT already. It was left alone."; exit 1; }

KEY_PASS="$(head -c 30 /dev/urandom | base64 | tr -d '\n')"
export KEY_PASS
keytool -genkeypair -keystore "$OUT/crescent.jks" -storetype PKCS12 -storepass:env KEY_PASS -alias crescent \
  -keyalg RSA -keysize 4096 -sigalg SHA256withRSA -validity 18250 -dname "CN=Crescent" 2> "$OUT/keytool.txt" \
  || { cat "$OUT/keytool.txt"; exit 1; }
rm -f "$OUT/keytool.txt"
"$SIGNER" rotate --out "$OUT/crescent.lineage" --old-signer "${OLD[@]}" \
  --new-signer --ks "$OUT/crescent.jks" --ks-key-alias crescent --ks-pass env:KEY_PASS

base64 < "$OUT/crescent.jks" | tr -d '\n' > "$OUT/SIGNING_KEY.txt"
printf '%s' "$KEY_PASS" > "$OUT/SIGNING_PASSWORD.txt"
base64 < "$OUT/crescent.lineage" | tr -d '\n' > "$OUT/SIGNING_LINEAGE.txt"

echo "Your key is in $OUT. Keep a copy of that folder somewhere safe, and never in this repository:"
echo "without it there are no more updates, only a fresh install."
if [ -t 0 ] && command -v gh >/dev/null && gh auth status >/dev/null 2>&1; then
  read -r -p "Store the three secrets in the GitHub repository now? [y/N] " yes
  if [ "$yes" = y ] || [ "$yes" = Y ]; then
    for s in SIGNING_KEY SIGNING_PASSWORD SIGNING_LINEAGE; do (cd "$HERE" && gh secret set "$s" < "$OUT/$s.txt"); done
    echo "Done. The next build of main is signed with your key."
    exit 0
  fi
fi
echo "On GitHub, under Settings, Secrets and variables, Actions, make three secrets from the three"
echo "SIGNING_….txt files, named as the files are. The next build of main is then signed with your key."

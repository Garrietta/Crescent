#!/usr/bin/env bash
# sign.sh <apk>: signs it with your own key as well, once there is one (tools/new_key.sh).
#
# Reads SIGNING_KEY (the keystore in base64), SIGNING_PASSWORD and SIGNING_LINEAGE (the old key
# vouching for the new one, in base64). Without them the APK stays as Gradle signed it, with the
# key in this repository, which is public.
set -euo pipefail
APK="$1"
HERE="$(cd "$(dirname "$0")/.." && pwd)"
if [ -z "${SIGNING_KEY:-}" ] && [ -z "${SIGNING_PASSWORD:-}" ] && [ -z "${SIGNING_LINEAGE:-}" ]; then
  echo "No key of your own yet: still signed with the public one. See docs/redesign/VERIFY.md."
  exit 0
fi
for s in SIGNING_KEY SIGNING_PASSWORD SIGNING_LINEAGE; do
  [ -n "${!s:-}" ] || { echo "$s is missing. All three are needed, or none."; exit 1; }
done

SIGNER="$(command -v apksigner || ls "${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"/build-tools/*/apksigner 2>/dev/null | sort -V | tail -1 || true)"
[ -n "$SIGNER" ] || { echo "apksigner isn't here."; exit 1; }
umask 077
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
printf '%s' "$SIGNING_KEY" | base64 -d > "$TMP/key.jks"
printf '%s' "$SIGNING_LINEAGE" | base64 -d > "$TMP/lineage"

"$SIGNER" sign --out "$TMP/signed.apk" --lineage "$TMP/lineage" --rotation-min-sdk-version 31 \
  --ks "$HERE/app/crescent-debug.keystore" --ks-key-alias androiddebugkey --ks-pass pass:android \
  --next-signer --ks "$TMP/key.jks" --ks-key-alias crescent --ks-pass env:SIGNING_PASSWORD \
  "$APK"

# what Android will see has to be the new key, vouched for by the one every build so far was signed with
sha() { sed -n 's/.*SHA-256 digest: *\([0-9a-f]*\).*/\1/p'; }
OLD="$(keytool -exportcert -keystore "$HERE/app/crescent-debug.keystore" -storepass android -alias androiddebugkey 2>/dev/null | sha256sum | cut -d' ' -f1)"
NEW="$(keytool -exportcert -keystore "$TMP/key.jks" -storepass:env SIGNING_PASSWORD -alias crescent 2>/dev/null | sha256sum | cut -d' ' -f1)"
SEEN="$("$SIGNER" verify --min-sdk-version 31 --print-certs "$TMP/signed.apk" | sha | tail -1)"
LINE="$("$SIGNER" lineage --in "$TMP/signed.apk" --print-certs | sha | tr '\n' ' ')"
[ "$SEEN" = "$NEW" ] || { echo "The APK is not signed with the new key: $SEEN, not $NEW"; exit 1; }
[ "$LINE" = "$OLD $NEW " ] || { echo "The old key does not vouch for the new one: $LINE"; exit 1; }
chmod 644 "$TMP/signed.apk"
mv "$TMP/signed.apk" "$APK"
rm -f "$APK.idsig"
echo "Signed with your own key, vouched for by the old one: $NEW"

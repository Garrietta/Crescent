#!/usr/bin/env bash
# publish.sh <tag> <apk> <title>: puts an APK on a rolling release.
#
# The release is never deleted, so an app that checks for an update while this runs finds either
# the old build or the new one, not a missing page. HEAD_MSG says what changed.
set -euo pipefail
TAG="$1"; APK="$2"; TITLE="$3"
SHA="$(git rev-parse HEAD)"
SUM="$(sha256sum "$APK" | cut -d' ' -f1)"
HOW="install it"; [ "$TAG" = latest ] && HOW="install it, or update from Crescent settings" # which looks at no other release
printf '%s\n\nBuilt from %s. Download the APK on your phone and %s.\nSHA-256: %s\n' "$HEAD_MSG" "$SHA" "$HOW" "$SUM" > release-notes.txt

if ! gh release view "$TAG" >/dev/null 2>&1; then
  gh release create "$TAG" "$APK" --title "$TITLE" --notes-file release-notes.txt --target "$SHA" --prerelease
  exit 0
fi
gh release upload "$TAG" "$APK" --clobber
gh release edit "$TAG" --title "$TITLE" --notes-file release-notes.txt --prerelease
for old in $(gh release view "$TAG" --json assets --jq '.assets[].name'); do
  [ "$old" = "$(basename "$APK")" ] || gh release delete-asset "$TAG" "$old" --yes
done
# the tag moves last: nothing reads it but the page's source link
git tag -f "$TAG" "$SHA"
git push -f origin "refs/tags/$TAG"

#!/usr/bin/env bash
# Writes version.json for a signed release APK, the file the app reads first to find updates:
#   tools/version-json.sh recompa.apk 0.4.3 > version.json
# Upload it with the APK to the recompa-files bucket (files.recompa.app), see RELEASING.md.
set -euo pipefail
apk="${1:?usage: $0 recompa.apk X.Y.Z}"
version="${2:?usage: $0 recompa.apk X.Y.Z}"
version="${version#v}"
if ! echo "$version" | grep -Eq '^[0-9]+\.[0-9]+\.[0-9]+$'; then
  echo "Version '$version' is not X.Y.Z" >&2
  exit 1
fi
size=$(wc -c < "$apk" | tr -d ' ')
sha=$( (sha256sum "$apk" 2>/dev/null || shasum -a 256 "$apk") | cut -d' ' -f1)
cat <<JSON
{
  "version": "$version",
  "tag": "v$version",
  "apk_url": "https://files.recompa.app/recompa-$version.apk",
  "size": $size,
  "sha256": "$sha"
}
JSON

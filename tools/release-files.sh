#!/usr/bin/env bash
# Collects what a release consists of in release/: APKs named after version and CPU type, checksums, and update.json for
# the updater in the app. Writes release-notes.md next to it.   usage: tools/release-files.sh 1.0.42 42
set -euo pipefail
name=$1; build=$2
repo="${GITHUB_REPOSITORY:-riyadmondol2006/Codeclyra}"
tools=$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)
rm -rf release; mkdir release
files='{}'
for abi in arm64-v8a armeabi-v7a x86_64 universal; do
  apk="app/build/outputs/apk/release/app-$abi-release.apk"; out="Codeclyra-$name-$abi.apk"
  certs=$("$tools/apksigner" verify --print-certs "$apk" 2>/dev/null)
  # An app signed with the debug key could never be updated by a properly signed one.
  if grep -q "CN=Android Debug" <<< "$certs"; then echo "::error::$out is signed with the debug key"; exit 1; fi
  "$tools/zipalign" -c -P 16 4 "$apk"
  [ "$("$tools/aapt2" dump badging "$apk" 2>/dev/null | sed -nE "s/^package:.* versionCode='([0-9]+)'.*/\1/p")" = "$build" ]
  cp "$apk" "release/$out"
  files=$(jq --arg abi "$abi" --arg url "https://github.com/$repo/releases/download/v$name/$out" --argjson size "$(stat -c %s "$apk")" --arg sha "$(sha256sum "$apk" | cut -d' ' -f1)" \
    '.[$abi] = {url: $url, size: $size, sha256: $sha}' <<< "$files")
done
grep -m1 "SHA-256" <<< "$certs"
(cd release && sha256sum ./*.apk | sed 's# \./# #' > SHA256SUMS.txt)

previous=$(git tag --list 'v*' --sort=-v:refname | grep -vx "v$name" | head -1 || true)
if [ -n "$previous" ]; then changes=$(git log "$previous..HEAD" --no-merges --pretty='- %s' -n 25 | grep -viE '^- (docs|ci|test|build)[:(]' || true)
else changes="- First public release: convert, compress, cut, join and repair videos and music on your phone"; fi
jq -n --arg v "$name" --argjson c "$build" --arg notes "$(head -8 <<< "$changes")" --argjson files "$files" '{versionName: $v, versionCode: $c, notes: $notes, files: $files}' > release/update.json

cat > release-notes.md <<N
Free, open-source **video converter, video compressor and audio converter for Android**. Everything runs on the phone, without ads.

### What's new
${changes:-- Small improvements}

### Which file do I need?
| File | For |
|---|---|
| **Codeclyra-$name-arm64-v8a.apk** | Almost every phone and tablet since 2017 |
| Codeclyra-$name-armeabi-v7a.apk | Older 32-bit phones (no AV1 encoder) |
| Codeclyra-$name-x86_64.apk | Chromebooks and emulators |
| Codeclyra-$name-universal.apk | Everything, but larger |

Needs Android 7.0 or newer. Already have Codeclyra? The app offers this update by itself.

Checksums are in \`SHA256SUMS.txt\`. The source code of this version, including the build scripts and patches of its FFmpeg, is the tag \`v$name\`.
N

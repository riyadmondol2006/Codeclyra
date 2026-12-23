#!/usr/bin/env bash
# Downloads pinned upstream sources for the native media stack.
set -euo pipefail
WORK="${CODECLYRA_NATIVE_WORK:-$HOME/.cache/codeclyra-build}"
SRC="$WORK/src"; mkdir -p "$SRC"; cd "$SRC"

g() { # dir url ref
  [ -e "$1/.ok" ] && return 0
  rm -rf "$1"
  git -c advice.detachedHead=false clone -q --depth 1 --branch "$3" "$2" "$1"
  [ -f "$1/.gitmodules" ] && [ "${4:-}" = sub ] && git -C "$1" submodule update -q --init --depth 1
  touch "$1/.ok"; echo "got $1 $3"
}
c() { # dir url commit
  [ -e "$1/.ok" ] && return 0
  rm -rf "$1"; git init -q "$1"
  git -C "$1" fetch -q --depth 1 "$2" "$3"
  git -C "$1" -c advice.detachedHead=false checkout -q FETCH_HEAD
  touch "$1/.ok"; echo "got $1 $3"
}
t() { # dir url
  [ -e "$1/.ok" ] && return 0
  rm -rf "$1"; mkdir "$1"; curl -fsSL --retry 4 --retry-all-errors "$2" | tar -xz -C "$1" --strip-components=1
  touch "$1/.ok"; echo "got $1"
}
g ffmpeg     https://github.com/FFmpeg/FFmpeg                       n9.1
c x264       https://code.videolan.org/videolan/x264.git            b35605ace3ddf7c1a5d67a2eb553f034aef41d55
g x265       https://bitbucket.org/multicoreware/x265_git.git       4.2
g svtav1     https://gitlab.com/AOMediaCodec/SVT-AV1.git            v4.3.0
g dav1d      https://code.videolan.org/videolan/dav1d.git           1.5.5
g libvpx     https://chromium.googlesource.com/webm/libvpx          v1.17.0
g opus       https://github.com/xiph/opus.git                       v1.6.1
g ogg        https://github.com/xiph/ogg.git                        v1.3.6
g vorbis     https://github.com/xiph/vorbis.git                     v1.3.7
t lame       https://downloads.sourceforge.net/project/lame/lame/4.1/lame-4.1.tar.gz
g libwebp    https://github.com/webmproject/libwebp.git             v1.6.0
g zimg       https://github.com/sekrit-twc/zimg.git                 release-3.0.6 sub
g vmaf       https://github.com/Netflix/vmaf.git                    v3.2.1
g vidstab    https://github.com/georgmartius/vid.stab.git           v1.1.2
g freetype   https://github.com/freetype/freetype.git               VER-2-15-0
g harfbuzz   https://github.com/harfbuzz/harfbuzz.git               15.2.0
g fribidi    https://github.com/fribidi/fribidi.git                 v1.0.18
g expat      https://github.com/libexpat/libexpat.git               R_2_11_0
g fontconfig https://gitlab.freedesktop.org/fontconfig/fontconfig.git 2.18.4
g libass     https://github.com/libass/libass.git                   0.17.5
t nasm       https://www.nasm.us/pub/nasm/releasebuilds/3.02/nasm-3.02.tar.gz
echo ALL_FETCHED

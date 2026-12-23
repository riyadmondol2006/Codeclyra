#!/usr/bin/env bash
# Cross-compiles FFmpeg and its codec libraries for Android.
# usage: native/build.sh arm64-v8a|x86_64|armeabi-v7a [--only step] [--from step]
set -euo pipefail
ABI="${1:?abi}"; shift || true
ONLY=""; FROM=""
while [ $# -gt 0 ]; do case "$1" in --only) ONLY=$2; shift 2;; --from) FROM=$2; shift 2;; *) echo "bad arg $1"; exit 2;; esac; done

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SDK="${ANDROID_HOME:-$HOME/Android/Sdk}"
NDK="${ANDROID_NDK_HOME:-$SDK/ndk/30.0.16248370}"
WORK="${CODECLYRA_NATIVE_WORK:-$HOME/.cache/codeclyra-build}"
API=24
SRC="$WORK/src"; OBJ="$WORK/obj/$ABI"; P="$WORK/out/$ABI"; HOSTP="$WORK/host"; LOG="$WORK/log/$ABI"
CMAKE="$(ls -d "$SDK"/cmake/4.* | sort -V | tail -1)/bin/cmake"
TC="$NDK/toolchains/llvm/prebuilt/linux-x86_64"
J="${JOBS:-$(nproc)}"
export TMPDIR="$WORK/tmp"  # /tmp is often a small tmpfs
mkdir -p "$TMPDIR" "$OBJ" "$P/lib/pkgconfig" "$P/include" "$HOSTP" "$LOG"

case "$ABI" in
  arm64-v8a)   TRIPLE=aarch64-linux-android;  CLANG=$TRIPLE;                  CPUFAM=aarch64; CPU=aarch64; FFARCH="--arch=aarch64 --cpu=armv8-a";;
  x86_64)      TRIPLE=x86_64-linux-android;   CLANG=$TRIPLE;                  CPUFAM=x86_64;  CPU=x86_64;  FFARCH="--arch=x86_64 --cpu=x86-64";;
  armeabi-v7a) TRIPLE=arm-linux-androideabi;  CLANG=armv7a-linux-androideabi; CPUFAM=arm;     CPU=armv7a;  FFARCH="--arch=arm --cpu=armv7-a --enable-neon --enable-thumb";;
  *) echo "unsupported abi"; exit 2;;
esac

export PATH="$HOSTP/bin:$(dirname "$CMAKE"):$PATH:$TC/bin"
export CC="$TC/bin/${CLANG}${API}-clang" CXX="$TC/bin/${CLANG}${API}-clang++"
export AR="$TC/bin/llvm-ar" RANLIB="$TC/bin/llvm-ranlib" NM="$TC/bin/llvm-nm" STRIP="$TC/bin/llvm-strip" LD="$TC/bin/ld"
BASEC="-O3 -fPIC -DNDEBUG -ffunction-sections -fdata-sections -ffile-prefix-map=$WORK=."
export CFLAGS="$BASEC" CXXFLAGS="$BASEC"
PAGE="-Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384"
export LDFLAGS="$PAGE -Wl,--gc-sections"
export PKG_CONFIG_LIBDIR="$P/lib/pkgconfig" PKG_CONFIG_PATH=""

cross="$OBJ/cross.meson"
cat > "$cross" <<M
[binaries]
c = '$CC'
cpp = '$CXX'
ar = '$AR'
strip = '$STRIP'
nm = '$NM'
pkg-config = 'pkg-config'
nasm = '$HOSTP/bin/nasm'
[built-in options]
c_args = ['-ffile-prefix-map=$WORK=.','-fPIC','-ffunction-sections','-fdata-sections']
cpp_args = ['-ffile-prefix-map=$WORK=.','-fPIC','-ffunction-sections','-fdata-sections']
c_link_args = ['-Wl,-z,max-page-size=16384']
cpp_link_args = ['-Wl,-z,max-page-size=16384']
default_library = 'static'
buildtype = 'release'
[properties]
needs_exe_wrapper = true
[host_machine]
system = 'android'
cpu_family = '$CPUFAM'
cpu = '$CPU'
endian = 'little'
M

cm() { # src obj args...
  local s=$1 o=$2; shift 2; rm -rf "$o"
  CFLAGS="-ffile-prefix-map=$WORK=." CXXFLAGS="-ffile-prefix-map=$WORK=." LDFLAGS= "$CMAKE" -S "$s" -B "$o" -G Ninja \
    -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI="$ABI" -DANDROID_PLATFORM=android-$API -DANDROID_STL=c++_shared \
    -DCMAKE_BUILD_TYPE=Release -DCMAKE_INSTALL_PREFIX="$P" -DCMAKE_INSTALL_LIBDIR=lib -DCMAKE_PREFIX_PATH="$P" \
    -DCMAKE_FIND_ROOT_PATH="$P" -DBUILD_SHARED_LIBS=OFF -DCMAKE_POSITION_INDEPENDENT_CODE=ON \
    -DCMAKE_POLICY_VERSION_MINIMUM=3.5 "$@"
}
cmi() { cm "$@"; "$CMAKE" --build "$2" -j "$J"; "$CMAKE" --install "$2"; }
ms() { # src obj args...
  local s=$1 o=$2; shift 2; rm -rf "$o"
  env -u CC -u CXX -u AR -u CFLAGS -u CXXFLAGS -u LDFLAGS -u LD -u NM -u STRIP -u RANLIB \
    meson setup "$o" "$s" --cross-file "$cross" --prefix "$P" --libdir lib --default-library static --wrap-mode nofallback "$@"
  ninja -C "$o" -j "$J" install
}

step_nasm() {
  [ -x "$HOSTP/bin/nasm" ] && return 0
  rm -rf "$WORK/obj/nasm"; cp -r "$SRC/nasm" "$WORK/obj/nasm"; cd "$WORK/obj/nasm"
  env -u CC -u CXX -u AR -u RANLIB -u CFLAGS -u CXXFLAGS -u LDFLAGS -u LD -u NM -u STRIP ./configure --prefix="$HOSTP"
  env -u CC -u CXX -u AR -u RANLIB -u CFLAGS -u CXXFLAGS -u LDFLAGS -u LD -u NM -u STRIP make -j "$J"
  mkdir -p "$HOSTP/bin"; cp nasm "$HOSTP/bin/"
}
step_x264() {
  local as="$CC"; [ "$ABI" = x86_64 ] && as=nasm
  rm -rf "$OBJ/x264"; mkdir -p "$OBJ/x264"; cd "$OBJ/x264"
  AS="$as" "$SRC/x264/configure" --prefix="$P" --host="${TRIPLE/arm-/armv7a-}" --cross-prefix="$TC/bin/llvm-" --sysroot="$TC/sysroot" \
    --enable-static --enable-pic --disable-cli --disable-opencl --bit-depth=all --chroma-format=all --extra-cflags="$CFLAGS" --extra-ldflags="$PAGE"
  make -j "$J" install-lib-static
}
step_x265() {
  # x265 assembles .S files by calling the C++ compiler directly, which only works with the
  # triple-specific NDK wrappers. "Linux" also turns on its run-time DotProd / I8MM / SVE detection.
  local common=(-G Ninja -DCMAKE_SYSTEM_NAME=Linux -DCMAKE_SYSTEM_PROCESSOR="$CPUFAM" -DCMAKE_C_COMPILER="$CC" -DCMAKE_CXX_COMPILER="$CXX"
    -DCMAKE_AR="$AR" -DCMAKE_RANLIB="$RANLIB" -DCMAKE_BUILD_TYPE=Release -DCMAKE_INSTALL_PREFIX="$P" -DCMAKE_POSITION_INDEPENDENT_CODE=ON
    -DCMAKE_POLICY_VERSION_MINIMUM=3.5 -DENABLE_PIC=ON -DENABLE_SHARED=OFF -DENABLE_CLI=OFF -DENABLE_LIBNUMA=OFF -DENABLE_HDR10_PLUS=OFF)
  [ "$ABI" = armeabi-v7a ] && common+=(-DENABLE_ASSEMBLY=OFF)
  [ "$ABI" = x86_64 ] && common+=(-DNASM_EXECUTABLE="$HOSTP/bin/nasm" -DCMAKE_ASM_NASM_COMPILER="$HOSTP/bin/nasm")
  rm -rf "$OBJ/x265-10" "$OBJ/x265-8"
  "$CMAKE" -S "$SRC/x265/source" -B "$OBJ/x265-10" "${common[@]}" -DHIGH_BIT_DEPTH=ON -DEXPORT_C_API=OFF -DMAIN12=OFF
  "$CMAKE" --build "$OBJ/x265-10" -j "$J"
  "$CMAKE" -S "$SRC/x265/source" -B "$OBJ/x265-8" "${common[@]}" -DLINKED_10BIT=ON -DEXTRA_LIB="$OBJ/x265-10/libx265.a"
  "$CMAKE" --build "$OBJ/x265-8" -j "$J"
  mkdir -p "$P/lib"; rm -f "$P/lib/libx265.a"
  printf 'CREATE %s\nADDLIB %s\nADDLIB %s\nSAVE\nEND\n' "$P/lib/libx265.a" "$OBJ/x265-8/libx265.a" "$OBJ/x265-10/libx265.a" | "$AR" -M
  cp "$SRC/x265/source/x265.h" "$OBJ/x265-8/x265_config.h" "$P/include/"
  cat > "$P/lib/pkgconfig/x265.pc" <<PC
prefix=$P
Name: x265
Description: H.265/HEVC encoder
Version: 4.2
Libs: -L$P/lib -lx265 -lc++_shared -lm -ldl
Cflags: -I$P/include
PC
}
step_svtav1() {
  [ "$ABI" = armeabi-v7a ] && return 0
  local a=(); [ "$ABI" = x86_64 ] && a+=(-DCMAKE_ASM_NASM_COMPILER="$HOSTP/bin/nasm")
  cmi "$SRC/svtav1" "$OBJ/svtav1" -DBUILD_APPS=OFF -DBUILD_TESTING=OFF -DSVT_AV1_LTO=OFF -DENABLE_AVX512=OFF "${a[@]}"
}
step_dav1d() { ms "$SRC/dav1d" "$OBJ/dav1d" -Denable_tools=false -Denable_tests=false -Denable_examples=false; }
step_libvpx() {
  # libvpx converts its 32-bit ARM assembly with a Perl script; some distributions package FindBin separately.
  if ! perl -MFindBin -e1 2>/dev/null; then
    mkdir -p "$HOSTP/perl"
    printf 'package FindBin;\nuse Cwd ();\nuse File::Basename ();\nuse Exporter ();\nour @ISA=("Exporter"); our @EXPORT_OK=qw($Bin $RealBin $Script);\nour $Bin=Cwd::abs_path(File::Basename::dirname($0)); our $RealBin=$Bin; our $Script=File::Basename::basename($0);\n1;\n' > "$HOSTP/perl/FindBin.pm"
    export PERL5LIB="$HOSTP/perl${PERL5LIB:+:$PERL5LIB}"
  fi
  local tgt as="$CC -c" x=()
  case "$ABI" in arm64-v8a) tgt=arm64-android-gcc;; x86_64) tgt=x86_64-android-gcc; x=(--as=nasm);; armeabi-v7a) tgt=armv7-android-gcc;; esac
  rm -rf "$OBJ/libvpx"; mkdir -p "$OBJ/libvpx"; cd "$OBJ/libvpx"
  AS="$as" LD="$CC" "$SRC/libvpx/configure" --prefix="$P" --target=$tgt --enable-pic --disable-examples --disable-tools --disable-docs \
    --disable-unit-tests --enable-vp8 --enable-vp9 --enable-vp9-highbitdepth --disable-realtime-only --enable-runtime-cpu-detect \
    --enable-postproc --disable-webm-io --disable-libyuv --extra-cflags="$CFLAGS" "${x[@]}"
  sed -i -E 's#(cfg = ").*(";)#\1libvpx 1.17.0\2#' vpx_config.c
  make -j "$J" install
}
step_opus() { cmi "$SRC/opus" "$OBJ/opus" -DOPUS_BUILD_PROGRAMS=OFF -DOPUS_BUILD_TESTING=OFF; }
step_ogg() { cmi "$SRC/ogg" "$OBJ/ogg" -DBUILD_TESTING=OFF -DINSTALL_DOCS=OFF; }
step_vorbis() { cmi "$SRC/vorbis" "$OBJ/vorbis" -DBUILD_TESTING=OFF -DOGG_INCLUDE_DIR="$P/include" -DOGG_LIBRARY="$P/lib/libogg.a"; }
step_lame() {
  rm -rf "$OBJ/lame"; mkdir -p "$OBJ/lame"; cd "$OBJ/lame"
  "$SRC/lame/configure" --prefix="$P" --host=${TRIPLE} --enable-static --disable-shared --disable-frontend --disable-decoder --with-pic
  make -j "$J" install
}
step_libwebp() {
  cmi "$SRC/libwebp" "$OBJ/libwebp" -DWEBP_BUILD_ANIM_UTILS=OFF -DWEBP_BUILD_CWEBP=OFF -DWEBP_BUILD_DWEBP=OFF -DWEBP_BUILD_GIF2WEBP=OFF \
    -DWEBP_BUILD_IMG2WEBP=OFF -DWEBP_BUILD_VWEBP=OFF -DWEBP_BUILD_WEBPINFO=OFF -DWEBP_BUILD_WEBPMUX=OFF -DWEBP_BUILD_EXTRAS=OFF -DWEBP_BUILD_LIBWEBPMUX=ON
}
step_zimg() {
  rm -rf "$OBJ/zimg"; cp -r "$SRC/zimg" "$OBJ/zimg"; cd "$OBJ/zimg"; ./autogen.sh
  ./configure --prefix="$P" --host=${TRIPLE} --enable-static --disable-shared --with-pic
  make -j "$J" install
}
step_vmaf() { ms "$SRC/vmaf/libvmaf" "$OBJ/vmaf" -Denable_tests=false -Denable_docs=false -Denable_tools=false -Dbuilt_in_models=true -Denable_asm=$([ "$ABI" = armeabi-v7a ] && echo false || echo true); }
step_vidstab() { cmi "$SRC/vidstab" "$OBJ/vidstab" -DUSE_OMP=OFF -DSSE2_FOUND=$([ "$ABI" = x86_64 ] && echo ON || echo OFF); }
step_expat() { cmi "$SRC/expat/expat" "$OBJ/expat" -DEXPAT_BUILD_TOOLS=OFF -DEXPAT_BUILD_EXAMPLES=OFF -DEXPAT_BUILD_TESTS=OFF -DEXPAT_SHARED_LIBS=OFF -DEXPAT_BUILD_DOCS=OFF; }
step_freetype() { ms "$SRC/freetype" "$OBJ/freetype" -Dharfbuzz=disabled -Dbrotli=disabled -Dbzip2=disabled -Dpng=disabled -Dzlib=internal; }
step_harfbuzz() { ms "$SRC/harfbuzz" "$OBJ/harfbuzz" -Dfreetype=enabled -Dglib=disabled -Dgobject=disabled -Dcairo=disabled -Dicu=disabled -Dtests=disabled -Ddocs=disabled -Dutilities=disabled -Dbenchmark=disabled -Dintrospection=disabled; }
step_fribidi() { ms "$SRC/fribidi" "$OBJ/fribidi" -Ddocs=false -Dbin=false -Dtests=false; }
step_fontconfig() { ms "$SRC/fontconfig" "$OBJ/fontconfig" -Ddoc=disabled -Dtests=disabled -Dtools=disabled -Dnls=disabled -Dcache-build=disabled -Diconv=disabled; }
step_libass() { ms "$SRC/libass" "$OBJ/libass" -Dfontconfig=enabled -Dasm=$([ "$ABI" = arm64-v8a ] && echo enabled || echo disabled) -Dlibunibreak=disabled -Dtest=disabled -Dcompare=disabled -Dprofile=disabled; }
step_ffmpeg() {
  cd "$SRC/ffmpeg"
  for p in "$ROOT"/native/patches/ffmpeg-*.patch; do
    [ -e "$p" ] || continue
    git apply --check "$p" 2>/dev/null && git apply "$p" && echo "applied $(basename "$p")" || git apply --check -R "$p"
  done
  # libstdc++ is libc++ on Android
  sed -i 's/-lstdc++/-lc++_shared/g' "$P"/lib/pkgconfig/*.pc
  for pc in libvmaf zimg harfbuzz; do
    grep -q 'c++_shared' "$P/lib/pkgconfig/$pc.pc" || sed -i 's/^Libs:.*/& -lc++_shared -lm/' "$P/lib/pkgconfig/$pc.pc"
  done
  rm -rf "$OBJ/ffmpeg"; mkdir -p "$OBJ/ffmpeg"; cd "$OBJ/ffmpeg"
  local svt=--enable-libsvtav1 x=(); [ "$ABI" = armeabi-v7a ] && svt=
  [ "$ABI" = x86_64 ] && x=(--x86asmexe="$HOSTP/bin/nasm")
  "$SRC/ffmpeg/configure" --prefix="$P" --target-os=android $FFARCH --enable-cross-compile \
    --cross-prefix="$TC/bin/llvm-" --cc="$CC" --cxx="$CXX" --ld="$CC" --sysroot="$TC/sysroot" --pkg-config=pkg-config --pkg-config-flags=--static \
    --enable-shared --disable-static --enable-pic --enable-gpl --disable-autodetect --disable-doc --disable-debug --disable-ffplay \
    --disable-network --disable-indevs --disable-outdevs --disable-vulkan --enable-zlib --enable-jni --enable-mediacodec \
    --enable-libx264 --enable-libx265 $svt --enable-libdav1d --enable-libvpx --enable-libopus --enable-libvorbis --enable-libmp3lame \
    --enable-libwebp --enable-libzimg --enable-libvmaf --enable-libvidstab --enable-libfreetype --enable-libharfbuzz --enable-libfribidi \
    --enable-libfontconfig --enable-libass --enable-indev=lavfi \
    --extra-libs="-lm" --extra-cflags="$CFLAGS -I$P/include" --extra-ldflags="$LDFLAGS -L$P/lib" "${x[@]}" || { tail -40 ffbuild/config.log; exit 1; }
  # Do not ship the build machine's directory names inside the libraries.
  sed -i -E '/#define FFMPEG_CONFIGURATION/{s#--(prefix|cross-prefix|cc|cxx|ld|sysroot|x86asmexe|extra-cflags|extra-ldflags)=('"'"'[^'"'"']*'"'"'|[^ "]*) ?##g}' config.h
  ! grep -q "$HOME" config.h
  make -j "$J"; make install
}
step_package() {
  local d="$ROOT/app/src/main/jniLibs/$ABI"; mkdir -p "$d"
  for l in avutil swresample swscale avcodec avformat avfilter avdevice; do cp -L "$P/lib/lib$l.so" "$d/"; done
  # The CLI programs ship as lib*.so so the installer extracts them somewhere we are allowed to exec.
  cp "$P/bin/ffmpeg" "$d/libffmpeg_cli.so"; cp "$P/bin/ffprobe" "$d/libffprobe_cli.so"
  cp "$TC/sysroot/usr/lib/$TRIPLE/libc++_shared.so" "$d/"
  "$STRIP" --strip-unneeded "$d"/*.so
  for f in "$d"/*.so; do
    al=$("$TC/bin/llvm-readelf" -lW "$f" | awk '/LOAD/{print $NF}' | sort -u | tr '\n' ' ')
    printf '%-24s %9d bytes  LOAD align %s\n' "$(basename "$f")" "$(stat -c %s "$f")" "$al"
  done
}

STEPS="nasm x264 x265 svtav1 dav1d libvpx opus ogg vorbis lame libwebp zimg vmaf vidstab expat freetype harfbuzz fribidi fontconfig libass ffmpeg package"
[ -n "$ONLY" ] && STEPS="$ONLY"
go=1; [ -n "$FROM" ] && go=0
for s in $STEPS; do
  [ "$s" = "$FROM" ] && go=1
  [ $go = 1 ] || continue
  [ -z "$ONLY$FROM" ] && [ "$s" != package ] && [ -e "$OBJ/.done-$s" ] && continue
  t0=$(date +%s); echo ">> $ABI $s"
  set +e; ( set -e; "step_$s" ) > "$LOG/$s.log" 2>&1; rc=$?; set -e
  if [ $rc = 0 ]; then touch "$OBJ/.done-$s"; echo "   ok $(( $(date +%s)-t0 ))s"
  else echo "FAILED $ABI $s"; tail -25 "$LOG/$s.log" | cut -c1-240; exit 1; fi
done
[ -e "$LOG/package.log" ] && cat "$LOG/package.log"
echo "BUILD_DONE $ABI"

<p align="center">
  <img src="docs/icon-512.png" width="120" alt="Codeclyra logo: free video converter and video compressor for Android">
</p>

<h1 align="center">Codeclyra: Video Converter, Video Compressor &amp; Audio Converter for Android</h1>

<p align="center"><b>Convert, compress, cut and join videos and music on your phone.</b><br>
Free and open source. No ads, no watermark, no account, no upload. Powered by FFmpeg 9.1.</p>

<p align="center">
  <a href="https://github.com/riyadmondol2006/Codeclyra/releases/latest"><img src="https://img.shields.io/github/v/release/riyadmondol2006/Codeclyra?label=download&amp;color=1FA67A" alt="Latest release"></a>
  <a href="https://github.com/riyadmondol2006/Codeclyra/releases"><img src="https://img.shields.io/github/downloads/riyadmondol2006/Codeclyra/total?color=1FA67A" alt="Downloads"></a>
  <a href="https://github.com/riyadmondol2006/Codeclyra/actions/workflows/release.yml"><img src="https://github.com/riyadmondol2006/Codeclyra/actions/workflows/release.yml/badge.svg" alt="Build"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-GPL--3.0-blue" alt="GPL-3.0 license"></a>
  <img src="https://img.shields.io/badge/Android-7.0%2B-3DDC84?logo=android&amp;logoColor=white" alt="Android 7.0 or newer">
  <img src="https://img.shields.io/badge/FFmpeg-9.1-007808?logo=ffmpeg&amp;logoColor=white" alt="FFmpeg 9.1">
</p>

**Codeclyra** is a free **video converter**, **video compressor** and **audio converter** for Android. It changes videos
to **MP4, MKV, MOV, WebM, AVI** and 11 more formats, turns **video into MP3**, makes files small enough for WhatsApp,
Discord or email, and cuts, joins, crops and repairs them. Everything runs on the phone itself, using its video chip
where that is faster, so your files are never uploaded anywhere.

[**⬇ Download the latest APK**](https://github.com/riyadmondol2006/Codeclyra/releases/latest) · [Website](https://riyadmondol2006.github.io/Codeclyra/) · [All features](docs/FEATURES.md)

| Compress | Compare first | Queue | Convert |
|:---:|:---:|:---:|:---:|
| <img src="docs/screenshots/compress-video-android.webp" width="200" alt="Compress a video on Android by quality, file size or bitrate"> | <img src="docs/screenshots/compare-before-after-video-compression.webp" width="200" alt="Before and after slider: 44.2 MB video becomes 8.8 MB, quality 93 of 100"> | <img src="docs/screenshots/batch-video-compressor-queue.webp" width="200" alt="Batch video compression queue with progress and saved space"> | <img src="docs/screenshots/video-converter-mp4-mkv-webm.webp" width="200" alt="Convert video to MP4, MKV, MOV, WebM, AVI or 3GP"> |
| Cut video | Cut audio | All tools, dark mode | Choose files |
| <img src="docs/screenshots/cut-video-trimmer.webp" width="200" alt="Cut a video with frame-exact start and end"> | <img src="docs/screenshots/cut-audio-mp3-ringtone.webp" width="200" alt="Cut an MP3 on its waveform, for example for a ringtone"> | <img src="docs/screenshots/codeclyra-dark-mode.webp" width="200" alt="Codeclyra tools and recent results in dark mode"> | <img src="docs/screenshots/choose-videos-to-convert.webp" width="200" alt="Choose several videos to compress at once"> |

## Features

- **Smart video compression.** Codeclyra tries short samples of your video, measures how visible the loss is (VMAF, the
  method Netflix published), and picks the smallest file that still looks the way you chose. Compare before and after
  with a slider before you start.
- **Fit a file size.** Compress a video to 8, 10, 16 or 25 MB, or any size you type, for upload limits.
- **Convert video** to MP4, MKV, MOV, WebM, AVI, WMV, FLV, F4V, 3GP, M4V, MPG, MPEG, VOB, TS, MTS and M2TS, with
  H.264, H.265 (HEVC), AV1, VP9, VP8, MPEG-4, Xvid, DivX, MPEG-2, WMV, ProRes and more.
- **Convert audio** and **extract audio from video** to MP3, M4A, AAC, OGG, Opus, FLAC, WAV, WMA, AC3 and more. Make
  ringtones (M4R) and audiobooks (M4B).
- **Edit without re-encoding.** Cut or join matching videos in seconds with no loss of quality.
- **Fast.** Reads and writes with the phone's hardware decoder and encoder and falls back to software by itself. On a
  Pixel 6, eight seconds of 4K are done in about 4 seconds.
- **HDR stays HDR**, or becomes normal colour without looking washed out.
- **Keeps the capture date and GPS position**, so your gallery stays in order. Or removes them before you share.
- **Works in the background.** Queue, pause and resume. A long conversion that Android interrupts continues where it
  stopped.
- **Batch processing** without a limit, conversion profiles, and presets for chat apps, stories, TV and old players.
- **Private.** No ads, no analytics, no account. The internet is used for one thing: looking for a new version.
- **Updates itself** from this page's releases, after checking the file and its signature.
- **13 languages:** English, Arabic, Bengali, French, German, Hindi, Indonesian, Italian, Persian, Portuguese, Russian,
  Spanish and Turkish.

### All tools

| Video | Audio | Files |
|---|---|---|
| Compress | Convert audio | File details |
| Convert | Video to audio (MP3) | Edit tags and cover picture |
| Cut, split into parts | Cut audio, make ringtones | Repair files that will not play or seek |
| Join: in sequence, side by side, grid, crossfade | Join audio | Your own FFmpeg command |
| Crop, rotate, flip, resize up to 8K | Remove noise, even loudness | |
| Slow motion, fast forward, reverse | Remove silence, fades | |
| Steady shaky video, reduce noise | Add or mix music | |
| Subtitles as a track or drawn on the picture | | |
| Watermark, GIF and WebP, save frames as photos | | |

## Download and install

1. Open the [**latest release**](https://github.com/riyadmondol2006/Codeclyra/releases/latest) and download the
   file that ends in **`arm64-v8a.apk`**. It suits almost every phone since 2017. If it does not install, take
   `universal.apk`.
2. Open the file and allow your browser or file manager to install apps.
3. From then on the app tells you about new versions and installs them itself.

Needs Android 7.0 or newer. Checksums are in `SHA256SUMS.txt` of each release.

## Questions

**How do I compress a video on Android without losing quality?** Open *Compress*, choose the video, leave *Smart* on and
pick *Looks identical* or *Great*. The app measures the result and shows the size before you start.

**How do I convert a video to MP3?** Open *Video to audio*, choose the video and MP3. If the sound already has the
right format, it can be copied without any loss.

**How do I send a large video on WhatsApp, Discord or by email?** Open *Compress*, choose *File size* and tap the limit
of the service.

**Is it really free?** Yes. No ads, no purchases, no watermark, no length limit.

**Are my videos uploaded?** No. All work happens on the phone, and it works in flight mode. See [PRIVACY.md](PRIVACY.md).

**Why is it not on Google Play?** Apps from there may not update themselves. For now this page is the only source.

**Why is there a "command" tool?** It runs the full FFmpeg on your phone, for people who know what they want.

## Build from source

```bash
native/fetch.sh                 # downloads the pinned sources of FFmpeg and its codecs, about 1 GB
native/build.sh arm64-v8a       # also armeabi-v7a and x86_64
./gradlew :app:assembleDebug    # app/build/outputs/apk/debug
./gradlew :app:testDebugUnitTest
```

Needs Linux, JDK 21 or newer, Android SDK 37.2, NDK 30.0.16248370, CMake 4.1.2, meson 1.11, ninja, autotools and gperf.
To skip the native build, download the three `.tar.xz` files of the newest `native-…`
[pre-release](https://github.com/riyadmondol2006/Codeclyra/releases) and unpack them in `app/src/main/jniLibs/`.

Every push to `main` is tested, signed and published by [release.yml](.github/workflows/release.yml);
[docs/RELEASING.md](docs/RELEASING.md) explains how.

| Folder | What is in it |
|---|---|
| `app/…/media/` | Formats, codecs and the description of a job |
| `app/…/engine/` | Turns a job into FFmpeg commands, runs them, searches for the smart settings |
| `app/…/service/` | Queue, foreground service, notifications |
| `app/…/ui/` | Screens (Kotlin, Jetpack Compose, Material 3) |
| `app/…/update/` | Looking for, checking and installing new versions |
| `app/src/main/cpp/` | A small launcher that starts FFmpeg as its own process |
| `native/` | Build scripts and four patches for FFmpeg: GPS position in MP4, 10-bit video through the hardware encoder and decoder, exact cuts in camcorder files |

## Contributing

Bug reports, ideas, translations and pull requests are welcome: see [CONTRIBUTING.md](CONTRIBUTING.md).
If Codeclyra helps you, a ⭐ helps other people find it.

## License

Codeclyra is free software under the **GNU General Public License v3.0** ([LICENSE](LICENSE)). It contains FFmpeg, x264,
x265, SVT-AV1 and others, listed in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md). The screenshots show scenes from
*Big Buck Bunny*, © Blender Foundation, [CC BY 3.0](https://creativecommons.org/licenses/by/3.0/).
Developer: [riyadm](https://github.com/riyadmondol2006).

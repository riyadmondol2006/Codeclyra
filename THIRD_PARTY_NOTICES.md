# Third-party notices

Codeclyra is licensed under the GNU General Public License v3.0 (see [LICENSE](LICENSE)). The app contains these
components. The list is also in the app under *About › Open source licenses*.

| Component | Licence |
|---|---|
| [FFmpeg 9.1](https://ffmpeg.org) | GPL-2.0-or-later |
| [x264](https://www.videolan.org/developers/x264.html) | GPL-2.0-or-later |
| [x265 4.2](https://bitbucket.org/multicoreware/x265_git) | GPL-2.0-or-later |
| [SVT-AV1 4.3.0](https://gitlab.com/AOMediaCodec/SVT-AV1) | BSD-3-Clause-Clear |
| [dav1d 1.5.5](https://code.videolan.org/videolan/dav1d) | BSD-2-Clause |
| [libvpx 1.17.0](https://chromium.googlesource.com/webm/libvpx) | BSD-3-Clause |
| [Opus 1.6.1](https://opus-codec.org) | BSD-3-Clause |
| [LAME 4.1](https://lame.sourceforge.io) | LGPL-2.0-or-later |
| [libvorbis 1.3.7, libogg 1.3.6](https://xiph.org/vorbis/) | BSD-3-Clause |
| [libwebp 1.6.0](https://github.com/webmproject/libwebp) | BSD-3-Clause |
| [VMAF 3.2.1](https://github.com/Netflix/vmaf) | BSD-2-Clause-Patent |
| [zimg 3.0.6](https://github.com/sekrit-twc/zimg) | WTFPL |
| [vid.stab 1.1.2](https://github.com/georgmartius/vid.stab) | GPL-2.0-or-later |
| [libass 0.17.5](https://github.com/libass/libass) | ISC |
| [FreeType 2.15.0](https://freetype.org) | FTL |
| [HarfBuzz 15.2.0](https://github.com/harfbuzz/harfbuzz) | MIT |
| [FriBidi 1.0.18](https://github.com/fribidi/fribidi) | LGPL-2.1-or-later |
| [Fontconfig 2.18.4](https://www.freedesktop.org/wiki/Software/fontconfig/) | MIT |
| [Expat 2.11.0](https://github.com/libexpat/libexpat) | MIT |
| [AndroidX, Jetpack Compose, Media3](https://github.com/androidx) | Apache-2.0 |
| [Kotlin, kotlinx](https://kotlinlang.org) | Apache-2.0 |
| [Material Symbols](https://fonts.google.com/icons) | Apache-2.0 |
| [Hanken Grotesk](https://fonts.google.com/specimen/Hanken+Grotesk) | OFL-1.1 |

FFmpeg is built with `--enable-gpl` and contains x264, x265 and vid.stab, so its libraries are GPL-2.0-or-later. They run as
their own process. The exact versions, patches and build options are in [`native/`](native), which together with the
sources that `native/fetch.sh` downloads is the complete source code of the libraries in the app.

Some video and audio formats are covered by patents in some countries. Whoever distributes builds of this app is
responsible for the rules that apply there.

The name and logo of Codeclyra are original work and are published under the same licence as the app. Product names in the app and its
documents belong to their owners and are used only to describe what works with what.

Screenshots in this repository show *Big Buck Bunny*, © 2008 Blender Foundation, <https://peach.blender.org>, licensed under
[CC BY 3.0](https://creativecommons.org/licenses/by/3.0/).

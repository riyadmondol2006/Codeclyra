# Features of Codeclyra

Everything the app can do, and how it was tested. *Device* is a real conversion on a Pixel 6 (`EngineTest`), *unit* is a
test on the computer, *screen* was used by hand. *Not on a phone yet* marks what has only run on the computer.

## Video

| Feature | Details | Tested |
|---|---|---|
| File types | MP4, MKV, MOV, WebM, AVI, WMV, FLV, F4V, 3GP, M4V, MPG, MPEG, VOB, TS, MTS, M2TS | device: every type with every codec it offers |
| Codecs | H.264, H.265 (HEVC), AV1, VP9, VP8, MPEG-4, Xvid, DivX, MPEG-2, MPEG-1, WMV1, WMV2, FLV1, H.263, ProRes, or keep the original | device |
| H.264 profiles | Baseline, Main, High, High level 4.2 | unit, screen |
| **Smart compression** | Encodes short samples, measures how visible the loss is (VMAF), and picks the strongest setting that still reaches the chosen quality | device, unit |
| **Preview** | Before and after with a slider, score and size, before converting | screen |
| Fixed quality, bitrate or file size | 8, 10, 16, 25 MB or any size; encodes twice and repeats until it fits | device, unit |
| **Keeps the original** | when compressing would not make it smaller | unit |
| Encoder | The phone's video chip or software, with a return to software when the chip fails | device |
| Reads with the **decoder chip** | 8 and 10 bits; falls back to software and keeps finished pieces when the chip fails | device: every picture compared with the software decoder, for H.264, HEVC, HDR, VP9, turned, cut and variable frame rate clips |
| Size | 144p to 8K, or any size with the shape kept | device, unit |
| Frame rate | 10 to 300, or any | device, unit |
| Rotate, flip, crop, aspect ratio | with bars, blurred background, zoom or stretch | device |
| **HDR** | Kept, also by the hardware encoder, or turned into standard colour | device |
| Cut | Several parts, frame steps, zoom; exact, or without re-encoding | device, screen |
| Exact cuts in camcorder files | MTS, M2TS, TS | device |
| Split into parts | For stories and status updates | device |
| Join | In sequence, side by side, top and bottom, grid, crossfade; music, volume, shortening or muting single clips; without re-encoding when the files match | device |
| Speed | Slow motion, fast forward, reverse, with the pitch kept if wanted | device |
| Steady shaky video, reduce noise, deinterlace | | device |
| Subtitles | As tracks or drawn on the picture; files in Turkish, Arabic and other old encodings; DVD subtitles are copied | device; encodings and DVD subtitles: unit, not on a phone yet |
| Several audio tracks | Choose, add your own, name them and set their language | device; names: unit, not on a phone yet |
| Watermark | Text or picture | device |
| GIF and animated WebP, save frames as photos | | device |

## Audio

| Feature | Details | Tested |
|---|---|---|
| File types | MP3, M4A, AAC, OGG, Opus, FLAC, WAV, WMA, AC3, MP2, MKA, MP4, M4B audiobooks, M4R ringtones | device |
| Codecs | AAC, MP3, Opus, Vorbis, FLAC, ALAC, AC3, E-AC-3, MP2, WMA, PCM | device |
| Settings | Constant or variable bitrate up to 640 kbps, 8 to 96 kHz, mono to 7.1; only what the codec takes is offered | device; limits: unit |
| Video to audio | Copies the sound without loss when the format allows | device |
| Cut on a waveform, join with crossfade | | device, screen |
| Remove noise, even loudness, remove silence, fades | | device |
| Tags and cover picture | Title, artist, album, genre and six more | device |

## Around it

| Feature | Details | Tested |
|---|---|---|
| Queue and batch | No limit; shared settings, name prefix, a percentage of each original | unit |
| Background work | Notification with progress, pause and resume, Live Update on Android 16 | device, screen |
| **Continues after an interruption** | Long videos are saved in 20 second pieces | device: 3000 of 3000 frames after being stopped half way |
| **Keeps the capture date and GPS position** | or removes the position, or all tags | device |
| Profiles and presets | Your own, and ready ones for chat apps, email, stories, TV, old players and video editing | screen |
| Repair | Files that will not play or seek | device |
| File details, FFmpeg command | | device |
| Opens unusual files | Raw .h264, DAV, DAT, MOD, MXF and others through *Browse* | unit, only .h264 and WebM |
| Results | Play, compare, share, rename, search, sort, delete; delete the originals together | screen |
| Save location | Any folder, SD card, or next to the original | unit |
| Shared files and app shortcuts | Send a file to Codeclyra from any app | screen |
| Updates | Finds, checks and installs new versions | screen |
| 13 languages, light and dark | | screen |
| 32-bit phones | All but the AV1 encoder, which needs 64 bits | run on a Pixel 6 before the last FFmpeg change |

## What it leaves out

- H.265 in MPG, MPEG and VOB files, where even FFmpeg does not always find it again.
- Blu-ray subtitles (PGS) in MP4, which has no place for them. Use MKV.
- MPEG-1 has nothing below 23.98 frames per second, so pictures are repeated there.

## Measurements

On a Pixel 6, inside the app, with hardware HEVC encoding. "Software decoding" is the same work without the decoder chip. The
slower numbers were taken while other apps used the phone:

| Clip | Software decoding | Codeclyra |
|---|---|---|
| 4K, 8 seconds, same size | 11.9 to 17.4 s | 4.0 to 4.2 s |
| 4K, 8 seconds, to 720p | 14.1 to 24.1 s | 4.0 to 5.4 s |
| 4K 10-bit HDR, 4 seconds, same size | 6.5 to 10.6 s | 5.7 to 6.5 s |
| 1080p, 10 seconds, same size | 3.2 to 5.3 s | 1.7 to 1.8 s |

Finding the smart settings for the 4K clip takes 44 seconds.

Encoders on their own, 1080p, synthetic video with noise:

| Encoder | Frames per second |
|---|---|
| HEVC, hardware | 110 |
| H.264, hardware | 103 |
| AV1, SVT-AV1 preset 9 | 38 |
| H.264, x264 fast | 22 |
| HEVC, x265 fast | 10 |
| VP9, libvpx | 6 |

Smart mode with a target of 93 on ten seconds of Big Buck Bunny (30.7 MB): hardware HEVC gave 10.3 MB, after a
predicted 10.0 MB. AV1 was predicted at 5.7 MB and x265 at 5.9 MB.

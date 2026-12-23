package com.riyadm.codeclyra.ui

import androidx.annotation.StringRes
import com.riyadm.codeclyra.R
import com.riyadm.codeclyra.media.ACodec
import com.riyadm.codeclyra.media.AudioOpts
import com.riyadm.codeclyra.media.Container
import com.riyadm.codeclyra.media.EncoderPref
import com.riyadm.codeclyra.media.FitMode
import com.riyadm.codeclyra.media.Kind
import com.riyadm.codeclyra.media.RateMode
import com.riyadm.codeclyra.media.SpeedPreset
import com.riyadm.codeclyra.media.VCodec
import com.riyadm.codeclyra.media.VideoOpts

/** Ready-made options for a purpose, so nobody has to know which codec an old television plays. */
class Preset(@param:StringRes val title: Int, @param:StringRes val hint: Int, val container: Container, private val maxShortSide: Int = 0, private val video: VideoOpts = VideoOpts(), val audio: AudioOpts = AudioOpts()) {
    /** Limits the resolution but never enlarges a small picture. */
    fun video(sourceShortSide: Int, encoder: EncoderPref): VideoOpts =
        video.copy(shortSide = if (maxShortSide == 0 || sourceShortSide in 1..maxShortSide) 0 else maxShortSide, encoder = if (video.encoder == EncoderPref.AUTO) encoder else video.encoder)

    companion object {
        private val all = listOf(
            Preset(R.string.preset_chat, R.string.preset_chat_hint, Container.MP4, 720, VideoOpts(codec = VCodec.H264, rate = RateMode.TARGET_SIZE, targetBytes = 16_000_000, speed = SpeedPreset.VERYFAST), AudioOpts(codec = ACodec.AAC, bitrateKbps = 96)),
            Preset(R.string.preset_mail, R.string.preset_mail_hint, Container.MP4, 720, VideoOpts(codec = VCodec.H264, rate = RateMode.TARGET_SIZE, targetBytes = 24_000_000, speed = SpeedPreset.VERYFAST), AudioOpts(codec = ACodec.AAC, bitrateKbps = 96)),
            Preset(R.string.preset_story, R.string.preset_story_hint, Container.MP4, 0, VideoOpts(codec = VCodec.H264, quality = 80, customWidth = 1080, customHeight = 1920, aspectW = 9, aspectH = 16, fit = FitMode.BLUR), AudioOpts(codec = ACodec.AAC)),
            Preset(R.string.preset_tv, R.string.preset_tv_hint, Container.MP4, 1080, VideoOpts(codec = VCodec.H264, quality = 80), AudioOpts(codec = ACodec.AAC, channels = 2)),
            Preset(R.string.preset_old_tv, R.string.preset_old_tv_hint, Container.AVI, 480, VideoOpts(codec = VCodec.XVID, quality = 85), AudioOpts(codec = ACodec.MP3, bitrateKbps = 192, sampleRate = 48000)),
            Preset(R.string.preset_old_phone, R.string.preset_old_phone_hint, Container.GP3, 240, VideoOpts(codec = VCodec.MPEG4, quality = 75), AudioOpts(codec = ACodec.AAC, bitrateKbps = 64)),
            Preset(R.string.preset_archive, R.string.preset_archive_hint, Container.MKV, 0, VideoOpts(codec = VCodec.AV1, encoder = EncoderPref.SOFTWARE, rate = RateMode.SMART, smartScore = 95, speed = SpeedPreset.MEDIUM)),
            Preset(R.string.preset_editing, R.string.preset_editing_hint, Container.MOV, 0, VideoOpts(codec = VCodec.PRORES, quality = 75), AudioOpts(codec = ACodec.PCM)),
            Preset(R.string.preset_music, R.string.preset_music_hint, Container.MP3, audio = AudioOpts(codec = ACodec.MP3, bitrateKbps = 320)),
            Preset(R.string.preset_voice, R.string.preset_voice_hint, Container.M4A, audio = AudioOpts(codec = ACodec.AAC, bitrateKbps = 64, channels = 1, normalize = true)),
            Preset(R.string.preset_lossless, R.string.preset_lossless_hint, Container.FLAC, audio = AudioOpts(codec = ACodec.FLAC)),
        )

        fun of(kind: Kind) = all.filter { it.container.kind == kind && (it.video.codec == null || it.video.codec in it.container.video) }
    }
}

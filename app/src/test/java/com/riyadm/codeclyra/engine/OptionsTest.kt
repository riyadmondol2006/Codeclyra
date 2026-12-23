package com.riyadm.codeclyra.engine

import com.riyadm.codeclyra.media.*
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.Charset

/** Options that have to arrive on the command line, and the ones an encoder would refuse. */
class OptionsTest {
    private fun spec(c: Container = Container.MP4, v: VideoOpts = VideoOpts(), a: AudioOpts = AudioOpts(), t: TrackOpts = TrackOpts(), tool: Tool = Tool.CONVERT, inputs: List<InputRef> = listOf(ref()), merge: MergeOpts = MergeOpts()) = JobSpec(tool, inputs, c, v, a, t, merge = merge)
    private fun args(s: JobSpec, vararg i: MediaInfo, caps: Caps = Caps()) = planner(s, *i, caps = caps).plan().steps.last().args
    private val clip = info(video(), audio())
    private val phone = Caps(mapOf(VCodec.H264 to HwEncoder(VCodec.H264, "c2.hw.avc", 4096, 2176)))

    @Test
    fun h264Profiles() {
        fun of(p: H264Profile, e: EncoderPref = EncoderPref.AUTO, caps: Caps = phone) = planner(spec(v = VideoOpts(codec = VCodec.H264, h264 = p, encoder = e)), info(video(), audio(), ms = 5000), caps = caps).plan().steps.last().args
        assertEquals("the chip does the usual profile", "h264_mediacodec", of(H264Profile.HIGH).after("-c:v"))
        of(H264Profile.BASELINE).let { assertEquals("a lower one must be exact", "libx264" to "baseline", it.after("-c:v") to it.after("-profile:v")); assertNull(it.after("-level")) }
        assertEquals("main", of(H264Profile.MAIN).after("-profile:v"))
        of(H264Profile.HIGH_42).let { assertEquals("high" to "4.2", it.after("-profile:v") to it.after("-level")) }
        of(H264Profile.BASELINE, EncoderPref.HARDWARE).let { assertEquals("the chip, if insisted on", "h264_mediacodec" to "baseline", it.after("-c:v") to it.after("-profile:v")) }
    }

    @Test
    fun soundSettingsAnEncoderKnows() {
        fun sound(c: Container, a: AudioOpts, src: StreamInfo = audio(0)) = args(spec(c, a = a, tool = Tool.CONVERT_AUDIO), info(src))
        assertNull("Opus has no 44100 Hz", sound(Container.OPUS, AudioOpts(sampleRate = 44100)).after("-ar:a:0"))
        assertNull("MP3 stops at 48000 Hz", sound(Container.MP3, AudioOpts(sampleRate = 96000)).after("-ar:a:0"))
        assertEquals("88200", sound(Container.FLAC, AudioOpts(sampleRate = 88200)).after("-ar:a:0"))
        assertEquals("32k", sound(Container.MP3, AudioOpts(bitrateKbps = 32)).after("-b:a:0"))
        assertEquals("left over from AC-3", "192k", sound(Container.MP3, AudioOpts(bitrateKbps = 640), audio(0, bitrate = 320_000)).after("-b:a:0"))
        assertEquals("one channel of Opus", "256k", sound(Container.OPUS, AudioOpts(bitrateKbps = 320, channels = 1)).after("-b:a:0"))
        assertEquals("slow sample rates of Vorbis", "64k", sound(Container.OGG, AudioOpts(sampleRate = 8000)).after("-b:a:0"))
        assertEquals("studio recordings", "48000", sound(Container.OGG, AudioOpts(), audio(0).copy(sampleRate = 96000)).after("-ar:a:0"))
    }

    @Test
    fun mpeg1NeverGetsAFrameRateItLacks() {
        fun filter(fps: Double, src: Double = 30.0, c: VCodec = VCodec.MPEG1) = args(spec(Container.MPG, VideoOpts(codec = c, fps = fps)), info(video(w = 640, h = 480, fps = src), audio())).after("-vf")
        assertEquals("fps=15,fps=30", filter(15.0))
        assertEquals("fps=12,fps=24", filter(12.0))
        assertEquals("fps=25", filter(0.0, 14.7))
        assertNull(filter(0.0, 23.976))
        assertEquals("MPEG-2 can", "fps=15", filter(15.0, c = VCodec.MPEG2))
    }

    @Test
    fun tracksOfManyFiles() {
        val film = info(video(), audio(1), audio(2, "ac3"), subtitle(3, "subrip"), subtitle(4, "dvd_subtitle"), subtitle(5, "hdmv_pgs_subtitle"), ms = 5000)
        fun maps(c: Container, t: TrackOpts) = args(spec(c, t = t), film).allAfter("-map").drop(1)
        val all = TrackOpts(allAudio = true, allSubtitles = true)
        assertEquals("the usual", listOf("0:1"), maps(Container.MKV, TrackOpts()))
        assertEquals(listOf("0:1", "0:2", "0:3", "0:4", "0:5"), maps(Container.MKV, all))
        assertEquals("Blu-ray pictures stay out", listOf("0:1", "0:2", "0:3", "0:4"), maps(Container.MP4, all))
        assertEquals("only what DVDs have", listOf("0:1", "0:2", "0:4"), maps(Container.VOB, all))
        assertEquals("one track, no subtitles", listOf("0:1"), maps(Container.FLV, all))
        assertEquals("text cannot be added to a DVD file", listOf("0:1"), maps(Container.VOB, TrackOpts(externalSubtitles = listOf(ExternalTrack("u", "a.srt")))))
    }

    @Test
    fun trackNames() {
        val film = info(video(), audio(1), subtitle(2, "subrip"))
        val t = TrackOpts(subtitles = listOf(2), titles = mapOf(1 to "Director", 2 to "Notes"), languages = mapOf(1 to "eng"))
        args(spec(Container.MKV, t = t), film).let { assertEquals(listOf("language=eng", "title=Director") to listOf("title=Notes"), it.allAfter("-metadata:s:a:0") to it.allAfter("-metadata:s:s:0")) }
        assertEquals("players show this one for MP4", listOf("title=Notes", "handler_name=Notes"), args(spec(t = t), film).allAfter("-metadata:s:s:0"))
    }

    @Test
    fun aShareOfEachFile() {
        val s = spec(v = VideoOpts(rate = RateMode.TARGET_SIZE, targetBytes = 5, targetShare = 0.25f))
        assertEquals(25_000_000, s.sized(100_000_000).video.targetBytes)
        assertEquals("size unknown", 5, s.sized(0).video.targetBytes)
        assertEquals("a fixed size stays", 7, spec(v = VideoOpts(targetBytes = 7)).sized(100).video.targetBytes)
    }

    @Test
    fun filesOfUnknownLength() {
        assertNull("no endless list of pieces", planner(spec(v = VideoOpts(shortSide = 480)), info(video(), ms = 0)).plan().resumable)
        assertEquals("raw video has only a number of pictures", 2000, lengthOf("N/A,0.033333\n".repeat(60), 30.0))
        assertEquals("the last packet ends it", 2000, lengthOf("0.000000,0.033000\n1.967000,0.033000\n1.933000,0.033000\n", 30.0))
        assertEquals(1967, lengthOf("0.000000,N/A\n1.967000,N/A\n", 30.0))
        assertEquals(0, lengthOf("", 0.0))
    }

    @Test
    fun changedClipsAreNotJoinedAsTheyAre() {
        fun lossless(vararg r: InputRef) = planner(spec(tool = Tool.MERGE_VIDEO, inputs = r.toList(), merge = MergeOpts(lossless = true)), clip, clip).let { it.canMergeLossless() to it.plan().copiesVideo }
        assertEquals(true to true, lossless(ref("a"), ref("b")))
        assertEquals("shortened", false to false, lossless(ref("a"), ref("b").copy(fromMs = 1000)))
        assertEquals("silenced", false to false, lossless(ref("a").copy(muted = true), ref("b")))
        assertEquals(Segment(1000, 60_000), ref().copy(fromMs = 1000).part(60_000))
        assertEquals("past the end", Segment(5000, 5000), ref().copy(fromMs = 9000, untilMs = 8000).part(5000))
    }

    // region ---- subtitle text ----

    private fun read(text: String, charset: String, vararg languages: String) = SubtitleText.toUtf8(text.toByteArray(Charset.forName(charset)), languages.toList())?.toString(Charsets.UTF_8)

    @Test
    fun subtitlesFromOldComputers() {
        val russian = "1\r\n00:00:01,000 --> 00:00:03,000\r\nПривет, как твои дела? Сегодня хорошая погода.\r\n"
        val arabic = "1\r\n00:00:01,000 --> 00:00:03,000\r\nمرحبا، كيف حالك اليوم؟ الطقس جميل في المدينة.\r\n"
        val turkish = "1\r\n00:00:01,000 --> 00:00:03,000\r\nBugün hava çok güzel, değil mi? Işık açık.\r\n"
        assertEquals("known by the track", russian, read(russian, "windows-1251", "rus", "en"))
        assertEquals("known by its letters", russian, read(russian, "windows-1251", "", "en"))
        assertEquals(arabic, read(arabic, "windows-1256", "", "de"))
        assertEquals("the phone's language", turkish, read(turkish, "windows-1254", "", "tr"))
        assertEquals("Crème brûlée à la carte", read("Crème brûlée à la carte", "windows-1252", "", "en"))
        assertEquals("the phone speaks Russian, the text does not", "Crème brûlée à la carte", read("Crème brûlée à la carte", "windows-1252", "", "ru"))
        assertEquals("こんにちは、元気ですか", read("こんにちは、元気ですか", "windows-31j", "jpn"))
    }

    @Test
    fun textThatIsFineStaysUntouched() {
        assertNull(read("Hello বাংলা", "UTF-8", "ru"))
        assertNull("marked UTF-16", SubtitleText.toUtf8("Hello".toByteArray(Charsets.UTF_16), emptyList()))
        assertNull("pictures", SubtitleText.toUtf8(byteArrayOf(0x50, 0x47, 0, 0, -1, -2), listOf("ru")))
        assertNull(SubtitleText.toUtf8(ByteArray(0)))
        assertArrayEquals("nothing is lost even when nothing fits", "\u0081a".toByteArray(), SubtitleText.toUtf8(byteArrayOf(0x81.toByte(), 'a'.code.toByte()), emptyList()))
    }

    // endregion

    @Test
    fun soundOnlyMp4DoesNotReplaceTheVideoType() {
        assertEquals(Container.MP4, Container.fromExt("mp4"))
        assertFalse(Container.MP4_SOUND in Container.videoOutputs)
        assertTrue(Container.MP4_SOUND in Container.audioOutputs)
    }
}

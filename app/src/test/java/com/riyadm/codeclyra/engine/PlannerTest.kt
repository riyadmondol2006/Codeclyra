package com.riyadm.codeclyra.engine

import com.riyadm.codeclyra.engine.Planner.Companion.keepSegments
import com.riyadm.codeclyra.engine.Planner.Companion.splitCommand
import com.riyadm.codeclyra.engine.Planner.Size
import com.riyadm.codeclyra.media.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Decisions the planner takes, checked on the command lines it writes. */
class PlannerTest {
    @get:Rule val folder = TemporaryFolder()

    private fun spec(tool: Tool = Tool.CONVERT, c: Container = Container.MP4, v: VideoOpts = VideoOpts(), a: AudioOpts = AudioOpts(), n: Int = 1, trim: TrimOpts = TrimOpts(), tracks: TrackOpts = TrackOpts(), meta: MetaOpts = MetaOpts(), merge: MergeOpts = MergeOpts()) =
        JobSpec(tool, List(n) { ref("clip$it.mp4") }, c, v, a, tracks, meta, trim, merge)

    private fun reason(f: () -> Unit): PlanException.Reason = try { f(); fail("no exception"); error("") } catch (e: PlanException) { e.reason }
    private fun args(s: JobSpec, vararg i: MediaInfo, caps: Caps = Caps()) = planner(s, *i, caps = caps).plan().steps.last().args
    private val clip = info(video(), audio())
    private val phone = Caps(mapOf(VCodec.H264 to HwEncoder(VCodec.H264, "c2.hw.avc", 4096, 2176), VCodec.HEVC to HwEncoder(VCodec.HEVC, "c2.hw.hevc", 8192, 4320, tenBit = true)))

    // region ---- parts ----

    private fun seg(vararg p: Pair<Int, Int>) = p.map { Segment(it.first.toLong(), it.second.toLong()) }

    @Test
    fun keptParts() {
        assertEquals("nothing chosen keeps everything", seg(0 to 10_000), keepSegments(TrimOpts(), 10_000))
        assertEquals(seg(1000 to 2000, 5000 to 6000), keepSegments(TrimOpts(seg(1000 to 2000, 5000 to 6000)), 10_000))
        assertEquals("past the end", seg(8000 to 10_000), keepSegments(TrimOpts(seg(8000 to 99_000)), 10_000))
        assertEquals("before the start", seg(0 to 500), keepSegments(TrimOpts(seg(-300 to 500)), 10_000))
        assertEquals("empty and reversed parts are ignored", seg(1000 to 2000), keepSegments(TrimOpts(seg(3000 to 3000, 5000 to 4000, 1000 to 2000)), 10_000))
        assertEquals("a file of unknown length", 1000, keepSegments(TrimOpts(seg(1000 to 2000)), 0).single().startMs)
    }

    @Test
    fun removedParts() {
        fun gone(vararg p: Pair<Int, Int>) = keepSegments(TrimOpts(seg(*p), remove = true), 10_000)
        assertEquals(seg(0 to 1000, 2000 to 10_000), gone(1000 to 2000))
        assertEquals("overlapping and unsorted", seg(0 to 1000, 6000 to 10_000), gone(3000 to 6000, 1000 to 4000))
        assertEquals("one inside the other", seg(0 to 1000, 9000 to 10_000), gone(1000 to 9000, 2000 to 3000))
        assertEquals("touching", seg(0 to 1000, 3000 to 10_000), gone(1000 to 2000, 2000 to 3000))
        assertEquals("from the start and past the end", seg(2000 to 8000), gone(0 to 2000, 8000 to 20_000))
        assertEquals("slivers shorter than a frame are dropped", seg(5000 to 10_000), gone(20 to 5000))
        assertEquals(PlanException.Reason.NOTHING_TO_DO, reason { gone(0 to 10_000) })
        assertEquals("nothing marked removes nothing", seg(0 to 10_000), gone())
    }

    // endregion

    // region ---- picture size ----

    private fun size(v: VideoOpts = VideoOpts(), s: StreamInfo = video()) = planner(spec(v = v), info(s)).outputSize()

    @Test
    fun sizes() {
        assertEquals(Size(1920, 1080), size())
        assertEquals("an upright phone video", Size(1080, 1920), size(s = video(rotation = 90)))
        assertEquals("turned by the user as well", Size(1920, 1080), size(VideoOpts(rotate = 90), video(rotation = 270)))
        assertEquals("1080p means the short side", Size(720, 1280), size(VideoOpts(shortSide = 720), video(rotation = 90)))
        assertEquals("odd sizes become even", Size(202, 358), size(s = video(201, 357)))
        assertEquals("a DVD with wide pixels", Size(1024, 576), size(s = video(720, 576, sar = 64 / 45.0)))
        assertEquals("wide pixels of a turned picture", Size(576, 1024), size(s = video(720, 576, sar = 64 / 45.0, rotation = 90)))
        assertEquals(Size(960, 864), size(VideoOpts(crop = CropRect(0.25f, 0.1f, 0.75f, 0.9f))))
        assertEquals("crop, then turn", Size(1080, 960), size(VideoOpts(crop = CropRect(0f, 0f, 0.5f, 1f), rotate = 90)))
    }

    @Test
    fun customSizes() {
        assertEquals(Size(500, 400), size(VideoOpts(customWidth = 500, customHeight = 400)))
        assertEquals("the height follows", Size(640, 360), size(VideoOpts(customWidth = 640)))
        assertEquals("the width follows", Size(854, 480), size(VideoOpts(customHeight = 480)))
        assertEquals("odd input", Size(502, 402), size(VideoOpts(customWidth = 501, customHeight = 401)))
        assertEquals("a custom size beats a preset", Size(640, 360), size(VideoOpts(customWidth = 640, shortSide = 1080)))
    }

    @Test
    fun shapes() {
        fun fit(f: FitMode, short: Int = 0) = size(VideoOpts(aspectW = 9, aspectH = 16, fit = f, shortSide = short))
        assertEquals("bars above and below", Size(1920, 3414), fit(FitMode.PAD))
        assertEquals(Size(1920, 3414), fit(FitMode.BLUR))
        assertEquals("sides cut off", Size(608, 1080), fit(FitMode.CROP))
        assertEquals("same area", Size(1080, 1920), fit(FitMode.STRETCH))
        FitMode.entries.forEach { assertEquals("$it", Size(1080, 1920), fit(it, 1080)) }
        assertEquals("already that shape", Size(1920, 1080), size(VideoOpts(aspectW = 16, aspectH = 9)))
    }

    // endregion

    // region ---- codecs ----

    @Test
    fun codecsFallBackToWhatTheFileTypeHolds() {
        fun chosen(c: Container, v: VCodec?, a: ACodec?) = planner(spec(c = c, v = VideoOpts(codec = v), a = AudioOpts(codec = a)), clip)
        fun codecs(c: Container, v: VCodec?, a: ACodec?) = chosen(c, v, a).let { it.videoCodec to it.audioCodec }
        assertEquals(VCodec.H264 to ACodec.AAC, codecs(Container.MP4, null, null))
        assertEquals(VCodec.VP9 to ACodec.OPUS, codecs(Container.WEBM, VCodec.H264, ACodec.AAC))
        assertEquals(VCodec.AV1 to ACodec.VORBIS, codecs(Container.WEBM, VCodec.AV1, ACodec.VORBIS))
        assertEquals("no sound is a valid wish", ACodec.NONE, codecs(Container.MP4, null, ACodec.NONE).second)
        assertEquals("but not for an audio file", ACodec.MP3, chosen(Container.MP3, null, ACodec.NONE).audioCodec)
        Container.videoOutputs.forEach { c -> VCodec.entries.forEach { v -> assertTrue("$c $v", codecs(c, v, null).first.let { it == VCodec.COPY || it in c.video }) } }
    }

    @Test
    fun copiesOnlyWhatStaysTheSame() {
        fun plan(v: VideoOpts, s: StreamInfo = video(), c: Container = Container.MP4, t: Tuning = Tuning(), trim: TrimOpts = TrimOpts()) = planner(spec(c = c, v = v.copy(codec = VCodec.COPY), trim = trim), info(s, audio()), tuning = t).plan()
        assertTrue(plan(VideoOpts()).copiesVideo)
        assertFalse("the picture changes", plan(VideoOpts(shortSide = 480)).copiesVideo)
        assertFalse("WebM has no H.264", plan(VideoOpts(), c = Container.WEBM).copiesVideo)
        assertFalse("copying failed before", plan(VideoOpts(), t = Tuning(forceReencode = true)).copiesVideo)
        assertFalse("an exact cut needs new frames", plan(VideoOpts(), trim = TrimOpts(seg(1000 to 2000))).copiesVideo)
        assertFalse("HDR must become SDR", plan(VideoOpts(hdr = HdrMode.TO_SDR), video(codec = "hevc", bits = 10, hdr = Hdr.HLG)).copiesVideo)
        assertTrue("a full crop is no crop", plan(VideoOpts(crop = CropRect(0f, 0f, 1f, 1f))).copiesVideo)
        val hevc = plan(VideoOpts(), video(codec = "hevc")).steps.last().args
        assertEquals("Apple players need this tag", "hvc1", hevc.after("-tag:v"))
        assertEquals("copy", hevc.after("-c:v"))
    }

    @Test
    fun soundIsCopiedWhenItCanBe() {
        assertEquals("copy", args(spec(), clip).after("-c:a:0"))
        assertEquals("a chosen codec is honoured", "aac", args(spec(a = AudioOpts(codec = ACodec.AAC)), clip).after("-c:a:0"))
        assertEquals("filters need new sound", "aac", args(spec(a = AudioOpts(volume = 150)), clip).after("-c:a:0"))
        assertEquals("MP4 cannot hold Vorbis", "aac", args(spec(), info(video(), audio(codec = "vorbis"))).after("-c:a:0"))
        val extracted = args(spec(Tool.EXTRACT_AUDIO, Container.MP3), info(video(), audio(codec = "mp3")))
        assertEquals("libmp3lame", extracted.after("-c:a:0"))
        val fast = args(spec(v = VideoOpts(playbackSpeed = 2f)), clip)
        assertEquals("atempo=2", fast.after("-filter:a:0"))
        assertEquals("aac", fast.after("-c:a:0"))
    }

    @Test
    fun hdrIsKeptOrToneMapped() {
        val hlg = info(video(codec = "hevc", bits = 10, hdr = Hdr.HLG), audio(), ms = 5000)
        val kept = args(spec(v = VideoOpts(codec = VCodec.HEVC)), hlg)
        assertEquals("yuv420p10le", kept.after("-pix_fmt"))
        assertEquals("arib-std-b67", kept.after("-color_trc"))
        assertEquals("bt2020nc", kept.after("-colorspace"))
        assertNull(kept.after("-vf"))
        // H.264 on phones is 8-bit, so the colours have to be converted.
        val h264 = args(spec(v = VideoOpts(codec = VCodec.H264)), hlg)
        assertEquals("yuv420p", h264.after("-pix_fmt"))
        assertEquals("bt709", h264.after("-color_trc"))
        assertTrue(h264.after("-vf")!!.contains("tonemap"))
        val asked = args(spec(v = VideoOpts(codec = VCodec.HEVC, hdr = HdrMode.TO_SDR)), hlg)
        assertTrue(asked.after("-vf")!!.contains("tin=arib-std-b67"))
        assertEquals("yuv420p", asked.after("-pix_fmt"))
        assertNull("nothing to say about ordinary video", args(spec(), info(video(), audio(), ms = 5000)).after("-color_trc"))
    }

    @Test
    fun tenBitRules() {
        fun fmt(c: VCodec, want: Boolean?, bits: Int) = args(spec(c = Container.MKV, v = VideoOpts(codec = c, tenBit = want)), info(video(bits = bits), ms = 5000)).after("-pix_fmt")
        assertEquals("yuv420p10le", fmt(VCodec.HEVC, null, 10))
        assertEquals("yuv420p", fmt(VCodec.HEVC, false, 10))
        assertEquals("yuv420p10le", fmt(VCodec.HEVC, true, 8))
        assertEquals("yuv420p", fmt(VCodec.H264, true, 10))
        assertEquals("AV1 is better in 10 bits", "yuv420p10le", fmt(VCodec.AV1, null, 8))
        assertEquals("yuv420p", fmt(VCodec.AV1, false, 8))
        assertEquals("yuv422p10le", fmt(VCodec.PRORES, null, 8))
    }

    @Test
    fun hardwareIsUsedWhenItFits() {
        fun hw(v: VideoOpts, s: StreamInfo = video(), t: Tuning = Tuning()) = planner(spec(v = v), info(s, audio()), caps = phone, tuning = t).plan().usesHardware
        assertTrue(hw(VideoOpts()))
        assertTrue("upright video fits as well", hw(VideoOpts(), video(3840, 2160, rotation = 90)))
        assertFalse(hw(VideoOpts(encoder = EncoderPref.SOFTWARE)))
        assertFalse("too large", hw(VideoOpts(), video(7680, 4320)))
        assertFalse("no such encoder", hw(VideoOpts(codec = VCodec.AV1)))
        assertFalse("it failed before", hw(VideoOpts(), t = Tuning(forceSoftware = true)))
        assertFalse("a size target needs two passes", hw(VideoOpts(rate = RateMode.TARGET_SIZE, targetBytes = 20_000_000)))
        assertTrue("unless hardware was asked for", hw(VideoOpts(rate = RateMode.TARGET_SIZE, targetBytes = 20_000_000, encoder = EncoderPref.HARDWARE)))
        val ten = args(spec(v = VideoOpts(codec = VCodec.HEVC)), info(video(bits = 10, codec = "hevc", hdr = Hdr.PQ), ms = 5000), caps = phone)
        assertEquals("p010le", ten.after("-pix_fmt")); assertEquals("main10", ten.after("-profile:v")); assertEquals("c2.hw.hevc", ten.after("-codec_name"))
        val eightOnly = Caps(mapOf(VCodec.HEVC to phone.hardware.getValue(VCodec.HEVC).copy(tenBit = false)))
        assertEquals("libx265", args(spec(v = VideoOpts(codec = VCodec.HEVC)), info(video(bits = 10, hdr = Hdr.PQ), ms = 5000), caps = eightOnly).after("-c:v"))
    }

    @Test
    fun theDecoderChipReadsLargeVideos() {
        val chips = phone.copy(decoders = listOf(HwDecoder("h264", 4096, 2304), HwDecoder("hevc", 8192, 4320, tenBit = true)).associateBy { it.codec }, operatingRate = 1000)
        fun plan(s: StreamInfo = video(), v: VideoOpts = VideoOpts(), t: Tuning = Tuning(), c: Caps = chips, ms: Long = 5000, trim: TrimOpts = TrimOpts()) = planner(spec(v = v, trim = trim), info(s, audio(), ms = ms), caps = c, tuning = t).plan()
        fun chip(s: StreamInfo = video(), v: VideoOpts = VideoOpts(), t: Tuning = Tuning()) = plan(s, v, t).decodesOnHardware
        val x = VideoOpts(codec = VCodec.H264, quality = 60)
        val args = plan(v = x).steps.last().args
        assertEquals("before the input, for the picture only", "h264_mediacodec", args.after("-c:0"))
        assertTrue(args.indexOf("-c:0") < args.indexOf("-i")); assertEquals("1000", args.after("-operating_rate:0"))
        assertTrue("a chip that stops early must be noticed", "-xerror" in args)
        assertTrue("also for software encoders", chip(v = x.copy(encoder = EncoderPref.SOFTWARE)))
        assertFalse("small pictures", chip(video(640, 360), x))
        assertFalse("interlaced", chip(video().copy(interlaced = true), x))
        assertFalse("4:2:2", chip(video().copy(pixFmt = "yuv422p"), x))
        assertFalse("no such chip", chip(video(codec = "vp9"), x))
        assertFalse("10-bit H.264", chip(video(bits = 10), x))
        assertTrue("10-bit HEVC", chip(video(codec = "hevc", bits = 10), x))
        assertFalse("too large", chip(video(7680, 4320), x))
        assertFalse("it failed before", chip(v = x, t = Tuning(softwareDecoding = true)))
        assertFalse("everything failed before", chip(v = x, t = Tuning(forceSoftware = true)))
        val hdr10 = video(codec = "hevc", bits = 10, hdr = Hdr.PQ)
        assertFalse("HDR10 keeps its brightness data", chip(hdr10, x.copy(codec = VCodec.HEVC)))
        assertTrue("which SDR does not need", chip(hdr10, x.copy(codec = VCodec.HEVC, hdr = HdrMode.TO_SDR)))
        val long = plan(v = x, ms = 200_000)
        assertTrue("long videos too", long.resumable != null && long.decodesOnHardware)
        assertFalse("copying reads no pictures", plan(v = VideoOpts(codec = VCodec.COPY)).decodesOnHardware)
        assertTrue(plan(v = x, trim = TrimOpts(seg(0 to 1000, 2000 to 3000))).decodesOnHardware)
        assertFalse("too many at once", plan(v = x, trim = TrimOpts(seg(0 to 500, 1000 to 1500, 2000 to 2500, 3000 to 3500))).decodesOnHardware)
        assertEquals("the phone decides on old versions", -1, plan(v = x, c = chips.copy(operatingRate = 0)).steps.last().args.indexOfFirst { it.startsWith("-operating_rate") })
    }

    // endregion

    // region ---- size targets ----

    @Test
    fun targetSizeMaths() {
        fun kbps(bytes: Long, ms: Long, a: AudioOpts = AudioOpts(codec = ACodec.AAC, bitrateKbps = 128)) = planner(spec(v = VideoOpts(rate = RateMode.TARGET_SIZE, targetBytes = bytes), a = a), info(video(), audio(), ms = ms)).targetVideoKbps(ms)
        val k = kbps(10_000_000, 60_000)
        val total = (k + 128) * 60_000L / 8
        assertTrue("video and sound fill the target without passing it: $total", total in 9_700_000..10_000_000)
        assertEquals("no sound leaves more for the picture", k + 128, kbps(10_000_000, 60_000, AudioOpts(codec = ACodec.NONE)))
        assertEquals(PlanException.Reason.TOO_SMALL_TARGET, reason { kbps(1_000_000, 3_600_000) })
        assertEquals("a file of unknown length must not divide by zero", true, kbps(1_000_000, 0) > 0)
    }

    @Test
    fun targetSizeTakesTwoPasses() {
        val p = planner(spec(v = VideoOpts(rate = RateMode.TARGET_SIZE, targetBytes = 20_000_000, speed = SpeedPreset.SLOW)), clip).plan()
        assertEquals(2, p.steps.size)
        val (first, second) = p.steps.map { it.args }
        assertEquals("1", first.after("-pass")); assertEquals("2", second.after("-pass"))
        assertEquals(first.after("-passlogfile"), second.after("-passlogfile"))
        assertEquals("the two passes must aim for the same rate", first.after("-b:v"), second.after("-b:v"))
        assertEquals("fast", first.after("-preset")); assertEquals("slow", second.after("-preset"))
        assertTrue("-an" in first && first.takeLast(3) == listOf("-f", "null", "-"))
        assertNull("a pass must see the whole file", p.resumable)
        assertEquals("bitrate mode needs only one", 1, planner(spec(v = VideoOpts(rate = RateMode.BITRATE)), info(video(), ms = 5000)).plan().steps.size)
    }

    // endregion

    // region ---- continuing ----

    @Test
    fun longEncodesAreWrittenInPieces() {
        val p = planner(spec(v = VideoOpts(codec = VCodec.H264, shortSide = 720)), info(video(), audio(), ms = 120_000)).plan()
        val r = p.resumable!!
        val first = r.build(0, 0)
        assertNull("the first run starts at the beginning", first.after("-ss")); assertNull(first.after("-t"))
        assertEquals("scale=1280:720:flags=lanczos,setsar=1", first.after("-vf"))
        assertTrue(first.last().endsWith("run0_%05d.mkv")); assertTrue(first.after("-segment_list")!!.endsWith("run0.csv"))
        assertEquals("the time counts from the start of each run", "expr:gte(t,n_forced*20)", first.after("-force_key_frames"))
        assertEquals("20,40,60,80,100", first.after("-segment_times"))

        val next = r.build(40_000, 1)
        assertEquals("40.000", next.after("-ss")); assertEquals("80.000", next.after("-t"))
        assertTrue("times carry on where the last piece ended", next.after("-vf")!!.startsWith("setpts=PTS+40.000/TB,scale="))
        assertEquals("expr:gte(t,n_forced*20)", next.after("-force_key_frames"))
        assertEquals("20,40,60", next.after("-segment_times"))
        assertTrue(next.last().endsWith("run1_%05d.mkv"))
        fun encoder(a: List<String>) = a.subList(a.indexOf("-c:v"), a.indexOf("-fps_mode"))
        assertEquals("pieces of both runs must fit together", encoder(first), encoder(next))

        val join = p.steps.single().args
        assertEquals("copy", join.after("-c:v"))
        assertEquals("sound and tags come from the source", listOf("0:v:0", "1:1"), join.allAfter("-map"))
        assertEquals("1", join.after("-map_metadata"))
    }

    @Test
    fun continuingFollowsTrimAndSpeed() {
        val p = planner(spec(v = VideoOpts(playbackSpeed = 2f), trim = TrimOpts(seg(10_000 to 210_000))), info(video(), audio(), ms = 300_000)).plan()
        assertEquals(100_000, p.outDurationMs)
        val r = p.resumable!!
        r.build(0, 0).let { assertEquals("10.000", it.after("-ss")); assertEquals("200.000", it.after("-t")) }
        // 40 s of the result are 80 s of the source.
        r.build(40_000, 1).let {
            assertEquals("90.000", it.after("-ss")); assertEquals("120.000", it.after("-t"))
            assertTrue(it.after("-vf")!!.startsWith("setpts=PTS+80.000/TB,trim=end=200.000,setpts=PTS/2"))
        }
    }

    @Test
    fun onlySuitableWorkIsSplit() {
        fun split(v: VideoOpts, ms: Long = 120_000, trim: TrimOpts = TrimOpts(), c: Container = Container.MKV) = planner(spec(c = c, v = v, trim = trim), info(video(), audio(), ms = ms)).plan().resumable != null
        assertTrue(split(VideoOpts()))
        assertFalse("quick to redo", split(VideoOpts(), ms = 30_000))
        assertFalse("fades depend on the whole length", split(VideoOpts(fadeInMs = 500)))
        assertFalse(split(VideoOpts(watermark = Watermark("x"))))
        assertFalse("two passes", split(VideoOpts(rate = RateMode.TARGET_SIZE, targetBytes = 90_000_000)))
        assertFalse("several parts", split(VideoOpts(), trim = TrimOpts(seg(0 to 50_000, 60_000 to 120_000))))
        assertFalse("nothing to encode", split(VideoOpts(codec = VCodec.COPY)))
        assertFalse(split(VideoOpts(codec = VCodec.MPEG2)))
    }

    // endregion

    // region ---- tracks and tags ----

    @Test
    fun tracksAreMappedInOrder() {
        val film = info(video(), audio(1, language = "eng"), audio(2, language = "deu", default = true), subtitle(3, "subrip"), subtitle(4, "hdmv_pgs_subtitle"), ms = 5000)
        assertEquals("the default track", listOf("0:0", "0:2"), args(spec(), film).allAfter("-map"))
        val all = TrackOpts(audio = listOf(1, 2), subtitles = listOf(3, 4), externalAudio = listOf(ExternalTrack("u", "a.mp3", "fra", "Mine")), externalSubtitles = listOf(ExternalTrack("v", "s.ass", "spa")))
        val mkv = args(spec(c = Container.MKV, tracks = all), film)
        assertEquals(listOf("0:0", "0:1", "0:2", "1:a:0", "0:3", "0:4", "2:s:0"), mkv.allAfter("-map"))
        assertEquals("language=fra", mkv.after("-metadata:s:a:2")); assertEquals("language=spa", mkv.after("-metadata:s:s:2"))
        assertEquals(listOf("copy", "copy", "ass"), (0..2).map { mkv.after("-c:s:$it") })
        val mp4 = args(spec(tracks = all), film)
        assertEquals("pictures cannot become text", listOf("0:0", "0:1", "0:2", "1:a:0", "0:3", "2:s:0"), mp4.allAfter("-map"))
        assertEquals(listOf("mov_text", "mov_text"), (0..1).map { mp4.after("-c:s:$it") })
        val avi = args(spec(c = Container.AVI, tracks = all), film)
        assertTrue("AVI has no subtitles", "-sn" in avi && avi.allAfter("-map").none { ":s" in it })
        assertEquals("FLV has one track", listOf("0:0", "0:1"), args(spec(c = Container.FLV, tracks = all), film).allAfter("-map"))
        assertEquals("inputs follow the maps", listOf("clip0.mp4", "a.mp3", "s.ass"), planner(spec(c = Container.MKV, tracks = all), film).plan().steps.last().inputs.map { it.name })
    }

    @Test
    fun newSoundReplacesOrJoinsTheOld() {
        val music = TrackOpts(externalAudio = listOf(ExternalTrack("u", "a.mp3")), mixExternal = true)
        val replaced = args(spec(Tool.REPLACE_AUDIO, a = AudioOpts(originalVolume = 0, loopExternal = true), tracks = music), clip)
        assertEquals("the picture is not touched", "copy", replaced.after("-c:v"))
        assertEquals("-1", replaced.after("-stream_loop")); assertEquals("looped music ends with the video", "60.000", replaced.after("-t"))
        assertFalse(replaced.after("-filter_complex")!!.contains("amix"))
        val mixed = args(spec(Tool.REPLACE_AUDIO, a = AudioOpts(originalVolume = 50, externalVolume = 80), tracks = music), clip).after("-filter_complex")!!
        assertTrue(mixed, "volume=0.5" in mixed && "volume=0.8" in mixed && "amix=inputs=2" in mixed)
        assertFalse("a silent video has nothing to mix with", args(spec(Tool.REPLACE_AUDIO, a = AudioOpts(originalVolume = 50), tracks = music), info(video())).after("-filter_complex")!!.contains("amix"))
        assertTrue("-an" in args(spec(a = AudioOpts(codec = ACodec.NONE)), clip))
    }

    @Test
    fun tagsAreKeptOrRemoved() {
        val tagged = info(video(), audio(), ms = 5000, tags = mapOf("com.apple.quicktime.location.ISO6709" to "+48.1+011.5/", "com.apple.quicktime.creationdate" to "2024-05-06T07:08:09+0200", "title" to "Trip"))
        val kept = args(spec(), tagged)
        assertEquals("0", kept.after("-map_metadata"))
        assertTrue("MP4 has its own field for the place", "location=+48.1+011.5/" in kept.allAfter("-metadata"))
        assertTrue("creation_time=2024-05-06T07:08:09+0200" in kept.allAfter("-metadata"))
        val gone = args(spec(meta = MetaOpts(keep = false)), tagged)
        assertEquals("-1", gone.after("-map_metadata")); assertEquals("-1", gone.after("-map_chapters"))
        assertTrue("no tag may come back", gone.allAfter("-metadata").isEmpty() && "+bitexact" in gone)
        val nowhere = args(spec(meta = MetaOpts(removeLocation = true)), tagged).allAfter("-metadata")
        assertTrue(nowhere.containsAll(listOf("location=", "com.apple.quicktime.location.ISO6709=")))
        assertTrue("the place is gone but the date stays", nowhere.none { "+48" in it } && nowhere.any { it.startsWith("creation_time=2024") })
        assertTrue("edits apply even when the rest is removed", "title=New" in args(spec(meta = MetaOpts(keep = false, edits = mapOf("title" to "New"))), tagged).allAfter("-metadata"))
        assertEquals("chapters would point at the wrong places", "-1", args(spec(trim = TrimOpts(seg(0 to 2000))), tagged).after("-map_chapters"))
    }

    // endregion

    // region ---- merging ----

    @Test
    fun mergesFillInMissingSound() {
        val g = args(spec(Tool.MERGE_VIDEO, n = 2), info(video(), audio(), ms = 3000), info(video(1280, 720), ms = 2000)).after("-filter_complex")!!
        assertTrue(g, "anullsrc=r=48000:cl=stereo,atrim=duration=2.000[a1]" in g && "concat=n=2:v=1:a=1" in g)
        val silent = args(spec(Tool.MERGE_VIDEO, n = 2), info(video()), info(video()))
        assertTrue("no clip has sound", "-an" in silent && "a=0" in silent.after("-filter_complex")!!)
        assertEquals("60000 + 60000 - 500", 119_500, planner(spec(Tool.MERGE_VIDEO, n = 2, merge = MergeOpts(crossfadeMs = 500)), clip, clip).plan().outDurationMs)
        assertEquals(PlanException.Reason.NEED_TWO_FILES, reason { planner(spec(Tool.MERGE_VIDEO), clip).plan() })
        assertEquals(PlanException.Reason.NO_VIDEO, reason { planner(spec(Tool.MERGE_VIDEO, n = 2), clip, info(audio())).plan() })
        assertEquals(PlanException.Reason.NO_AUDIO, reason { planner(spec(Tool.MERGE_AUDIO, Container.MP3, n = 2), clip, info(video())).plan() })
    }

    @Test
    fun onlyEqualFilesAreJoinedWithoutEncoding() {
        fun copies(vararg i: MediaInfo) = planner(spec(Tool.MERGE_VIDEO, n = i.size, merge = MergeOpts(lossless = true)), *i).plan().copiesVideo
        assertTrue(copies(clip, clip))
        assertFalse("different size", copies(clip, info(video(1280, 720), audio())))
        assertFalse("filmed the other way round", copies(clip, info(video(rotation = 180), audio())))
        assertFalse("one is silent", copies(clip, info(video())))
        assertFalse("different sound", copies(clip, info(video(), audio(channels = 1))))
    }

    @Test
    fun gridsStayWithinWhatPhonesPlay() {
        listOf(MergeMode.GRID, MergeMode.SIDE_BY_SIDE, MergeMode.TOP_BOTTOM).forEach { m ->
            val p = planner(spec(Tool.MERGE_VIDEO, n = 4, merge = MergeOpts(m)), clip, clip, clip, clip).plan()
            assertTrue("$m ${p.outWidth}x${p.outHeight}", maxOf(p.outWidth, p.outHeight) <= 2564 && p.outWidth % 2 == 0 && p.outHeight % 2 == 0)
        }
    }

    // endregion

    // region ---- command lines ----

    @Test
    fun commandsAreSplitLikeAShell() {
        assertEquals(listOf("-i", "{in}", "-vf", "scale=320:-2, hflip", "{out}.mp4"), splitCommand("""-i {in}  -vf "scale=320:-2, hflip"${"\n\t"}{out}.mp4"""))
        assertEquals(listOf("it's", "a b", "c\"d"), splitCommand(""""it's" 'a b' c\"d"""))
        assertEquals("quotes inside a word", listOf("title=My film"), splitCommand("""title="My film""""))
        assertEquals("an empty value is still a value", listOf("-metadata", "title=", ""), splitCommand("""-metadata title= """""))
        assertEquals("single quotes keep backslashes", listOf("""a\b"""), splitCommand("""'a\b'"""))
        assertEquals("""an unfinished quote runs to the end""", listOf("a", "b c"), splitCommand("a 'b c"))
        assertEquals(emptyList<String>(), splitCommand("   "))
    }

    @Test
    fun ownCommands() {
        fun cmd(c: String, n: Int = 1) = planner(spec(Tool.COMMAND, n = n).copy(command = c), *Array(n) { clip }).plan()
        fun words(c: String) = cmd(c).steps.last().args
        assertEquals("without a choice, the good encoder", "libx264", words("-i {in} -t 1 -c:a copy {out}.mp4").after("-c:v"))
        assertEquals("libx265", words("-i {in} -vcodec hevc {out}.mkv").after("-vcodec"))
        assertEquals("libx264", words("-c:v h264 -i {in} {out}.mov").let { it.drop(it.indexOf("-i")) }.after("-c:v"))
        assertEquals("a decoder keeps its name", "h264", words("-c:v h264 -i {in} {out}.mov").after("-c:v"))
        for (c in listOf("-i {in} -c copy {out}.mp4", "-i {in} -vn {out}.mp4", "-i {in} {out}.gif", "-i {in} -c:v libsvtav1 {out}.mp4")) assertFalse(c, "libx264" in words(c))
        cmd("ffmpeg -i {in} -c copy {out}.mkv").let { p ->
            assertEquals(listOf("-i", input(0), "-c", "copy"), p.steps[0].args.dropLast(1)); assertEquals("mkv", p.ext); assertTrue(p.steps[0].args.last().endsWith("/out.mkv"))
        }
        assertEquals(listOf(input(0), input(1)), cmd("-i {in1} -i {in2} {out}", 2).steps[0].args.allAfter("-i"))
        assertEquals("mp4", cmd("-i {in} {out}").ext)
        assertEquals(PlanException.Reason.BAD_COMMAND, reason { cmd("-i {in} result.mp4") })
        assertEquals(PlanException.Reason.BAD_COMMAND, reason { cmd("-i film.mp4 {out}.mp4") })
        assertEquals(PlanException.Reason.BAD_COMMAND, reason { cmd("") })
    }

    @Test
    fun pathsInsideFilters() {
        // First the option value is escaped (\ ' :), then the whole filter description (\ ' [ ] , ;).
        assertEquals("""/a\\:b""", filterPath("/a:b"))
        assertEquals("""/a\,b\[c\]\;d""", filterPath("/a,b[c];d"))
        assertEquals("""/it\\\'s""", filterPath("/it's"))
        assertEquals("""/a\\\\b""", filterPath("""/a\b"""))
        assertEquals("/data/user/0/com.riyadm.Codeclyra/no_backup/work/x/motion.trf", filterPath("/data/user/0/com.riyadm.Codeclyra/no_backup/work/x/motion.trf"))
    }

    @Test
    fun reverseIsDoneInShortPieces() {
        val p = planner(spec(Tool.SPEED, v = VideoOpts(reverse = true, playbackSpeed = 2f), trim = TrimOpts(seg(1000 to 4000))), info(video(), audio(), ms = 10_000), dir = folder.root).plan()
        val pieces = p.steps.dropLast(1).map { it.args }
        assertTrue("a phone cannot hold 3 s of 1080p", pieces.size > 1)
        assertEquals("the pieces cover the part without gaps", 3.0, pieces.sumOf { it.after("-t")!!.toDouble() }, 0.001)
        assertEquals("1.000", pieces.first().after("-ss"))
        pieces.forEach { assertTrue(it.after("-vf")!!.endsWith("setpts=PTS/2,fps=30,reverse")) }
        assertEquals("areverse,atempo=2", p.steps.last().args.after("-filter:a:0"))
        assertEquals(1500, p.outDurationMs)
    }

    @Test
    fun slowAndFastSoundStaysInRange() {
        fun tempo(s: Float, keep: Boolean = true) = args(spec(v = VideoOpts(playbackSpeed = s), a = AudioOpts(keepPitch = keep)), info(video(), audio(), ms = 5000)).after("-filter:a:0")
        assertEquals("atempo=2,atempo=2,atempo=2", tempo(8f)); assertEquals("atempo=0.5,atempo=0.5", tempo(0.25f)); assertEquals("atempo=1.5", tempo(1.5f))
        assertEquals("aresample=48000,asetrate=72000,aresample=48000", tempo(1.5f, false))
    }

    @Test
    fun spaceIsEstimatedBeforeStarting() {
        assertEquals("a copy is as large as the source", 60_000_000L, planner(spec(v = VideoOpts(codec = VCodec.COPY)), clip).estimateBytes())
        assertEquals(20_000_000L, planner(spec(v = VideoOpts(rate = RateMode.TARGET_SIZE, targetBytes = 20_000_000)), clip).estimateBytes())
        assertNotNull(planner(spec(Tool.CONVERT_AUDIO, Container.WAV), info(audio())).estimateBytes())
        assertNull(planner(spec(Tool.CONVERT_AUDIO, Container.WAV), info(video())).estimateBytes())
    }

    // endregion
}

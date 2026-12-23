package com.riyadm.codeclyra.engine

import com.riyadm.codeclyra.media.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.ClassRule
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.math.abs

/** Runs planned commands with the ffmpeg of this computer and looks at the files that come out. */
class PlannerRunTest {
    companion object {
        @JvmField @ClassRule val shared = TemporaryFolder()

        private fun make(name: String, vararg args: String) = File(shared.root, name).also { if (!it.exists()) Host.ffmpeg(args.toList() + it.path) }
        private val fast = arrayOf("-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p")

        val clip by lazy { make("clip.mp4", "-f", "lavfi", "-i", "testsrc2=s=160x96:r=30:d=3", "-f", "lavfi", "-i", "sine=440:d=3", *fast, "-g", "30", "-c:a", "aac", "-metadata", "location=+23.8103+090.4125/", "-metadata", "creation_time=2024-05-06T07:08:09Z", "-metadata", "title=Test ü 日本") }
        /** Black for a second, then grey, then white, with a beep only in the last second. */
        val steps by lazy {
            make("steps.mp4", "-f", "lavfi", "-i", "color=black:s=160x96:r=25:d=1", "-f", "lavfi", "-i", "color=gray:s=160x96:r=25:d=1", "-f", "lavfi", "-i", "color=white:s=160x96:r=25:d=1", "-f", "lavfi", "-i", "sine=440:d=3,volume=enable='lt(t,2)':volume=0",
                "-filter_complex", "[0][1][2]concat=n=3[v]", "-map", "[v]", "-map", "3:a", *fast, "-c:a", "aac")
        }
        val silent by lazy { make("silent.mp4", "-f", "lavfi", "-i", "testsrc=s=96x160:r=25:d=2", *fast) }
        val long by lazy { make("long.mp4", "-f", "lavfi", "-i", "testsrc2=s=128x72:r=30000/1001:d=70", "-f", "lavfi", "-i", "sine=440:d=70", *fast, "-c:a", "aac") }
    }

    @get:Rule val folder = TemporaryFolder()
    private val dir get() = folder.root
    private val quick = VideoOpts(speed = SpeedPreset.ULTRAFAST)

    @Before
    fun host() = Host.need("libx264", "aac")

    private fun ref(f: File) = InputRef(f.path, f.name, f.length())
    private fun spec(tool: Tool, vararg f: File, c: Container = Container.MP4, v: VideoOpts = quick, a: AudioOpts = AudioOpts(), trim: TrimOpts = TrimOpts(), tracks: TrackOpts = TrackOpts(), meta: MetaOpts = MetaOpts(), merge: MergeOpts = MergeOpts()) =
        JobSpec(tool, f.map(::ref), c, v, a, tracks, meta, trim, merge)

    private fun plan(s: JobSpec, assets: Planner.Assets = Planner.Assets()) = Planner(s, s.inputs.map { Source(it, Host.probe(File(it.uri))) }, Caps(), dir, assets = assets).plan()
    private fun run(s: JobSpec, assets: Planner.Assets = Planner.Assets()) = Host.run(plan(s, assets), dir).also { assertTrue("no file", it.isNotEmpty()) }
    private fun one(s: JobSpec, assets: Planner.Assets = Planner.Assets()) = run(s, assets).single()
    private fun seconds(f: File, want: Double, off: Double = 0.1) = assertEquals("length of ${f.name}", want, Host.probe(f).durationMs / 1000.0, off)

    @Test
    fun filtersOpenFilesWithAwkwardNames() {
        val odd = File(dir, """it's 100%: a,b [c]; \d = ü""").apply { mkdirs() }
        val png = File(odd, "logo.png")
        Host.ffmpeg("-f", "lavfi", "-i", "color=white:s=32x32", "-frames:v", "1", "-update", "1", png.path)
        val srt = File(odd, "burn.srt").apply { writeText("1\n00:00:00,000 --> 00:00:03,000\nHello\n") }
        Host.ffmpeg("-f", "lavfi", "-i", "color=black:s=160x96:d=1", "-vf", "subtitles=filename=${filterPath(srt)}", "-f", "null", "-")
        val s = spec(Tool.WATERMARK, steps, v = quick.copy(watermark = Watermark(imageUri = "x", corner = Corner.CENTER, size = 0.5f, opacity = 1f)))
        val out = one(s, Planner.Assets(watermark = png))
        assertTrue("the logo shows on the black part", Host.brightness(out, "crop=16:16,").first() > 200)
    }

    @Test
    fun dateAndPlaceSurvive() {
        fun tags(m: MetaOpts, c: Container = Container.MP4) = dir.listFiles()!!.forEach { it.delete() }.let { Host.probe(one(spec(Tool.CONVERT, clip, c = c, meta = m))).tags }
        tags(MetaOpts()).let { assertTrue("$it", it["location"]!!.startsWith("+23.81") && it["creation_time"]!!.startsWith("2024-05-06T07:08:09") && it["title"] == "Test ü 日本") }
        tags(MetaOpts(removeLocation = true)).let { t -> assertTrue("$t", t.keys.none { "location" in it } && t["title"] != null && t["creation_time"]!!.startsWith("2024")) }
        tags(MetaOpts(keep = false)).let { t -> assertTrue("$t", t.keys.none { "location" in it || it == "title" || it == "creation_time" }) }
        tags(MetaOpts(edits = mapOf("title" to "New = \"x\""))).let { assertEquals("New = \"x\"", it["title"]) }
    }

    @Test
    fun cutsAreExact() {
        seconds(one(spec(Tool.TRIM_VIDEO, steps, trim = TrimOpts(listOf(Segment(500, 1700))))), 1.2)
        dir.listFiles()!!.forEach { it.delete() }
        // Without the grey second, black is followed by white at once.
        val out = one(spec(Tool.TRIM_VIDEO, steps, trim = TrimOpts(listOf(Segment(1000, 2000)), remove = true)))
        seconds(out, 2.0)
        val light = Host.brightness(out)
        assertTrue("$light", light[23] < 20 && light[27] > 230)
        assertTrue("sound moved along", Host.loudness(out, 0.1, 0.7) < -60 && Host.loudness(out, 1.2, 0.6) > -40)
    }

    @Test
    fun partsKeepTheirOrder() {
        val out = one(spec(Tool.TRIM_VIDEO, steps, trim = TrimOpts(listOf(Segment(2000, 3000), Segment(0, 1000)))))
        val light = Host.brightness(out)
        assertTrue("white first, as chosen: $light", light[5] > 230 && light[45] < 20)
    }

    @Test
    fun reverseWithTrimAndSpeed() {
        val out = one(spec(Tool.SPEED, steps, v = quick.copy(reverse = true, playbackSpeed = 2f), trim = TrimOpts(listOf(Segment(0, 3000)))))
        seconds(out, 1.5)
        val light = Host.brightness(out)
        assertTrue("$light", light.first() > 230 && light.last() < 20)
        assertTrue("the beep now comes first", Host.loudness(out, 0.05, 0.3) > -40 && Host.loudness(out, 0.8, 0.5) < -60)
    }

    @Test
    fun mergeWithASilentUprightClip() {
        MergeMode.entries.forEach { m ->
            dir.listFiles()!!.forEach { it.delete() }
            val out = one(spec(Tool.MERGE_VIDEO, clip, silent, merge = MergeOpts(m)))
            seconds(out, if (m == MergeMode.SEQUENCE) 5.0 else 3.0)
            assertEquals("$m", 1, Host.probe(out).audios.size)
        }
        dir.listFiles()!!.forEach { it.delete() }
        seconds(one(spec(Tool.MERGE_VIDEO, clip, silent, clip, merge = MergeOpts(crossfadeMs = 400))), 7.2)
    }

    @Test
    fun joiningWithoutEncoding() {
        val out = one(spec(Tool.MERGE_VIDEO, clip, clip, merge = MergeOpts(lossless = true)))
        seconds(out, 6.0, 0.15)
        assertEquals(180, Host.frames(out))
    }

    /** The same video, once in one go and once with a stop after the second piece, must have the same frames. */
    @Test
    fun continuedEncodesLoseNothing() {
        for ((v, t) in listOf(quick to TrimOpts(), quick.copy(playbackSpeed = 0.75f) to TrimOpts(listOf(Segment(3_000, 64_000))), quick.copy(fps = 24.0) to TrimOpts())) {
            val s = spec(Tool.CONVERT, long, v = v.copy(shortSide = 48), trim = t)
            val whole = Host.run(plan(s), dir).single().let { f -> Host.frames(f) to Host.probe(f).durationMs }
            dir.listFiles()!!.forEach { it.delete() }
            val p = plan(s)
            val parts = Host.run(p, dir, stopAfter = 2).single()
            assertTrue("run 1 did not run", File(dir, "run1.csv").exists())
            assertTrue("the picture stands still for ${Host.longestFrame(parts)} s", Host.longestFrame(parts) < 0.15)
            assertEquals("frames", whole.first, Host.frames(parts))
            assertTrue("length ${whole.second} and ${Host.probe(parts).durationMs}", abs(whole.second - Host.probe(parts).durationMs) <= 60)
            assertEquals("${p.outDurationMs}", p.outDurationMs.toDouble(), Host.probe(parts).durationMs.toDouble(), 120.0)
            dir.listFiles()!!.forEach { it.delete() }
        }
    }

    /** In many files sound and picture do not start together. That must survive the pieces of a long video. */
    @Test
    fun soundAndPictureStayTogether() {
        for (ext in listOf("mp4", "ts", "mkv")) for (late in listOf(0.52, -0.4)) {
            val source = File(shared.root, "apart.$ext")
            Host.ffmpeg(*(if (late > 0) arrayOf("-itsoffset", "$late") else emptyArray()), "-i", long.path, *(if (late < 0) arrayOf("-itsoffset", "${-late}") else emptyArray()), "-i", long.path, "-map", "0:v", "-map", "1:a", "-c", "copy", source.path)
            val was = Host.pictureAfterSound(source)
            assertEquals("the test file itself", late, was, 0.06)
            // Going on inside a transport stream needs the seek patch, which the ffmpeg of this computer lacks.
            for (stop in if (ext == "ts") listOf(0) else listOf(0, 1)) {
                val out = Host.run(plan(spec(Tool.CONVERT, source, c = Container.MKV, v = quick.copy(shortSide = 48))), dir, stopAfter = stop).single()
                assertEquals("$ext, picture $late s after the sound, stopped after $stop", was, Host.pictureAfterSound(out), 0.03)
                assertTrue("$ext $late: the picture stands still for ${Host.longestFrame(out)} s", Host.longestFrame(out) < 0.1)
                assertEquals("$ext $late", Host.frames(source), Host.frames(out))
                dir.listFiles()!!.forEach { it.delete() }
            }
        }
    }

    /** Screen recordings and phones in the dark deliver pictures at uneven times. */
    @Test
    fun irregularVideoKeepsEveryPicture() {
        val gap = File(shared.root, "gap.mp4")
        Host.ffmpeg("-i", long.path, "-vf", "select='not(between(t,20,22.5))'", "-fps_mode", "passthrough", "-enc_time_base", "1/90000", *fast, "-an", gap.path)
        // This one states only the average, which looks like a fixed rate.
        val hidden = File(shared.root, "gap.mkv")
        Host.ffmpeg("-i", gap.path, "-c", "copy", hidden.path)
        for (f in listOf(gap, hidden)) for (short in listOf(false, true)) {
            val out = one(spec(Tool.CONVERT, f, c = Container.MKV, v = quick.copy(shortSide = 48), trim = if (short) TrimOpts(listOf(Segment(15_000, 30_000))) else TrimOpts()))
            assertEquals("${f.name} $short", if (short) Host.times(f).count { it in 14.9995..29.9995 } else Host.frames(f), Host.frames(out))
            dir.listFiles()!!.forEach { it.delete() }
            if (short) continue
            for (stop in 1..2) {
                assertEquals("${f.name}, stopped after $stop", Host.frames(f), Host.frames(Host.run(plan(spec(Tool.CONVERT, f, c = Container.MKV, v = quick.copy(shortSide = 48))), dir, stopAfter = stop).single()))
                dir.listFiles()!!.forEach { it.delete() }
            }
        }
    }

    @Test
    fun soundWithoutLossIsCutToTheSample() {
        for ((name, codec) in listOf("a.wav" to "pcm_s24le", "a.flac" to "flac")) {
            val source = File(shared.root, name)
            Host.ffmpeg("-f", "lavfi", "-i", "sine=440:r=48000:d=9", "-c:a", codec, *(if (codec == "flac") arrayOf("-sample_fmt", "s32") else emptyArray()), source.path)
            val out = one(spec(Tool.TRIM_AUDIO, source, c = Container.fromExt(source.extension)!!, trim = TrimOpts(listOf(Segment(1_000, 6_500)))))
            assertEquals(name, 5_500.0, Host.probe(out).durationMs.toDouble(), 2.0)
            assertEquals("the samples keep their depth", Host.probe(source).audio!!.codec, Host.probe(out).audio!!.codec)
            out.delete()
        }
    }

    @Test
    fun targetSizeIsMet() {
        val s = spec(Tool.COMPRESS, long, v = quick.copy(rate = RateMode.TARGET_SIZE, targetBytes = 2_000_000), a = AudioOpts(codec = ACodec.AAC, bitrateKbps = 64))
        val size = one(s).length()
        assertTrue("$size bytes", size in 1_600_000..2_060_000)
    }

    @Test
    fun hdrSourcesStayHdrOrBecomeSdr() {
        Host.need("libx265")
        val hdr = File(dir, "hdr.mp4")
        Host.ffmpeg("-f", "lavfi", "-i", "testsrc2=s=160x96:r=25:d=1", "-vf", "zscale=tin=bt709:min=bt709:pin=bt709:rin=tv:t=arib-std-b67:m=bt2020nc:p=bt2020:r=tv,format=yuv420p10le", "-c:v", "libx265", "-preset", "ultrafast", "-x265-params", "log-level=error", "-color_primaries", "bt2020", "-color_trc", "arib-std-b67", "-colorspace", "bt2020nc", hdr.path)
        assertEquals(Hdr.HLG, Host.probe(hdr).video!!.hdr)
        val kept = Host.probe(one(spec(Tool.CONVERT, hdr, v = quick.copy(codec = VCodec.HEVC)))).video!!
        assertEquals(Hdr.HLG to 10, kept.hdr to kept.bitDepth)
        File(dir, "out.mp4").delete()
        val sdr = Host.probe(one(spec(Tool.CONVERT, hdr))).video!!
        assertEquals(Hdr.NONE to 8, sdr.hdr to sdr.bitDepth)
    }

    @Test
    fun shapesAndTurns() {
        val turned = File(dir, "turned.mp4")
        Host.ffmpeg("-display_rotation", "-90", "-i", clip.path, "-c", "copy", turned.path)
        assertEquals(90, Host.probe(turned).video!!.rotation)
        for (f in FitMode.entries) {
            val v = Host.probe(one(spec(Tool.CONVERT, turned, v = quick.copy(aspectW = 1, aspectH = 1, shortSide = 128, fit = f)))).video!!
            assertEquals("$f", 128 to 128, v.displayWidth to v.displayHeight)
            File(dir, "out.mp4").delete()
        }
        val crop = Host.probe(one(spec(Tool.CROP, turned, v = quick.copy(crop = CropRect(0f, 0f, 1f, 0.5f))))).video!!
        assertEquals("half of an upright picture", Triple(96, 80, 0), Triple(crop.displayWidth, crop.displayHeight, crop.rotation))
    }

    @Test
    fun subtitlesAndMusic() {
        val srt = File(dir, "s.srt").apply { writeText("1\n00:00:00,500 --> 00:00:02,000\nHallo বাংলা\n") }
        val sub = TrackOpts(externalSubtitles = listOf(ExternalTrack(srt.path, "s.srt", "deu")))
        listOf(Container.MP4, Container.MKV).forEach { c ->
            val i = Host.probe(one(spec(Tool.SUBTITLES, clip, c = c, tracks = sub)))
            assertEquals("$c", "deu", i.subtitles.single().language)
            dir.listFiles { f -> f.name.startsWith("out") }!!.forEach { it.delete() }
        }
        val music = TrackOpts(externalAudio = listOf(ExternalTrack(steps.path, "steps.mp4")), mixExternal = true)
        val out = one(spec(Tool.REPLACE_AUDIO, clip, a = AudioOpts(originalVolume = 0), tracks = music))
        assertTrue("only the new sound", Host.loudness(out, 0.2, 1.5) < -60 && Host.loudness(out, 2.2, 0.6) > -40)
        seconds(out, 3.0)
    }

    /** Every pair that was added to the list of file types, with what the finished file has to contain. */
    @Test
    fun rarePairsOfCodecAndFileType() {
        Host.need("libx265", "libvpx", "libvpx-vp9", "libvorbis")
        listOf(
            Triple(Container.AVI, VCodec.DIVX, ACodec.FLAC), Triple(Container.AVI, VCodec.HEVC, ACodec.MP3), Triple(Container.AVI, VCodec.VP9, ACodec.MP3), Triple(Container.AVI, VCodec.VP8, ACodec.MP3),
            Triple(Container.WMV, VCodec.H264, ACodec.WMA2), Triple(Container.MOV, VCodec.FLV1, ACodec.MP2), Triple(Container.VOB, VCodec.MPEG1, ACodec.AC3),
            Triple(Container.MTS, VCodec.MPEG4, ACodec.EAC3), Triple(Container.MTS, VCodec.MPEG1, ACodec.AC3), Triple(Container.MP4, VCodec.H264, ACodec.MP2),
        ).forEach { (c, v, a) ->
            val i = Host.probe(one(spec(Tool.CONVERT, clip, c = c, v = quick.copy(codec = v), a = AudioOpts(codec = a))))
            assertEquals("$c $v $a", v.probe, i.video?.codec)
            // MPEG audio in MP4 carries no layer, so FFmpeg calls all of it MP3.
            assertTrue("$c $v $a: ${i.audio?.codec}", i.audio?.codec == a.probe || (a == ACodec.MP2 && i.audio?.codec == "mp3"))
            dir.listFiles()!!.forEach { it.delete() }
        }
        val sound = Host.probe(one(spec(Tool.EXTRACT_AUDIO, clip, c = Container.MP4_SOUND)))
        assertEquals("aac" to null, sound.audio?.codec to sound.video)
        dir.listFiles()!!.forEach { it.delete() }
        for ((rate, ch) in listOf(8000 to 1, 12000 to 2, 22050 to 1, 48000 to 1, 48000 to 6)) for (kbps in listOf(48, 0, 320)) one(spec(Tool.CONVERT_AUDIO, clip, c = Container.OGG, a = AudioOpts(sampleRate = rate, channels = ch, bitrateKbps = kbps)))
    }

    /** Longer videos are written in pieces first, and AVI is particular about what goes in afterwards. */
    @Test
    fun longVideosFitIntoAvi() {
        Host.need("libx265")
        for (c in listOf(VCodec.H264, VCodec.HEVC)) {
            val s = spec(Tool.CONVERT, long, c = Container.AVI, v = quick.copy(codec = c, fps = 10.0, encoder = EncoderPref.SOFTWARE))
            assertTrue("written in pieces", plan(s).resumable != null)
            val i = Host.probe(one(s))
            assertEquals(c.probe, i.video?.codec)
            assertEquals(70.0, i.durationMs / 1000.0, 0.5)
            dir.listFiles()!!.forEach { it.delete() }
        }
        assertEquals("copied from MP4", "h264", Host.probe(one(spec(Tool.CONVERT, clip, c = Container.AVI, v = quick.copy(codec = VCodec.COPY)))).video?.codec)
    }

    @Test
    fun clipsAreShortenedAndSilencedBeforeJoining() {
        fun join(m: MergeOpts, vararg r: InputRef) = one(spec(Tool.MERGE_VIDEO, clip, merge = m).copy(inputs = r.toList())).also { f -> dir.listFiles()!!.filter { it != f }.forEach { it.delete() } }
        val white = ref(steps).copy(fromMs = 2000)
        val black = ref(steps).copy(untilMs = 1000)
        join(MergeOpts(), white, black).let { f ->
            seconds(f, 2.0)
            val light = Host.brightness(f)
            assertTrue("the end of one, then the start of the other: $light", light[5] > 230 && light[40] < 20)
            assertTrue("the beep belongs to the first", Host.loudness(f, 0.1, 0.7) > -40 && Host.loudness(f, 1.2, 0.6) < -60)
        }
        join(MergeOpts(), white.copy(muted = true), ref(clip)).let { f -> assertTrue("only the second is heard", Host.loudness(f, 0.1, 0.7) < -60 && Host.loudness(f, 1.5, 1.0) > -40) }
        join(MergeOpts(MergeMode.SIDE_BY_SIDE), white, white).let { seconds(it, 1.0) }
        join(MergeOpts(MergeMode.SIDE_BY_SIDE, takeTurns = true), ref(silent), white).let { f ->
            seconds(f, 3.0)
            assertTrue("the beep waits for its clip", Host.loudness(f, 0.2, 1.5) < -60 && Host.loudness(f, 2.2, 0.6) > -40)
        }
        dir.listFiles()!!.forEach { it.delete() }
        val sound = one(spec(Tool.MERGE_AUDIO, clip, c = Container.M4A).copy(inputs = listOf(white, ref(clip).copy(untilMs = 500))))
        seconds(sound, 1.5)
    }

    @Test
    fun rawVideoBecomesAProperFile() {
        val raw = File(dir, "raw.h264").also { Host.ffmpeg("-i", clip.path, "-c:v", "copy", "-an", "-bsf:v", "h264_mp4toannexb", it.path) }
        val bare = Host.probe(raw)
        assertEquals("the file does not say", 0, bare.durationMs)
        val s = spec(Tool.CONVERT, raw)
        Host.run(Planner(s, listOf(Source(ref(raw), bare.copy(durationMs = 3000))), Caps(), dir).plan(), dir).single().let { assertEquals(90, Host.frames(it)) }
    }

    @Test
    fun searchSettingsMatchTheFinalEncode() {
        // The search measures samples with one set of options; a different set for the real run would make its answer worthless.
        val s = spec(Tool.COMPRESS, clip, v = quick.copy(codec = VCodec.H264, rate = RateMode.SMART))
        val p = Planner(s, listOf(Source(ref(clip), Host.probe(clip))), Caps(), dir, Tuning(quality = 27))
        val sample = p.sampleEncoder(Host.probe(clip), VCodec.H264, 3000)
        val final = p.plan().steps.last().args
        assertEquals("27", sample.after("-crf"))
        assertTrue("$final", final.windowed(sample.size).any { it == sample })
        assertNull(p.plan().resumable)
    }
}

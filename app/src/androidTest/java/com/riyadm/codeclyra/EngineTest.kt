package com.riyadm.codeclyra

import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.core.net.toUri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.riyadm.codeclyra.data.AppSettings
import com.riyadm.codeclyra.data.Job
import com.riyadm.codeclyra.data.JobState
import com.riyadm.codeclyra.engine.DeviceCaps
import com.riyadm.codeclyra.engine.Source
import com.riyadm.codeclyra.engine.Planner
import com.riyadm.codeclyra.engine.FfmpegException
import com.riyadm.codeclyra.engine.Caps
import com.riyadm.codeclyra.engine.JobRunner
import com.riyadm.codeclyra.media.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs

/** Runs real conversions through the whole pipeline, from probing to the published file. */
@RunWith(AndroidJUnit4::class)
class EngineTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val graph = (ctx.applicationContext as App).graph
    private val dir = File(ctx.filesDir, "test").apply { mkdirs() }
    private val settings = AppSettings(loaded = true)
    private val only = InstrumentationRegistry.getArguments().getString("only").orEmpty().split(',').filter { it.isNotEmpty() }
    private val report = StringBuilder()
    private val failures = mutableListOf<String>()

    private fun ref(f: File, kind: Kind = Kind.VIDEO) = InputRef(Uri.fromFile(f).toString(), f.name, f.length(), 0, kind)

    private fun make(name: String, vararg args: String): File = File(dir, name).also { f -> if (!f.exists()) runBlocking { graph.ffmpeg.run(args.toList() + f.absolutePath) } }

    private lateinit var clip: File
    private lateinit var portrait: File
    private lateinit var sound: File
    private lateinit var song: File
    private lateinit var hdr: File
    private lateinit var srt: File

    @Before
    fun media() {
        clip = make("clip.mp4", "-f", "lavfi", "-i", "testsrc2=s=640x360:r=30:d=3", "-f", "lavfi", "-i", "sine=440:d=3", "-f", "lavfi", "-i", "sine=880:d=3", "-map", "0", "-map", "1", "-map", "2",
            "-c:v", "libx264", "-preset", "veryfast", "-pix_fmt", "yuv420p", "-g", "30", "-c:a", "aac", "-metadata:s:a:0", "language=eng", "-metadata:s:a:1", "language=deu", "-metadata", "location=+23.8103+090.4125/", "-metadata", "creation_time=2024-05-06T07:08:09Z", "-metadata", "title=Test ü 日本")
        portrait = make("portrait odd.mp4", "-f", "lavfi", "-i", "testsrc=s=202x358:r=25:d=2", "-f", "lavfi", "-i", "sine=300:d=2", "-c:v", "libx264", "-pix_fmt", "yuv420p", "-c:a", "aac", "-ac", "1")
        sound = make("sound.wav", "-f", "lavfi", "-i", "sine=500:d=4", "-ac", "2")
        song = make("song.mp3", "-f", "lavfi", "-i", "sine=600:d=2", "-c:a", "libmp3lame")
        hdr = make("hdr.mp4", "-f", "lavfi", "-i", "testsrc2=s=640x360:r=30:d=2", "-vf", "zscale=tin=bt709:min=bt709:pin=bt709:rin=tv:t=arib-std-b67:m=bt2020nc:p=bt2020:r=tv,format=yuv420p10le", "-c:v", "libx265", "-preset", "ultrafast", "-x265-params", "log-level=error",
            "-color_primaries", "bt2020", "-color_trc", "arib-std-b67", "-colorspace", "bt2020nc", "-tag:v", "hvc1")
        srt = File(dir, "subs.srt").apply { writeText("1\n00:00:00,200 --> 00:00:01,500\nHello বাংলা عربي\n\n2\n00:00:01,600 --> 00:00:02,800\nSecond line\n") }
    }

    /** Runs a job, checks the result, deletes it again, and returns its description. */
    private fun check(label: String, spec: JobSpec, files: Int? = 1, seconds: Double? = null, tolerance: Double = 0.35, inspect: (MediaInfo) -> String? = { null }): Job? {
        val t0 = SystemClock.elapsedRealtime()
        val job = runBlocking { graph.runner.run(Job(spec = spec), settings) {} }
        val ms = SystemClock.elapsedRealtime() - t0
        var problem: String? = null
        if (job.state != JobState.DONE) problem = "${job.state} ${job.error} ${job.log.take(500)} … ${job.log.takeLast(700)}"
        else {
            if (files != null && job.outputs.size != files) problem = "expected $files files, got ${job.outputs.size}"
            val o = job.outputs.first()
            if (o.name.count { it == '.' } != 1) problem = "bad name ${o.name}"
            if (!o.mime.startsWith("image/")) {
                val info = runCatching { runBlocking { graph.ffmpeg.probe(InputRef(o.uri, o.name, o.size)) } }.getOrElse { problem = "cannot read result: $it"; null }
                if (info != null) {
                    if (seconds != null && abs(info.durationMs / 1000.0 - seconds) > tolerance) problem = "length ${info.durationMs} ms, wanted $seconds s"
                    inspect(info)?.let { problem = it }
                }
            }
        }
        report.append(if (problem == null) "ok   " else "FAIL ").append(label).append(" ${ms}ms ${job.outputBytes / 1000}kB ${job.outputs.firstOrNull()?.name}${if (job.fellBack) " (software fallback)" else ""}\n")
        if (problem != null) failures += "$label: $problem"
        job.outputs.forEach { runCatching { ctx.contentResolver.delete(it.uri.toUri(), null, null) } }
        return job
    }

    private fun finish() {
        report.lines().forEach { Log.i("EngineTest", it) }
        failures.forEach { f -> f.chunked(3000).forEach { Log.e("EngineTest", it) } }
        assertTrue(failures.joinToString("\n\n"), failures.isEmpty())
    }

    @Test
    fun everyVideoFormatAndCodec() {
        for (c in Container.videoOutputs.filter { only.isEmpty() || it.ext in only }) for (v in c.video) for (hw in listOf(false, true)) {
            if (hw && v !in DeviceCaps.caps.hardware) continue
            check("${c.ext}/${v.name}${if (hw) "/hw" else ""}", JobSpec(Tool.CONVERT, listOf(ref(clip)), c, VideoOpts(codec = v, encoder = if (hw) EncoderPref.HARDWARE else EncoderPref.SOFTWARE, speed = SpeedPreset.VERYFAST)), seconds = 3.0) { i ->
                when { i.video?.codec != v.probe -> "video is ${i.video?.codec}"; i.audio?.codec !in c.copyAudio -> "audio is ${i.audio?.codec}"; else -> null }
            }
        }
        for (c in Container.videoOutputs.filter { only.isEmpty() || it.ext in only }) for (a in c.audio) check("${c.ext}/audio ${a.name}", JobSpec(Tool.CONVERT, listOf(ref(clip)), c, VideoOpts(speed = SpeedPreset.ULTRAFAST), AudioOpts(codec = a)), seconds = 3.0) { i -> if (i.audio?.codec != a.probe && !(a == ACodec.MP2 && c == Container.MP4 && i.audio?.codec == "mp3")) "audio is ${i.audio?.codec}" else null }
        finish()
    }

    @Test
    fun everyAudioFormat() {
        for (c in Container.audioOutputs) for (a in c.audio) {
            check("${c.ext}/${a.name}", JobSpec(Tool.CONVERT_AUDIO, listOf(ref(sound, Kind.AUDIO)), c, audio = AudioOpts(codec = a)), seconds = if (c == Container.AAC) null else 4.0) { i -> if (i.audio?.codec != a.probe) "audio is ${i.audio?.codec}" else null }
            if (a.vbr != null) check("${c.ext}/${a.name}/vbr", JobSpec(Tool.CONVERT_AUDIO, listOf(ref(sound, Kind.AUDIO)), c, audio = AudioOpts(codec = a, vbr = true)), seconds = 4.0)
        }
        check("extract mp3", JobSpec(Tool.EXTRACT_AUDIO, listOf(ref(clip)), Container.MP3), seconds = 3.0) { if (it.video != null) "still has video" else null }
        check("extract copy", JobSpec(Tool.EXTRACT_AUDIO, listOf(ref(clip)), Container.M4A, audio = AudioOpts(codec = ACodec.COPY)), seconds = 3.0)
        check("mono 22050", JobSpec(Tool.CONVERT_AUDIO, listOf(ref(sound, Kind.AUDIO)), Container.MP3, audio = AudioOpts(sampleRate = 22050, channels = 1, bitrateKbps = 64)), seconds = 4.0) { val x = it.audio!!; if (x.sampleRate != 22050 || x.channels != 1) "${x.sampleRate} ${x.channels}" else null }
        check("clean", JobSpec(Tool.CLEAN_AUDIO, listOf(ref(sound, Kind.AUDIO)), Container.M4A, audio = AudioOpts(denoise = 2, normalize = true, fadeInMs = 500, fadeOutMs = 500, volume = 150)), seconds = 4.0)
        check("trim keep", JobSpec(Tool.TRIM_AUDIO, listOf(ref(sound, Kind.AUDIO)), Container.MP3, trim = TrimOpts(listOf(Segment(1000, 2500)))), seconds = 1.5)
        check("trim remove", JobSpec(Tool.TRIM_AUDIO, listOf(ref(sound, Kind.AUDIO)), Container.MP3, trim = TrimOpts(listOf(Segment(1000, 2500)), remove = true)), seconds = 2.5)
        check("trim lossless", JobSpec(Tool.TRIM_AUDIO, listOf(ref(song, Kind.AUDIO)), Container.MP3, trim = TrimOpts(listOf(Segment(500, 1500)), lossless = true)), seconds = 1.0)
        check("join", JobSpec(Tool.MERGE_AUDIO, listOf(ref(sound, Kind.AUDIO), ref(song, Kind.AUDIO)), Container.M4A), seconds = 6.0)
        check("join crossfade", JobSpec(Tool.MERGE_AUDIO, listOf(ref(sound, Kind.AUDIO), ref(song, Kind.AUDIO), ref(clip)), Container.MP3, merge = MergeOpts(crossfadeMs = 1000)), seconds = 7.0)
        check("join lossless", JobSpec(Tool.MERGE_AUDIO, listOf(ref(song, Kind.AUDIO), ref(song, Kind.AUDIO)), Container.MP3, merge = MergeOpts(lossless = true)), seconds = 4.0)
        finish()
    }

    @Test
    fun everyTool() {
        val fast = VideoOpts(speed = SpeedPreset.ULTRAFAST)
        fun size(w: Int, h: Int): (MediaInfo) -> String? = { i -> i.video!!.let { if (it.displayWidth != w || it.displayHeight != h) "size ${it.displayWidth}x${it.displayHeight}" else null } }
        check("remux", JobSpec(Tool.CONVERT, listOf(ref(clip)), Container.MKV, VideoOpts(codec = VCodec.COPY)), seconds = 3.0)
        check("date and place", JobSpec(Tool.CONVERT, listOf(ref(clip)), Container.MP4, fast), seconds = 3.0) { if (it.tags["location"]?.startsWith("+23.81") != true || it.tags["creation_time"]?.startsWith("2024-05-06") != true || it.tags["title"] != "Test ü 日本") "tags ${it.tags}" else null }
        check("strip tags", JobSpec(Tool.CONVERT, listOf(ref(clip)), Container.MP4, VideoOpts(codec = VCodec.COPY), meta = MetaOpts(keep = false))) { if ("location" in it.tags || "title" in it.tags) "tags ${it.tags}" else null }
        check("strip location", JobSpec(Tool.CONVERT, listOf(ref(clip)), Container.MP4, VideoOpts(codec = VCodec.COPY), meta = MetaOpts(removeLocation = true))) { if ("location" in it.tags || "title" !in it.tags) "tags ${it.tags}" else null }
        check("odd size", JobSpec(Tool.CONVERT, listOf(ref(portrait)), Container.MP4, fast), seconds = 2.0)
        check("360p to 240p 15fps", JobSpec(Tool.CONVERT, listOf(ref(clip)), Container.MP4, fast.copy(shortSide = 240, fps = 15.0))) { size(426, 240)(it) ?: if (abs(it.video!!.fps - 15) > 0.5) "fps ${it.video!!.fps}" else null }
        check("custom size", JobSpec(Tool.CONVERT, listOf(ref(clip)), Container.MP4, fast.copy(customWidth = 500, customHeight = 400)), inspect = size(500, 400))
        check("rotate flip", JobSpec(Tool.CONVERT, listOf(ref(clip)), Container.MP4, fast.copy(rotate = 90, flipH = true, flipV = true)), inspect = size(360, 640))
        for (f in FitMode.entries) check("9:16 $f", JobSpec(Tool.CONVERT, listOf(ref(clip)), Container.MP4, fast.copy(aspectW = 9, aspectH = 16, shortSide = 360, fit = f)), inspect = { i -> i.video!!.let { if (abs(it.displayWidth * 16.0 / 9 / it.displayHeight - 1) > 0.02) "size ${it.displayWidth}x${it.displayHeight}" else null } })
        check("crop", JobSpec(Tool.CROP, listOf(ref(clip)), Container.MP4, fast.copy(crop = CropRect(0.25f, 0.1f, 0.75f, 0.9f))), inspect = size(320, 288))
        check("picture fixes", JobSpec(Tool.CONVERT, listOf(ref(clip)), Container.MP4, fast.copy(brightness = 0.1f, contrast = 1.2f, saturation = 0.5f, denoise = true, sharpen = true, deinterlace = true, fadeInMs = 500, fadeOutMs = 500)), seconds = 3.0)
        for (s in listOf(0.5f, 2f, 4f)) check("speed $s", JobSpec(Tool.SPEED, listOf(ref(clip)), Container.MP4, fast.copy(playbackSpeed = s, smoothSlowMotion = s < 1, fps = if (s < 1) 30.0 else 0.0)), seconds = 3.0 / s)
        check("speed pitch", JobSpec(Tool.SPEED, listOf(ref(clip)), Container.MP4, fast.copy(playbackSpeed = 1.5f), AudioOpts(keepPitch = false)), seconds = 2.0)
        check("reverse", JobSpec(Tool.SPEED, listOf(ref(clip)), Container.MP4, fast.copy(reverse = true)), seconds = 3.0)
        check("trim exact", JobSpec(Tool.TRIM_VIDEO, listOf(ref(clip)), Container.MP4, fast, trim = TrimOpts(listOf(Segment(700, 1900)))), seconds = 1.2, tolerance = 0.12)
        check("trim two parts", JobSpec(Tool.TRIM_VIDEO, listOf(ref(clip)), Container.MP4, fast, trim = TrimOpts(listOf(Segment(200, 1000), Segment(2000, 2600)))), seconds = 1.4, tolerance = 0.12)
        check("trim remove", JobSpec(Tool.TRIM_VIDEO, listOf(ref(clip)), Container.MP4, fast, trim = TrimOpts(listOf(Segment(1000, 2000)), remove = true)), seconds = 2.0, tolerance = 0.12)
        check("trim lossless", JobSpec(Tool.TRIM_VIDEO, listOf(ref(clip)), Container.MP4, trim = TrimOpts(listOf(Segment(1000, 2000)), lossless = true)), seconds = 1.0, tolerance = 1.1)
        check("trim lossless parts", JobSpec(Tool.TRIM_VIDEO, listOf(ref(clip)), Container.MP4, trim = TrimOpts(listOf(Segment(0, 1000), Segment(2000, 3000)), lossless = true)), seconds = 2.0, tolerance = 0.3)
        check("trim files", JobSpec(Tool.TRIM_VIDEO, listOf(ref(clip)), Container.MP4, fast, trim = TrimOpts(listOf(Segment(0, 1000), Segment(2000, 3000)), separateFiles = true)), files = 2, seconds = 1.0)
        check("split", JobSpec(Tool.SPLIT, listOf(ref(clip)), Container.MP4, fast, split = SplitOpts(1000)), files = 3, seconds = 1.0)
        check("split lossless", JobSpec(Tool.SPLIT, listOf(ref(clip)), Container.MP4, split = SplitOpts(parts = 3), trim = TrimOpts(lossless = true)), files = 3)
        val two = listOf(ref(clip), ref(portrait))
        for (m in MergeMode.entries) check("join $m", JobSpec(Tool.MERGE_VIDEO, two, Container.MP4, fast, merge = MergeOpts(m)), seconds = if (m == MergeMode.SEQUENCE) 5.0 else 3.0)
        check("join crossfade music", JobSpec(Tool.MERGE_VIDEO, two + ref(hdr), Container.MP4, fast, merge = MergeOpts(crossfadeMs = 500), tracks = TrackOpts(externalAudio = listOf(ExternalTrack(Uri.fromFile(song).toString(), "song.mp3")))), seconds = 6.0)
        check("join lossless", JobSpec(Tool.MERGE_VIDEO, listOf(ref(clip), ref(clip)), Container.MP4, merge = MergeOpts(lossless = true)), seconds = 6.0)
        check("gif", JobSpec(Tool.GIF, listOf(ref(clip)), Container.GIF, trim = TrimOpts(listOf(Segment(0, 1500))), gif = GifOpts(10, 240)))
        check("webp", JobSpec(Tool.GIF, listOf(ref(clip)), Container.WEBP, trim = TrimOpts(listOf(Segment(0, 1500))), gif = GifOpts(10, 240)))
        check("pictures", JobSpec(Tool.FRAMES, listOf(ref(clip)), Container.MP4, frames = FrameOpts(1000)), files = 3)
        check("one picture", JobSpec(Tool.FRAMES, listOf(ref(clip)), Container.MP4, frames = FrameOpts(single = true, atMs = 1500, png = true)))
        check("steady", JobSpec(Tool.STABILIZE, listOf(ref(clip)), Container.MP4, fast.copy(stabilize = 15)), seconds = 3.0)
        val sub = TrackOpts(externalSubtitles = listOf(ExternalTrack(Uri.fromFile(srt).toString(), "subs.srt", "eng")))
        for (c in listOf(Container.MP4, Container.MKV, Container.MOV)) check("subtitle track ${c.ext}", JobSpec(Tool.SUBTITLES, listOf(ref(clip)), c, tracks = sub), seconds = 3.0) { if (it.subtitles.size != 1) "${it.subtitles.size} subtitles" else null }
        check("subtitle webm", JobSpec(Tool.SUBTITLES, listOf(ref(clip)), Container.WEBM, fast, tracks = sub), seconds = 3.0) { if (it.subtitles.size != 1) "${it.subtitles.size} subtitles" else null }
        check("subtitle drawn", JobSpec(Tool.SUBTITLES, listOf(ref(clip)), Container.MP4, fast.copy(burnSubtitle = -2), tracks = sub), seconds = 3.0)
        check("watermark text", JobSpec(Tool.WATERMARK, listOf(ref(clip)), Container.MP4, fast.copy(watermark = Watermark("It's 100%: © Me, [you]; \\o/ বাংলা 😀"))), seconds = 3.0)
        val png = make("logo.png", "-f", "lavfi", "-i", "color=red:s=200x100", "-frames:v", "1", "-update", "1")
        check("watermark image", JobSpec(Tool.WATERMARK, listOf(ref(clip)), Container.MP4, fast.copy(watermark = Watermark(imageUri = Uri.fromFile(png).toString()))), seconds = 3.0)
        val music = TrackOpts(externalAudio = listOf(ExternalTrack(Uri.fromFile(song).toString(), "song.mp3")), mixExternal = true)
        check("replace sound", JobSpec(Tool.REPLACE_AUDIO, listOf(ref(clip)), Container.MP4, tracks = music, audio = AudioOpts(originalVolume = 0, loopExternal = true)), seconds = 3.0)
        check("mix sound", JobSpec(Tool.REPLACE_AUDIO, listOf(ref(clip)), Container.MP4, tracks = music, audio = AudioOpts(originalVolume = 50)), seconds = 3.0)
        check("more tracks", JobSpec(Tool.CONVERT, listOf(ref(clip)), Container.MKV, VideoOpts(codec = VCodec.COPY), tracks = TrackOpts(audio = listOf(1, 2), externalAudio = music.externalAudio))) { if (it.audios.size != 3) "${it.audios.size} tracks" else null }
        check("track language", JobSpec(Tool.CONVERT, listOf(ref(clip)), Container.MP4, VideoOpts(codec = VCodec.COPY), tracks = TrackOpts(audio = listOf(1, 2), languages = mapOf(2 to "fra")))) { if (it.audios.map { a -> a.language } != listOf("eng", "fra")) "${it.audios}" else null }
        check("no sound", JobSpec(Tool.CONVERT, listOf(ref(clip)), Container.MP4, fast, AudioOpts(codec = ACodec.NONE))) { if (it.audio != null) "has sound" else null }
        check("tags video", JobSpec(Tool.TAGS, listOf(ref(clip)), Container.MP4, meta = MetaOpts(edits = mapOf("title" to "New", "artist" to "Me")))) { if (it.tags["title"] != "New" || it.tags["artist"] != "Me") "${it.tags}" else null }
        check("tags mp3 cover", JobSpec(Tool.TAGS, listOf(ref(song, Kind.AUDIO)), Container.MP3, meta = MetaOpts(edits = mapOf("album" to "A"), coverUri = Uri.fromFile(png).toString()))) { if (it.tags["album"] != "A" || it.cover == null) "${it.tags} ${it.streams}" else null }
        check("repair", JobSpec(Tool.REPAIR, listOf(ref(clip)), Container.MP4), seconds = 3.0)
        check("command", JobSpec(Tool.COMMAND, listOf(ref(clip)), Container.MP4, command = "ffmpeg -i {in} -t 1 -vf \"scale=320:-2, hflip\" -c:a copy {out}.mp4"), seconds = 1.0, inspect = size(320, 180))
        check("hdr kept", JobSpec(Tool.CONVERT, listOf(ref(hdr)), Container.MP4, fast.copy(codec = VCodec.HEVC, encoder = EncoderPref.SOFTWARE))) { if (it.video?.hdr != Hdr.HLG || it.video?.bitDepth != 10) "${it.video}" else null }
        if (VCodec.AV1 !in Encoders.missing) check("hdr kept av1", JobSpec(Tool.CONVERT, listOf(ref(hdr)), Container.MP4, fast.copy(codec = VCodec.AV1))) { if (it.video?.hdr != Hdr.HLG) "${it.video}" else null }
        if (DeviceCaps.caps.hardware[VCodec.HEVC]?.tenBit == true) check("hdr kept hw", JobSpec(Tool.CONVERT, listOf(ref(hdr)), Container.MP4, VideoOpts(codec = VCodec.HEVC, encoder = EncoderPref.HARDWARE))) { if (it.video?.hdr != Hdr.HLG || it.video?.bitDepth != 10) "${it.video}" else null }
        check("hdr to sdr", JobSpec(Tool.CONVERT, listOf(ref(hdr)), Container.MP4, fast)) { if (it.video?.hdr != Hdr.NONE || it.video?.bitDepth != 8) "${it.video}" else null }
        finish()
    }

    @Test
    fun sizeAndQualityTargets() {
        val noisy = make("noisy.mp4", "-f", "lavfi", "-i", "testsrc2=s=1280x720:r=30:d=12", "-f", "lavfi", "-i", "sine=440:d=12", "-vf", "noise=alls=6:allf=t", "-c:v", "libx264", "-preset", "ultrafast", "-crf", "14", "-pix_fmt", "yuv420p", "-c:a", "aac")
        for (codec in listOf(VCodec.H264, VCodec.HEVC, VCodec.AV1, VCodec.VP9)) {
            val j = check("fit 3 MB ${codec.name}", JobSpec(Tool.COMPRESS, listOf(ref(noisy)), Container.MP4, VideoOpts(codec = codec, rate = RateMode.TARGET_SIZE, targetBytes = 3_000_000, speed = SpeedPreset.VERYFAST)), seconds = 12.0)
            if (j != null && (j.outputBytes > 3_000_000 || j.outputBytes < 2_000_000)) failures += "target size ${codec.name}: ${j.outputBytes}"
        }
        for (hw in listOf(EncoderPref.SOFTWARE, EncoderPref.HARDWARE)) {
            val j = check("smart 90 $hw", JobSpec(Tool.COMPRESS, listOf(ref(noisy)), Container.MP4, VideoOpts(codec = VCodec.HEVC, encoder = hw, rate = RateMode.SMART, smartScore = 90, speed = SpeedPreset.VERYFAST), keepIfLarger = true), seconds = 12.0)
            report.append("     score ${j?.score}\n")
            if (j?.score == null || j.score!! < 85) failures += "smart $hw score ${j?.score}"
        }
        finish()
    }

    /** Stops an encode half way, the way Android would, and checks that the second run continues it. */
    @Test
    fun continuesAfterInterruption() {
        val long = make("long.mp4", "-f", "lavfi", "-i", "testsrc2=s=1280x720:r=30:d=100", "-f", "lavfi", "-i", "sine=440:d=100", "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p", "-c:a", "aac")
        val job = Job(spec = JobSpec(Tool.CONVERT, listOf(ref(long)), Container.MP4, VideoOpts(codec = VCodec.H264, encoder = EncoderPref.SOFTWARE, speed = SpeedPreset.VERYFAST)))
        val work = graph.runner.workDir(job.id)
        runBlocking {
            val r = launch(Dispatchers.Default) { graph.runner.run(job, settings) {} }
            val list = File(work, "run0.csv")
            while (r.isActive && (!list.exists() || list.readLines().size < 2)) kotlinx.coroutines.delay(100)
            r.cancelAndJoin()
        }
        val before = File(work, "run0.csv").readLines().size
        assertTrue("no pieces were kept", before >= 2)
        val done = runBlocking { graph.runner.run(job, settings) {} }
        assertEquals(done.log, JobState.DONE, done.state)
        val o = done.outputs.first()
        val info = runBlocking { graph.ffmpeg.probe(InputRef(o.uri, o.name, o.size)) }
        val frames = runBlocking { graph.ffmpeg.probeRaw(listOf("-count_packets", "-select_streams", "v:0", "-show_entries", "stream=nb_read_packets", "-of", "csv=p=0", "-i", com.riyadm.codeclyra.engine.input(0)), listOf(InputRef(o.uri, o.name))) }.trim().trimEnd(',')
        ctx.contentResolver.delete(o.uri.toUri(), null, null)
        Log.i("EngineTest", "resumed after $before pieces: ${info.durationMs} ms, $frames frames")
        assertEquals("frames", 3000, frames.toInt())
        assertTrue("length ${info.durationMs}", abs(info.durationMs - 100_000) < 120)
        assertTrue("work folder left behind", !work.exists())
    }

    /** Needs a file from outside the app: adb push a clip with a position to /sdcard/Movies/clyra_gps.mp4 and scan it. */
    @Test
    fun keepsPlaceAndDateOfGalleryFiles() {
        val item = runBlocking { graph.library.load(Kind.VIDEO) }.firstOrNull { it.name == "clyra_gps.mp4" }
        org.junit.Assume.assumeTrue("no test file", item != null)
        val job = runBlocking { graph.runner.run(Job(spec = JobSpec(Tool.CONVERT, listOf(item!!.toRef()), Container.MP4, VideoOpts(speed = SpeedPreset.ULTRAFAST))), settings) {} }
        val o = job.outputs.first()
        val tags = runBlocking { graph.ffmpeg.probe(InputRef(o.uri, o.name, o.size)) }.tags
        val date = ctx.contentResolver.query(o.uri.toUri(), arrayOf("datetaken", "date_modified"), null, null, null)!!.use { it.moveToFirst(); it.getLong(0) to it.getLong(1) }
        ctx.contentResolver.delete(o.uri.toUri(), null, null)
        Log.i("EngineTest", "place ${tags["location"]}, taken ${date.first}, modified ${date.second}")
        assertTrue("place lost: $tags", tags["location"]?.startsWith("+23.81") == true)
        assertEquals("date taken", 1714979289000, date.first)
    }

    /** Prints how the quality search behaves on the files given with -e files a.mp4,b.mp4 (in the app's files/test folder). */
    /** The decoder chip has to deliver exactly the pictures of the software decoder, for every kind of file and way of cutting it. */
    @Test
    fun decoderChipMatchesSoftware() {
        val hlg = arrayOf("-color_primaries", "bt2020", "-color_trc", "arib-std-b67", "-colorspace", "bt2020nc")
        fun source(size: String, s: Int = 3) = arrayOf("-f", "lavfi", "-i", "testsrc2=s=$size:r=30:d=$s,noise=alls=12:allf=t")
        val clips = listOf(
            make("d_h264.mp4", *source("1920x1080"), "-c:v", "libx264", "-preset", "veryfast", "-crf", "20", "-pix_fmt", "yuv420p", "-g", "48"),
            make("d_full.mp4", *source("1280x720"), "-c:v", "libx264", "-preset", "veryfast", "-crf", "20", "-pix_fmt", "yuvj420p", "-color_range", "pc", "-bf", "3"),
            make("d_hevc.mp4", *source("1920x1080"), "-c:v", "libx265", "-preset", "ultrafast", "-pix_fmt", "yuv420p", "-x265-params", "log-level=error", "-tag:v", "hvc1"),
            make("d_hlg.mp4", *source("1920x1080"), "-c:v", "libx265", "-preset", "ultrafast", "-pix_fmt", "yuv420p10le", "-x265-params", "log-level=error", "-tag:v", "hvc1", *hlg),
            make("d_ts.ts", *source("1280x720"), "-c:v", "libx264", "-preset", "veryfast", "-crf", "20", "-pix_fmt", "yuv420p"),
            make("d_vp9.webm", *source("1280x720", 2), "-c:v", "libvpx-vp9", "-deadline", "realtime", "-cpu-used", "8", "-row-mt", "1", "-b:v", "6M", "-pix_fmt", "yuv420p"),
            make("d_odd.mkv", *source("1602x902"), "-c:v", "libx264", "-preset", "veryfast", "-crf", "20", "-pix_fmt", "yuv420p", "-vf", "setpts=PTS+random(0)*0.012/TB", "-fps_mode", "vfr"),
        )
        val turned = File(dir, "d_turned.mp4").also { f -> if (!f.exists()) runBlocking { graph.ffmpeg.run(listOf("-display_rotation", "90", "-i", clips[0].absolutePath, "-c", "copy", f.absolutePath)) } }
        val ops = listOf(
            "whole" to JobSpec(Tool.CONVERT, emptyList(), Container.MKV, VideoOpts(codec = VCodec.H264)),
            "720p" to JobSpec(Tool.CONVERT, emptyList(), Container.MKV, VideoOpts(codec = VCodec.H264, shortSide = 540)),
            "cut" to JobSpec(Tool.TRIM_VIDEO, emptyList(), Container.MKV, VideoOpts(codec = VCodec.H264), trim = TrimOpts(listOf(Segment(433, 1671)))),
            "two parts" to JobSpec(Tool.TRIM_VIDEO, emptyList(), Container.MKV, VideoOpts(codec = VCodec.H264), trim = TrimOpts(listOf(Segment(100, 700), Segment(1100, 1700)))),
        )
        for (f in (clips + turned).filter { only.isEmpty() || it.name in only }) {
            val r = ref(f)
            val info = runBlocking { graph.ffmpeg.probe(r) }
            for ((name, op) in ops) {
                val made = listOf(true, false).map { chip ->
                    val out = File(dir, "cmp").apply { deleteRecursively(); mkdirs() }
                    val plan = Planner(op.copy(inputs = listOf(r)), listOf(Source(r, info)), if (chip) DeviceCaps.caps.copy(hardware = emptyMap()) else Caps(), out).plan()
                    val a = plan.steps.last().args
                    // Everything up to the encoder stays as planned; the pictures are then hashed instead of encoded.
                    val until = a.indexOf("-c:v")
                    val t0 = SystemClock.elapsedRealtime()
                    val sum = File(out, "sum.txt")
                    val error = runCatching { runBlocking { graph.ffmpeg.run(a.take(until) + listOf("-pix_fmt", if (info.video!!.bitDepth > 8) "yuv420p10le" else "yuv420p", "-an", "-f", "framemd5", sum.absolutePath), plan.steps.last().inputs, out) } }.exceptionOrNull()
                    Triple(plan.decodesOnHardware, if (error != null) "failed: ${(error as? FfmpegException)?.log ?: error}" else sum.readLines().filter { !it.startsWith("#") }.joinToString("\n") { it.replace(" ", "") }, SystemClock.elapsedRealtime() - t0)
                }
                val same = made[0].second == made[1].second && made[1].second.isNotEmpty()
                report.append(if (same) "ok   " else "FAIL ").append("${f.name} $name chip=${made[0].first} ${made[0].third}ms, software ${made[1].third}ms, ${made[1].second.lines().size} pictures\n")
                if (!same) failures += "${f.name} $name: " + (made[0].second.lines().zip(made[1].second.lines()).firstOrNull { (x, y) -> x != y } ?: "${made[0].second.lines().size} and ${made[1].second.lines().size} pictures")
            }
        }
        // Damage in the middle: the chip gives up or shows garbage, and the job still has to end well.
        val damaged = File(dir, "d_damaged.ts").apply { writeBytes(clips[4].readBytes().also { b -> for (i in b.size / 2 until b.size / 2 + 60_000) b[i] = (i * 31).toByte() }) }
        check("damaged file", JobSpec(Tool.CONVERT, listOf(ref(damaged)), Container.MP4, VideoOpts(codec = VCodec.H264)), seconds = 3.0, tolerance = 0.6)
        finish()
    }

    /** Seconds needed with and without the decoder chip. Large files are copied in by hand. */
    @Test
    fun decoderChipSpeed() {
        val files = File("/data/local/tmp/clyra").listFiles { f -> f.name in setOf("j4k.mp4", "j10.mp4", "j.mp4") }.orEmpty()
        for (f in files) for ((name, v) in listOf("same size" to VideoOpts(codec = VCodec.HEVC), "720p" to VideoOpts(codec = VCodec.HEVC, shortSide = 720))) {
            val r = ref(f); val info = runBlocking { graph.ffmpeg.probe(r) }
            val times = listOf(true, false).map { chip ->
                val out = File(dir, "speed").apply { deleteRecursively(); mkdirs() }
                val plan = Planner(JobSpec(Tool.CONVERT, listOf(r), Container.MP4, v), listOf(Source(r, info)), if (chip) DeviceCaps.caps else DeviceCaps.caps.copy(decoders = emptyMap(), operatingRate = 0), out).plan()
                val t0 = SystemClock.elapsedRealtime()
                runBlocking { plan.steps.forEach { graph.ffmpeg.run(it.args, it.inputs, out) } }
                SystemClock.elapsedRealtime() - t0
            }
            report.append("${f.name} $name: ${times[0]} ms with the chip, ${times[1]} ms without\n")
        }
        finish()
    }

    @Test
    fun smartReport() {
        val files = InstrumentationRegistry.getArguments().getString("files").orEmpty().split(',').filter { it.isNotEmpty() }
        for (f in files) for ((codec, pref) in listOf(VCodec.HEVC to EncoderPref.HARDWARE, VCodec.H264 to EncoderPref.HARDWARE, VCodec.AV1 to EncoderPref.SOFTWARE, VCodec.HEVC to EncoderPref.SOFTWARE)) for (target in listOf(93, 80)) if (only.isEmpty() || "${codec.name}/$pref/$target" in only) runBlocking {
            val r = ref(File(dir, f))
            val src = com.riyadm.codeclyra.engine.Source(r, graph.ffmpeg.probe(r))
            val spec = JobSpec(Tool.COMPRESS, listOf(r), Container.MP4, VideoOpts(codec = codec, encoder = pref, rate = RateMode.SMART, smartScore = target))
            val t0 = SystemClock.elapsedRealtime()
            val x = runCatching { com.riyadm.codeclyra.engine.SmartSearch(graph.ffmpeg, DeviceCaps.caps).find(spec, src, File(dir, "search").apply { deleteRecursively() }) }
            val t1 = SystemClock.elapsedRealtime()
            Log.i("EngineTest", "$f ${codec.name}/$pref target $target: " + x.fold({ y -> "score %.1f q=${y.quality} kbps=${y.videoKbps} predicted ${y.predictedVideoBytes / 1000}kB of ${y.sourceBytes / 1000}kB in ${t1 - t0}ms  ".format(y.score) + y.probes.joinToString { "%.2f:%.1f".format(it.x, it.score) } }, { "$it" }))
        }
    }
}

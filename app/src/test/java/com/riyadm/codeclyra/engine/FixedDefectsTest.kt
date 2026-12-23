package com.riyadm.codeclyra.engine

import com.riyadm.codeclyra.media.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Defects found in review, kept so that they cannot come back. */
class FixedDefectsTest {
    @get:Rule val folder = TemporaryFolder()
    private val dir get() = folder.root
    private val quick = VideoOpts(speed = SpeedPreset.ULTRAFAST)

    private fun make(name: String, vararg a: String) = File(dir, name).also { Host.ffmpeg(a.toList() + it.path) }
    private fun ref(f: File) = InputRef(f.path, f.name, f.length())
    private fun plan(s: JobSpec) = Planner(s, s.inputs.map { Source(it, Host.probe(File(it.uri))) }, Caps(), dir).plan()

    @Before
    fun host() = Host.need("libx264", "aac")

    @Test
    fun aContinuedVideoPlaysWithoutAStandstill() {
        val long = make("long.mp4", "-f", "lavfi", "-i", "testsrc2=s=128x72:r=30:d=70", "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p")
        val out = Host.run(plan(JobSpec(Tool.CONVERT, listOf(ref(long)), Container.MP4, quick.copy(shortSide = 48))), dir, stopAfter = 2).single()
        assertEquals("the number of frames hides it", 2100, Host.frames(out))
        assertTrue("one frame is shown for ${Host.longestFrame(out)} s", Host.longestFrame(out) < 0.1)
    }

    @Test
    fun longVideosStayInStepWithTheirSound() {
        val long = make("long.mp4", "-f", "lavfi", "-i", "testsrc2=s=128x72:r=30:d=62", "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p")
        val out = Host.run(plan(JobSpec(Tool.CONVERT, listOf(ref(long)), Container.MP4, VideoOpts(speed = SpeedPreset.VERYFAST, shortSide = 48))), dir).single()
        assertEquals(1860, Host.frames(out))
        assertTrue("the picture falls behind at a joint, by ${Host.longestFrame(out)} s", Host.longestFrame(out) < 0.05)
    }

    /**
     * TS files do not store how long a picture is shown, so a piece that ends with a still scene is listed too short.
     * With B-frames ffmpeg up to 9.0 gives a wrong length in MP4 as well, and the first piece is listed too long.
     */
    @Test
    fun stillScenesNeitherMoveNorLosePictures() {
        val clip = arrayOf("-f", "lavfi", "-i", "testsrc2=s=128x72:r=30:d=62", "-fps_mode", "vfr", "-c:v", "libx264", "-preset", "ultrafast", "-g", "60", "-pix_fmt", "yuv420p")
        for (still in listOf(
            make("hold.ts", *clip, "-bf", "0", "-vf", "select='not(between(t,19.05,20.45))'"),
            make("still.mp4", *clip, "-bf", "3", "-b_strategy", "0", "-vf", "select='not(between(t,18.55,19.95))+eq(n,570)'"),
        )) {
            fun times(f: File) = Host.times(f).let { t -> t.map { it - t[0] } }
            val source = times(still)
            // Going on inside a TS file needs the change to seeking that only the ffmpeg of the app has.
            for ((after, at) in listOf(0 to 0.0, 1 to 0.0, 0 to 25.5).take(if (still.extension == "ts") 1 else 3)) {
                val work = File(dir, "work").apply { deleteRecursively(); mkdirs() }
                val s = JobSpec(Tool.CONVERT, listOf(ref(still)), Container.MP4, quick.copy(shortSide = 48))
                val p = Planner(s, listOf(Source(s.inputs[0], Host.probe(still))), Caps(), work).plan()
                val made = times(Host.run(p, work, stopAfter = after, stopAt = at).single())
                val name = "${still.name}, stopped after $after pieces or $at s"
                assertEquals("pictures of $name", source.size, made.size)
                val worst = source.indices.maxBy { kotlin.math.abs(source[it] - made[it]) }
                assertEquals("time of picture $worst of $name", source[worst], made[worst], 0.003)
            }
        }
    }

    @Test
    fun aFewFramesAfterTheLastPieceDoNotDoubleTheLength() {
        val minute = make("minute.mp4", "-f", "lavfi", "-i", "testsrc2=s=128x72:r=30", "-frames:v", "1801", "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p")
        val out = Host.run(plan(JobSpec(Tool.CONVERT, listOf(ref(minute)), Container.MP4, quick.copy(shortSide = 48))), dir).single()
        assertEquals("a clip of 60.03 s", 60.03, Host.probe(out).durationMs / 1000.0, 0.1)
    }

    /** Minutes until the watchdog ends a run that behaves the same all the time, or 0 when it lets it go on. */
    private fun ended(cpuPer5s: Long, bytesPer5s: Long, state: String = "S", hidden: Boolean = false): Int {
        val u = Ffmpeg.Usage()
        return (1..240).firstOrNull { i ->
            val stat = "4711 (libffmpeg (x).so) $state 1 1 1 0 -1 0 0 0 0 0 ${cpuPer5s * i} 0 0 0 25 5 30 0 0 0 0"
            u.stalled(stat, if (hidden) null else "rchar: ${bytesPer5s * i}\nwchar: ${400L * i}\nsyscr: $i\n")
        }?.let { (it * 5 + 59) / 60 } ?: 0
    }

    @Test
    fun onlyADeadRunIsEnded() {
        assertEquals("a chip that hangs", 1, ended(0, 0))
        assertEquals("ffmpeg keeps asking it", 1, ended(20, 0))
        assertEquals("a slow cloud file: a few pictures a minute", 0, ended(3, 60_000))
        assertEquals("work without reading, for example the colours of a GIF", 0, ended(450, 0))
        assertEquals("paused", 0, ended(0, 0, "T"))
        assertEquals("reading cannot be seen", 1, ended(8, 0, hidden = true))
        assertEquals("then a little work is enough", 0, ended(15, 0, hidden = true))
    }

    @Test
    fun aPauseDoesNotCountAsADeadRun() {
        val u = Ffmpeg.Usage()
        fun check(state: String) = u.stalled("1 (f) $state 1 1 1 0 -1 0 0 0 0 0 7 0 0", "rchar: 5")
        repeat(100) { assertTrue("ended while paused", !check("T")) }
        repeat(8) { assertTrue("ended ${(it + 1) * 5} s after going on", !check("S")) }
        assertTrue("never ended", check("S"))
    }

    @Test
    fun hdr10KeepsItsBrightnessDataWhenTheCodecIsChosenLate() {
        val chips = Caps(decoders = mapOf("hevc" to HwDecoder("hevc", 8192, 4320, tenBit = true)))
        // "Keep as it is" cannot put HEVC into WebM, so VP9 is made, in HDR.
        val s = JobSpec(Tool.CONVERT, listOf(ref()), Container.WEBM, VideoOpts(codec = VCodec.COPY))
        val args = planner(s, info(video(codec = "hevc", bits = 10, hdr = Hdr.PQ), audio(), ms = 5000), caps = chips).plan().steps.last().args
        assertEquals("smpte2084", args.after("-color_trc"))
        assertTrue("the chip drops it", args.none { it.endsWith("_mediacodec") })
    }

    @Test
    fun copiedSoundCountsTowardsTheTargetSize() {
        val s = JobSpec(Tool.COMPRESS, listOf(ref()), Container.MP4, VideoOpts(rate = RateMode.TARGET_SIZE, targetBytes = 16_000_000))
        val p = planner(s, info(video(), audio(bitrate = 320_000), ms = 300_000))
        assertEquals("copy", p.plan().steps.last().args.after("-c:a:0"))
        val total = (p.targetVideoKbps(300_000) + 320) * 300_000L / 8
        assertTrue("$total bytes planned for a limit of 16000000", total <= 16_000_000)
    }

    @Test
    fun reverseWithFade() {
        val white = make("white.mp4", "-f", "lavfi", "-i", "color=white:s=1280x720:r=30:d=6", "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p")
        val light = Host.brightness(Host.run(plan(JobSpec(Tool.SPEED, listOf(ref(white)), Container.MP4, quick.copy(reverse = true, fadeInMs = 500))), dir).single())
        assertTrue("starts dark, not at ${light.first()}", light.first() < 60)
        assertTrue("dark again at frames ${light.indices.drop(30).filter { light[it] < 150 }}", light.drop(30).all { it > 150 })
    }

    @Test
    fun reverseWithAnAddedTrack() {
        val s = JobSpec(Tool.SPEED, listOf(ref()), Container.MKV, quick.copy(reverse = true), tracks = TrackOpts(externalAudio = listOf(ExternalTrack("u", "music.mp3"))))
        val last = planner(s, info(video(), audio(), ms = 5000), dir = dir).plan().steps.last()
        val files = last.args.count { it == "-i" }
        assertTrue("${last.args.allAfter("-map")} from $files files", last.args.allAfter("-map").all { it.substringBefore(':').toInt() < files })
    }

    /** No screen offers this; picture and sound must at least agree. */
    @Test
    fun severalPartsAreNeverHalfReversed() {
        val s = JobSpec(Tool.SPEED, listOf(ref()), Container.MP4, quick.copy(reverse = true), trim = TrimOpts(listOf(Segment(0, 1000), Segment(2000, 3000))))
        val graph = planner(s, info(video(), audio(), ms = 5000)).plan().steps.last().args.after("-filter_complex")!!
        assertTrue(graph, "reverse" !in graph)
    }
}

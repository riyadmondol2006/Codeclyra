package com.riyadm.codeclyra.data

import com.riyadm.codeclyra.media.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.concurrent.thread

class JobsTest {
    @get:Rule val folder = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val file get() = File(folder.root, "jobs.json")
    private fun store() = JobStore(file, scope)
    private fun job(id: String, state: JobState = JobState.QUEUED, at: Long = 0) = Job(id, JobSpec(Tool.COMPRESS, listOf(InputRef("content://a/$id", "$id.mp4", 5))), state, createdAt = 1, finishedAt = at)

    @After fun stop() = scope.cancel()

    private val full = Job(
        "full", JobSpec(
            Tool.CONVERT, listOf(InputRef("content://a/1", "a ü 😀.mp4", 5, 6, Kind.AUDIO, 7, 8, true)), Container.MKV,
            VideoOpts(VCodec.AV1, EncoderPref.HARDWARE, RateMode.TARGET_SIZE, 70, 90, 5, 6, SpeedPreset.SLOW, 720, 1, 2, 23.976, true, HdrMode.TO_SDR, 90, true, true, CropRect(0.1f, 0.2f, 0.3f, 0.4f), 9, 16, FitMode.BLUR, 1.5f, true, true, 0.1f, 1.1f, 1.2f, true, true, true, 5, Watermark("w", "u", Corner.CENTER, 0.3f, 0.4f), -2, 3, 4, H264Profile.MAIN, 0.5f),
            AudioOpts(ACodec.OPUS, 96, true, 50, 48000, 2, 120, true, 2, true, 1, 2, false, 30, 40, true), TrackOpts(listOf(1), listOf(2), listOf(ExternalTrack("a", "b", "c", "d")), listOf(ExternalTrack("e", "f")), true, mapOf(1 to "eng"), mapOf(1 to "t"), true, true),
            MetaOpts(false, true, mapOf("title" to "x"), "c"), TrimOpts(listOf(Segment(1, 2)), true, true, true), MergeOpts(MergeMode.GRID, 5, true, true), SplitOpts(5, 6), GifOpts(1, 2, false, 3, false), FrameOpts(1, true, 2, true), "name", true, "cmd", Measured(24, null, 93.5),
        ),
        JobState.DONE, 1, 2, 3, JobError.CORRUPT, "log", listOf(OutputFile("u", "n", 1, "m", Kind.VIDEO, 2, "l", true)), 4, 5, 93.5, true, true, true, true,
    )

    @Test
    fun everyFieldSurvivesARestart() {
        val a = store()
        a.add(listOf(full)); assertTrue(a.flush())
        assertEquals(full, store()["full"])
    }

    @Test
    fun interruptedWorkGoesBackInTheQueue() {
        store().apply { add(listOf(job("r", JobState.RUNNING), job("p", JobState.PAUSED), job("q"), job("d", JobState.DONE))); flush() }
        val s = store()
        assertEquals(listOf(JobState.QUEUED, JobState.QUEUED, JobState.QUEUED, JobState.DONE), s.jobs.value.map { it.state })
        assertEquals(listOf(true, true, false, false), s.jobs.value.map { it.interrupted })
    }

    @Test
    fun aFileFromANewerVersionStillLoads() {
        file.writeText(
            """[{"id":"1","spec":{"tool":"COMPRESS","inputs":[{"uri":"u","name":"n","colour":"red"}],"video":{"rate":"TELEPATHY","quality":70}},"state":"DONE","planet":"Mars","error":"TOO_WARM"},
            {"id":"2","spec":{"tool":"TIME_TRAVEL","inputs":[]},"state":"QUEUED"},
            {"id":"3","spec":{"tool":"CONVERT","inputs":[]},"state":"ARCHIVED"},
            {"id":"4","spec":{"tool":"CONVERT","inputs":[]}}, 17]""",
        )
        val s = store()
        assertEquals("one unknown job must not cost the others", listOf("1", "3", "4"), s.jobs.value.map { it.id })
        assertEquals(VideoOpts(quality = 70), s["1"]!!.spec.video); assertNull(s["1"]!!.error)
        assertEquals("an unknown state must not start the job again", JobState.FAILED, s["3"]!!.state)
        assertEquals(JobState.QUEUED, s["4"]!!.state)
        assertTrue("the full file is kept aside", "TIME_TRAVEL" in File(file.path + ".damaged").readText())
    }

    @Test
    fun aDamagedFileIsSetAside() {
        store().apply { add(listOf(job("a"), job("b"))); flush() }
        val half = file.readText().let { it.take(it.length / 2) }
        file.writeText(half)
        assertTrue(store().jobs.value.isEmpty())
        assertEquals(half, File(file.path + ".damaged").readText())
        file.writeText(""); store()
    }

    @Test
    fun aFailedWriteKeepsTheOldFile() {
        val s = store().apply { add(listOf(job("a"))); flush() }
        val before = file.readText()
        // A folder in the way of the new file stands in for a full disk.
        val block = File(file.path + ".new/x").apply { mkdirs() }
        s.add(listOf(job("b")))
        assertFalse(s.flush())
        assertEquals(before, file.readText())
        block.delete(); block.parentFile!!.delete()
        assertTrue(s.flush())
        assertEquals(2, store().jobs.value.size)
    }

    @Test
    fun theNewestStateWins() {
        val s = store().apply { add(List(50) { job("$it") }) }
        List(8) { t -> thread { repeat(100) { i -> s.update("${(i + t) % 50}") { it.copy(tookMs = it.tookMs + 1) }; s.flush() } } }.forEach { it.join() }
        assertEquals(800, s.jobs.value.sumOf { it.tookMs })
        assertEquals(s.jobs.value, store().jobs.value)
    }

    @Test
    fun changesAreSavedWithoutAsking() {
        val s = store()
        s.add(listOf(job("a")))
        val end = System.currentTimeMillis() + 5000
        while (!file.exists() && System.currentTimeMillis() < end) Thread.sleep(20)
        assertEquals("a", store().jobs.value.single().id)
    }

    @Test
    fun changeOnlyWhenTheTestHolds() {
        val s = store().apply { add(listOf(job("a"))) }
        assertNull(s.change("a", { it.state == JobState.RUNNING }) { it.copy(state = JobState.PAUSED) })
        assertNull(s.change("x", { true }) { it })
        assertEquals(JobState.RUNNING, s.change("a", { it.state == JobState.QUEUED }) { it.copy(state = JobState.RUNNING) }!!.state)
        assertEquals(JobState.RUNNING, s["a"]!!.state)
    }

    @Test
    fun historyDoesNotGrowForever() {
        val l = List(3000) { job("d$it", JobState.DONE, it.toLong()) } + List(500) { job("f$it", JobState.FAILED, it.toLong()).copy(log = "x") } + job("wait")
        val t = JobStore.trimHistory(l)
        assertEquals(2000 to 200, t.count { it.state == JobState.DONE } to t.count { it.state == JobState.FAILED })
        assertTrue("the oldest go first", t.any { it.id == "d2999" } && t.none { it.id == "d0" })
        assertTrue("waiting work is never dropped", t.any { it.id == "wait" })
        assertEquals("only recent failures keep their log", 30, t.count { it.log.isNotEmpty() })
        val short = l.take(5)
        assertTrue(JobStore.trimHistory(short) === short)
    }

    @Test
    fun orderCanBeChanged() {
        val s = store().apply { add(listOf(job("a"), job("b"), job("c"))) }
        s.move("c", 0); assertEquals("cab", s.jobs.value.joinToString("") { it.id })
        s.move("c", Int.MAX_VALUE); assertEquals("abc", s.jobs.value.joinToString("") { it.id })
        s.move("x", 0); assertEquals(3, s.jobs.value.size)
    }

    @Test
    fun journalKnowsWhetherAllFilesArrived() {
        val f = File(folder.root, "publishing.json")
        fun out(n: String) = OutputFile("content://m/$n", n, 1, "video/mp4", Kind.VIDEO)
        val j = Journal(f)
        j.opened("ignored"); assertNull("nothing is noted outside a job", j.entry)
        j.begin("job"); assertFalse("no file until something was saved", f.exists())
        assertNull(j.complete("job", 0))
        j.opened("content://m/1")
        assertEquals("a killed app finds the half-written file", "content://m/1", Journal(f).entry!!.open)
        assertNull(Journal(f).complete("job", 1))
        j.closed(out("1"))
        assertEquals(listOf(out("1")), Journal(f).complete("job", 1))
        assertEquals("the work folder is gone already", 1, j.complete("job", 0)!!.size)
        assertNull("one of three", j.complete("job", 3)); assertNull("another job", j.complete("other", 1))
        j.opened("content://m/2"); j.dropped(); j.failed()
        assertNull("saving failed later on", j.complete("job", 1))
        assertEquals("but the first file can still be removed", 1, j.entry!!.done.size)
        j.clear(); assertNull(Journal(f).entry); assertFalse(f.exists())
    }

    @Test
    fun allFilesOfAJobAreKnown() {
        assertEquals(listOf("content://a/1", "a", "e", "c", "u"), full.spec.uris())
    }
}

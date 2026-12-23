package com.riyadm.codeclyra.service

import com.riyadm.codeclyra.data.Job
import com.riyadm.codeclyra.data.JobError
import com.riyadm.codeclyra.data.JobProgress
import com.riyadm.codeclyra.data.JobState
import com.riyadm.codeclyra.data.JobStore
import com.riyadm.codeclyra.data.OutputFile
import com.riyadm.codeclyra.media.InputRef
import com.riyadm.codeclyra.media.JobSpec
import com.riyadm.codeclyra.media.Kind
import com.riyadm.codeclyra.media.Tool
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.random.Random

/** The order of events around jobs: starting, stopping, pausing and being killed. */
class QueueTest {
    @get:Rule val folder = TemporaryFolder()
    private var scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var store: JobStore
    private lateinit var engine: Fake
    private lateinit var queue: Queue
    private val serviceStarts = AtomicInteger()

    /** Stands in for ffmpeg. A job runs until the test lets it end. */
    private inner class Fake : Engine {
        val log: MutableList<String> = java.util.concurrent.CopyOnWriteArrayList()
        val gates = ConcurrentHashMap<String, CompletableDeferred<JobState>>()
        /** Jobs that end by themselves. */
        @Volatile var quick = false
        /** Work that cannot be interrupted, such as the last step of saving. */
        @Volatile var saving = false
        @Volatile var saved: List<OutputFile>? = null
        @Volatile var crash = false
        val active = AtomicInteger(); val most = AtomicInteger()
        override var unsettled: String? = null

        fun gate(id: String) = gates.getOrPut(id) { CompletableDeferred() }

        override suspend fun run(job: Job, onProgress: (JobProgress) -> Unit): Job {
            log += "run ${job.id}"
            most.accumulateAndGet(active.incrementAndGet(), ::maxOf)
            try {
                if (crash) error("out of memory")
                if (!quick) if (saving) withContext(NonCancellable) { gate(job.id).await() } else gate(job.id).await()
                kotlinx.coroutines.currentCoroutineContext().let { c -> if (c[kotlinx.coroutines.Job]?.isActive == false) throw kotlinx.coroutines.CancellationException() }
                val end = if (quick) JobState.DONE else gate(job.id).getCompleted()
                return job.copy(state = end, finishedAt = 9, error = if (end == JobState.FAILED) JobError.CORRUPT else null)
            } finally { active.decrementAndGet() }
        }
        override fun pause() { log += "pause" }
        override fun resume() { log += "resume" }
        override fun stop() { log += "stop" }
        override fun tidy(jobs: List<Job>) { log += "tidy" }
        override fun salvage(job: Job): Job? = saved?.let { job.copy(state = JobState.DONE, outputs = it, interrupted = false) }
        override fun takeBack() { log += "takeBack"; saved = null }
        override fun settled() { unsettled = null }
        override fun discard(id: String) { log += "discard $id" }
        override fun keepAccess(specs: List<JobSpec>) { log += "keep ${specs.size}" }
    }

    @Before
    fun open() {
        store = JobStore(File(folder.root, "jobs.json"), scope)
        engine = Fake()
        queue = Queue(scope, store, engine) { serviceStarts.incrementAndGet() }
    }

    @After fun close() = scope.cancel()

    private fun spec(n: String) = JobSpec(Tool.COMPRESS, listOf(InputRef("content://x/$n", n)))
    private fun add(vararg n: String) = queue.enqueue(n.map(::spec))
    private fun state(id: String) = store[id]?.state
    private fun until(what: String, f: () -> Boolean) {
        val end = System.nanoTime() + 60_000_000_000 // Only reached when something is stuck, also on a busy computer.
        while (!f()) { if (System.nanoTime() > end) throw AssertionError("waited in vain: $what\n${store.jobs.value.map { "${it.id} ${it.state}" }}\n${engine.log}"); Thread.sleep(1) }
    }
    private fun running(id: String) = until("$id runs") { state(id) == JobState.RUNNING && "run $id" in engine.log }
    private fun idle() = until("idle") { !queue.busy.value }
    private fun finish(id: String, end: JobState = JobState.DONE) = engine.gate(id).complete(end)

    @Test
    fun jobsRunInOrder() {
        val (a, b) = add("a", "b")
        assertTrue("busy at once, or the service would stop", queue.busy.value)
        running(a); assertEquals(JobState.QUEUED, state(b))
        finish(a); running(b); finish(b, JobState.FAILED); idle()
        assertEquals(JobState.DONE to JobState.FAILED, state(a) to state(b))
        assertEquals(listOf("run $a", "run $b"), engine.log.filter { it.startsWith("run") })
        assertNull(queue.progress.value)
    }

    @Test
    fun aJobAddedAsTheLastOneEndsIsNotForgotten() {
        engine.quick = true
        repeat(400) { i ->
            val ids = add("a$i")
            // Let the first one get anywhere between waiting and done.
            if (i % 3 == 0) until("first") { state(ids[0]) == JobState.DONE } else Thread.sleep(0, i * 1000 % 999_999)
            val more = add("b$i")
            until("round $i") { (ids + more).all { state(it) == JobState.DONE } }
        }
        idle()
        assertEquals("two workers at once", 1, engine.most.get())
    }

    @Test
    fun manyHandsAtOnce() {
        engine.quick = true
        val ids = Collections.synchronizedList(mutableListOf<String>())
        List(6) { t ->
            thread {
                val r = Random(t)
                repeat(150) {
                    when (r.nextInt(8)) {
                        in 0..3 -> ids += add("x")
                        4 -> ids.toList().randomOrNull(r)?.let(queue::cancel)
                        5 -> queue.pause()
                        6 -> queue.resume()
                        7 -> { queue.holdForLater(); queue.start() }
                    }
                }
            }
        }.forEach { it.join() }
        queue.resume(); queue.start()
        until("all ended") { ids.all { state(it) == JobState.DONE || state(it) == JobState.CANCELLED } }
        idle()
        assertEquals(1, engine.most.get())
    }

    @Test
    fun cancelStopsTheRunningJobAndGoesOn() {
        val (a, b) = add("a", "b")
        running(a); queue.cancel(a); running(b)
        assertEquals(JobState.CANCELLED, state(a))
        assertTrue("$a", "discard $a" in engine.log && "stop" in engine.log)
        finish(b); idle()
    }

    @Test
    fun cancelledWhileWaitingNeverRuns() {
        val (a, b, c) = add("a", "b", "c")
        running(a); queue.cancel(b); finish(a); running(c); finish(c); idle()
        assertEquals(JobState.CANCELLED, state(b)); assertFalse("run $b" in engine.log)
    }

    @Test
    fun cancelAll() {
        val ids = add("a", "b", "c")
        running(ids[0]); queue.cancelAll(); idle()
        assertTrue(ids.all { state(it) == JobState.CANCELLED }); assertEquals(1, engine.log.count { it.startsWith("run") })
    }

    @Test
    fun pauseAndResume() {
        val (a) = add("a")
        running(a); queue.pause()
        assertEquals(JobState.PAUSED, state(a)); assertTrue(queue.paused.value && queue.busy.value)
        queue.resume(); assertEquals(JobState.RUNNING, state(a))
        finish(a); idle()
    }

    @Test
    fun aFinishedJobStaysFinished() {
        engine.quick = true
        repeat(200) { i ->
            val (a) = add("a")
            // The tap on Pause arrives just as the job ends.
            Thread.sleep(0, i * 5000 % 999_999)
            queue.pause(); queue.resume()
            until("round $i") { state(a) == JobState.DONE && !queue.busy.value }
            queue.pause(); queue.resume()
            assertEquals(JobState.DONE, state(a))
        }
    }

    @Test
    fun pauseHoldsTheNextJobToo() {
        val (a, b) = add("a", "b")
        running(a); queue.pause()
        // The last step was already under way, so this one still ends.
        finish(a)
        until("next is paused") { state(b) == JobState.PAUSED }
        Thread.sleep(50); assertFalse("run $b" in engine.log)
        queue.resume(); running(b); finish(b); idle()
        // Pausing belongs to that batch, not to files added later.
        val (c) = add("c"); running(c); queue.pause(); engine.log.clear(); finish(c); idle()
        assertTrue("ffmpeg must not stay paused for whoever uses it next", "resume" in engine.log)
        val (d) = add("d"); running(d); finish(d); idle()
    }

    @Test
    fun cancellingAPausedJobFreesTheQueue() {
        val (a, b) = add("a", "b")
        running(a); queue.pause(); queue.cancel(a); running(b); finish(b); idle()
        assertEquals(JobState.CANCELLED to JobState.DONE, state(a) to state(b))
    }

    @Test
    fun theTimeLimitKeepsTheWork() {
        val (a, b) = add("a", "b")
        running(a); queue.holdForLater(); idle()
        assertEquals(JobState.QUEUED, state(a)); assertTrue(store[a]!!.interrupted); assertEquals(JobState.QUEUED, state(b))
        assertFalse("the finished pieces must stay", "discard $a" in engine.log)
        queue.work(); assertFalse("only the user can go on", queue.busy.value)
        queue.start(); until("continues") { engine.log.count { it == "run $a" } == 2 }
        finish(a); running(b); finish(b); idle()
        assertEquals(JobState.DONE, state(a))
    }

    @Test
    fun comingBackWhileTheLimitTakesEffect() {
        engine.saving = true
        val (a) = add("a")
        running(a)
        queue.holdForLater(); queue.start()
        engine.saving = false; finish(a)
        until("runs again") { state(a) == JobState.DONE }; idle()
    }

    @Test
    fun cancelBeatsTheTimeLimit() {
        engine.saving = true
        val (a) = add("a")
        running(a); queue.cancel(a); queue.holdForLater(); finish(a); idle()
        assertEquals(JobState.CANCELLED, state(a))
    }

    @Test
    fun stoppedTooLate() {
        engine.saving = true
        val (a) = add("a")
        running(a)
        engine.saved = listOf(OutputFile("content://m/1", "a.mp4", 5, "video/mp4", Kind.VIDEO))
        queue.holdForLater(); finish(a); idle()
        // Running it again would leave the same video in the gallery twice.
        assertEquals(JobState.DONE, state(a)); assertEquals(1, store[a]!!.outputs.size); assertFalse("takeBack" in engine.log)
    }

    @Test
    fun halfSavedFilesAreRemoved() {
        val (a) = add("a")
        running(a); queue.cancel(a); idle()
        assertTrue("takeBack" in engine.log)
        val (b) = add("b"); running(b); engine.log.clear(); finish(b, JobState.FAILED); idle()
        assertTrue("three of five parts of a failed job", "takeBack" in engine.log)
    }

    @Test
    fun killedWhileSaving() {
        // Not the file of the store that every test starts with: that one writes its own list a moment later.
        val f = File(folder.root, "killed.json")
        fun restart(files: List<OutputFile>?): Job {
            val s = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            JobStore(f, s).apply { remove(jobs.value.map { it.id }.toSet()); add(listOf(Job("k", spec("k"), JobState.RUNNING))); flush() }
            val again = JobStore(f, s)
            val e = Fake().apply { quick = true; unsettled = "k"; saved = files }
            val q = Queue(s, again, e) {}
            assertEquals(JobState.QUEUED, again["k"]!!.state)
            q.start()
            until("done") { again["k"]!!.state == JobState.DONE && !q.busy.value }
            assertNull(e.unsettled)
            assertEquals(if (files == null) 1 else 0, e.log.count { it == "run k" }); assertEquals(files == null, "takeBack" in e.log)
            s.cancel()
            return again["k"]!!
        }
        restart(null)
        assertEquals("everything had arrived", 1, restart(listOf(OutputFile("u", "k.mp4", 1, "video/mp4", Kind.VIDEO))).outputs.size)
    }

    @Test
    fun retry() {
        val (a) = add("a")
        running(a); queue.retry(a)
        assertEquals("a running job is left alone", JobState.RUNNING, state(a))
        finish(a, JobState.FAILED); idle()
        store.update(a) { it.copy(interrupted = true, log = "x", score = 5.0) }
        engine.gates.clear()
        queue.retry(a) { it.copy(outputName = "second") }; queue.retry(a)
        until("runs again") { engine.log.count { it == "run $a" } == 2 }
        store[a]!!.let { assertEquals("second", it.spec.outputName); assertFalse(it.interrupted); assertEquals("", it.log); assertNull(it.score) }
        finish(a); idle()
        queue.retry(a); assertEquals("a finished one keeps its files", JobState.DONE, state(a))
    }

    @Test
    fun clearing() {
        val (a, b, c) = add("a", "b", "c")
        running(a); finish(a); running(b)
        queue.clear(setOf(a, b, c)); idle()
        assertTrue("the library still has it", store[a]!!.cleared); assertNull(store[b]); assertNull(store[c])
        assertFalse("run $c" in engine.log); assertTrue("discard $b" in engine.log)
    }

    @Test
    fun anErrorInsideTheAppFailsOneJob() {
        engine.crash = true
        val (a) = add("a")
        until("failed") { state(a) == JobState.FAILED }; idle()
        assertTrue("out of memory" in store[a]!!.log)
        engine.crash = false
        val (b) = add("b"); running(b); finish(b); idle()
    }

    @Test
    fun theServiceIsAskedForWheneverThereIsWork() {
        queue.start(); assertEquals("nothing to do", 0, serviceStarts.get())
        val (a) = add("a"); running(a); assertEquals(1, serviceStarts.get())
        queue.start(); assertEquals("the app came back while it runs", 2, serviceStarts.get())
        finish(a); idle()
        val refused = Queue(scope, store, engine) { error("not allowed from the background") }
        engine.quick = true
        val (b) = refused.enqueue(listOf(spec("b")))
        until("still works") { state(b) == JobState.DONE }
    }
}

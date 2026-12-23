package com.riyadm.codeclyra.service

import com.riyadm.codeclyra.data.Job
import com.riyadm.codeclyra.data.JobError
import com.riyadm.codeclyra.data.JobProgress
import com.riyadm.codeclyra.data.JobState
import com.riyadm.codeclyra.data.JobStore
import com.riyadm.codeclyra.media.JobSpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** What the queue needs from the rest of the app. Free of Android, so the order of events can be tested on its own. */
interface Engine {
    /** Runs a job to its end. Only cancelling makes this throw. */
    suspend fun run(job: Job, onProgress: (JobProgress) -> Unit): Job
    fun pause()
    fun resume()

    /** Breaks off whatever cancelling the coroutine cannot reach, such as copying the result. */
    fun stop()

    /** Before the first job: removes what earlier jobs left behind, except the work of those that can continue. */
    fun tidy(jobs: List<Job>)

    /** The job that was saving files when the app was killed, if any. */
    val unsettled: String?

    /** The finished job, when all its files had been saved before it was stopped. */
    fun salvage(job: Job): Job?

    /** Removes files that were already saved for a job that did not finish. */
    fun takeBack()

    /** The outcome of the job is on disk, so its files are final. */
    fun settled()

    /** Deletes the work folder of a job. Returns quickly, and the job may be started again right away. */
    fun discard(id: String)

    /** Keeps the job's files readable until it has run. */
    fun keepAccess(specs: List<JobSpec>)
}

/** Runs jobs one after another. The service only keeps the process alive; the work itself lives here. */
class Queue(
    private val scope: CoroutineScope,
    private val store: JobStore,
    private val engine: Engine,
    private val startService: () -> Unit,
) {
    private val _progress = MutableStateFlow<Pair<String, JobProgress>?>(null)
    /** Id and progress of the job being worked on. */
    val progress: StateFlow<Pair<String, JobProgress>?> = _progress

    private val _finished = MutableSharedFlow<Job>(extraBufferCapacity = 256)
    val finished: SharedFlow<Job> = _finished

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy

    private val _paused = MutableStateFlow(false)
    val paused: StateFlow<Boolean> = _paused

    private class Run(val id: String) {
        var task: kotlinx.coroutines.Job? = null
        /** Why the run is being stopped: CANCELLED by the user, or QUEUED to continue another time. */
        var stop: JobState? = null
    }

    /** Guards [current], [holding] and the decision that there is nothing left to do. */
    private val gate = Any()
    private var current: Run? = null
    private var holding = false

    val hasWaiting get() = store.jobs.value.any { it.state == JobState.QUEUED }

    fun enqueue(specs: List<JobSpec>): List<String> {
        val jobs = specs.map { s -> Job(spec = s, inputBytes = s.inputs.sumOf { it.size }) }
        store.add(jobs)
        scope.launch(Dispatchers.IO) { store.flush(); engine.keepAccess(specs) }
        start()
        return jobs.map { it.id }
    }

    /** Must be called while the app is visible, because Android does not allow the service to start otherwise. */
    fun start() {
        synchronized(gate) { holding = false }
        if (store.jobs.value.none { it.state.isActive }) return
        runCatching(startService)
        work()
    }

    /** Makes sure that waiting jobs are being worked on. */
    fun work() {
        synchronized(gate) {
            // The worker only leaves while holding this lock, so either it sees the new job or a new worker starts.
            if (_busy.value || holding || !hasWaiting) return
            _busy.value = true
        }
        scope.launch {
            // Cleaning up must never stand in the way of the work itself.
            runCatching { settleLastTime() }
            runCatching { engine.tidy(store.jobs.value) }
            while (true) process(next() ?: break)
        }
    }

    /** The app was killed while a result was being saved: either everything had arrived, or it is saved again. */
    private fun settleLastTime() {
        val id = engine.unsettled ?: return
        val done = store[id]?.takeIf { it.state.isActive }?.let(engine::salvage)
        if (done != null) store.change(id, { it.state.isActive }) { done }
        else if (store[id]?.state != JobState.DONE) engine.takeBack()
        if (store.flush()) engine.settled()
    }

    private fun next(): Run? = synchronized(gate) {
        while (!holding) {
            val id = store.jobs.value.firstOrNull { it.state == JobState.QUEUED }?.id ?: break
            // It may have been cancelled since the line above.
            store.change(id, { it.state == JobState.QUEUED }) { it.copy(state = if (_paused.value) JobState.PAUSED else JobState.RUNNING, error = null) } ?: continue
            return Run(id).also { current = it }
        }
        // Nothing is left that a pause could apply to.
        if (_paused.value) { _paused.value = false; engine.resume() }
        _progress.value = null
        _busy.value = false
        null
    }

    private suspend fun process(run: Run) {
        store.flush()
        _progress.value = run.id to JobProgress()
        var result: Job? = null
        val task = scope.launch(Dispatchers.Default, CoroutineStart.LAZY) {
            _paused.first { !it }
            val job = store[run.id] ?: return@launch
            result = try {
                engine.run(job) { p -> _progress.value = run.id to p }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                job.copy(state = JobState.FAILED, error = JobError.UNKNOWN, log = e.stackTraceToString().take(3000), finishedAt = System.currentTimeMillis())
            }
        }
        synchronized(gate) {
            run.task = task
            if (run.stop != null) task.cancel() else if (!_paused.value) engine.resume()
        }
        task.start()
        task.join()

        // Stopping can come too late, when the result is already in place.
        val end = result ?: store[run.id]?.let(engine::salvage)
        if (end?.state != JobState.DONE) engine.takeBack()
        val stopped = synchronized(gate) {
            store.change(run.id, { it.state.isActive }) {
                when {
                    end != null -> end
                    run.stop == JobState.QUEUED -> it.copy(state = JobState.QUEUED, interrupted = true)
                    else -> it.copy(state = JobState.CANCELLED, finishedAt = System.currentTimeMillis(), interrupted = false)
                }
            }
            current = null
            run.stop
        }
        if (store.flush()) engine.settled()
        // Work that will be continued stays, everything else goes.
        if (if (end != null) !end.canContinue else stopped != JobState.QUEUED) engine.discard(run.id)
        if (end != null) _finished.tryEmit(end)
    }

    fun pause() = synchronized(gate) {
        val id = current?.id ?: return@synchronized
        // The job may have ended a moment ago, and a finished one must stay finished.
        store.change(id, { it.state == JobState.RUNNING }) { it.copy(state = JobState.PAUSED) } ?: return@synchronized
        _paused.value = true
        engine.pause()
    }

    fun resume() {
        val running = synchronized(gate) {
            engine.resume()
            current?.let { r -> store.change(r.id, { it.state == JobState.PAUSED }) { it.copy(state = JobState.RUNNING) } }
            _paused.value = false
            current != null
        }
        if (!running) start()
    }

    fun cancel(id: String) {
        synchronized(gate) {
            val c = current
            if (c?.id == id) return stop(c, JobState.CANCELLED)
            store.change(id, { it.state.isActive }) { it.copy(state = JobState.CANCELLED, finishedAt = System.currentTimeMillis(), interrupted = false) } ?: return
        }
        // At once, because the same job may be started again right after this.
        engine.discard(id)
        scope.launch(Dispatchers.IO) { store.flush() }
    }

    /** Only while holding [gate]. */
    private fun stop(run: Run, reason: JobState) {
        // The user's wish to cancel wins over a pause for later, in either order.
        if (run.stop != JobState.CANCELLED) run.stop = reason
        _paused.value = false
        engine.stop()
        run.task?.cancel()
        engine.resume()
    }

    fun cancelAll() {
        store.jobs.value.filter { it.state == JobState.QUEUED }.forEach { cancel(it.id) }
        synchronized(gate) { current?.let { stop(it, JobState.CANCELLED) } }
    }

    /** Stops without losing work; used when Android's daily limit for this kind of service is reached. */
    fun holdForLater() = synchronized(gate) {
        holding = true
        current?.let { stop(it, JobState.QUEUED) }
        Unit
    }

    fun retry(id: String, change: (JobSpec) -> JobSpec = { it }) {
        // A second tap finds the job waiting or running already.
        var restart = false
        val job = store.change(id, { !it.state.isActive && it.state != JobState.DONE }) {
            val spec = change(it.spec)
            restart = spec != it.spec
            Job(id = it.id, spec = spec, inputBytes = it.inputBytes, interrupted = it.canContinue && !restart)
        } ?: return
        // Pieces made with other options would not fit.
        if (restart) engine.discard(id)
        store.move(id, Int.MAX_VALUE)
        scope.launch(Dispatchers.IO) { store.flush(); engine.keepAccess(listOf(job.spec)) }
        start()
    }

    /** Takes entries off the queue screen. Finished ones stay in the library. */
    fun clear(ids: Set<String>) {
        ids.forEach(::cancel)
        ids.forEach { id -> store.change(id, { it.state == JobState.DONE }) { it.copy(cleared = true) } }
        store.remove(ids.filter { store[it]?.state != JobState.DONE }.toSet())
    }
}

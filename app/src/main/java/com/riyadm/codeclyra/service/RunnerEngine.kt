package com.riyadm.codeclyra.service

import com.riyadm.codeclyra.data.Access
import com.riyadm.codeclyra.data.Job
import com.riyadm.codeclyra.data.JobProgress
import com.riyadm.codeclyra.data.JobState
import com.riyadm.codeclyra.data.Publisher
import com.riyadm.codeclyra.data.SaveTo
import com.riyadm.codeclyra.data.Settings
import com.riyadm.codeclyra.data.uris
import com.riyadm.codeclyra.engine.Ffmpeg
import com.riyadm.codeclyra.engine.JobRunner
import com.riyadm.codeclyra.media.JobSpec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File

/** Connects the queue to ffmpeg, the work folders and the places where results are saved. */
class RunnerEngine(
    private val scope: CoroutineScope,
    private val settings: Settings,
    private val ff: Ffmpeg,
    private val runner: JobRunner,
    private val publisher: Publisher,
    private val access: Access,
) : Engine {
    override suspend fun run(job: Job, onProgress: (JobProgress) -> Unit): Job {
        val s = settings.state.first { it.loaded }
        publisher.begin(job.id)
        return runner.run(job, s, onProgress)
    }

    override fun pause() = ff.queueControl.pause()
    override fun resume() = ff.queueControl.resume()
    override fun stop() = publisher.stop()

    override fun tidy(jobs: List<Job>) {
        val (active, ended) = jobs.partition { it.state.isActive }
        runner.cleanUp((active + ended.filter { it.canContinue }).mapTo(HashSet()) { it.id })
        // The originals of recent results are still offered for comparing and deleting.
        access.release((active + ended.sortedByDescending { it.finishedAt }.take(200)).flatMapTo(HashSet()) { it.spec.uris() })
    }

    override val unsettled: String? get() = publisher.journal.entry?.job

    override fun salvage(job: Job): Job? {
        // JobRunner names its results "out." or "out_", and only deletes them once every one is saved.
        val produced = runner.workDir(job.id).listFiles { f -> (f.name.startsWith("out.") || f.name.startsWith("out_")) && f.length() > 0 }?.size ?: 0
        val files = publisher.journal.complete(job.id, produced) ?: return null
        return job.copy(state = JobState.DONE, finishedAt = System.currentTimeMillis(), outputs = files, outputBytes = files.sumOf { it.size }, error = null, log = "", interrupted = false)
    }

    override fun takeBack() = publisher.takeBack()
    override fun settled() = publisher.journal.clear()

    override fun discard(id: String) {
        val dir = runner.workDir(id)
        if (!dir.exists()) return
        // Several gigabytes take a while to delete, but moving them out of the way does not. Leftovers go with the next clean-up.
        val old = File(dir.parentFile, "old-${System.nanoTime()}")
        if (dir.renameTo(old)) scope.launch(Dispatchers.IO) { old.deleteRecursively() } else dir.deleteRecursively()
    }

    override fun keepAccess(specs: List<JobSpec>) {
        val s = settings.state.value
        access.keep(specs.flatMapTo(LinkedHashSet()) { it.uris() }, if (s.saveTo == SaveTo.FOLDER) s.folderUri else "")
    }
}

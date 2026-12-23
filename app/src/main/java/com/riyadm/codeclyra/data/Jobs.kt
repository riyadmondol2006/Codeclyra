package com.riyadm.codeclyra.data

import com.riyadm.codeclyra.engine.Phase
import com.riyadm.codeclyra.media.JobSpec
import com.riyadm.codeclyra.media.Kind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import java.io.File
import java.util.UUID

@Serializable
enum class JobState { QUEUED, RUNNING, PAUSED, DONE, KEPT_ORIGINAL, FAILED, CANCELLED;
    val isActive get() = this == QUEUED || this == RUNNING || this == PAUSED
}

@Serializable
enum class JobError { UNKNOWN, NO_SPACE, NO_VIDEO, NO_AUDIO, UNREADABLE, CORRUPT, UNSUPPORTED, TARGET_TOO_SMALL, NOTHING_TO_DO, NEED_TWO_FILES, BAD_COMMAND, CANNOT_SAVE }

@Serializable
data class OutputFile(
    val uri: String,
    val name: String,
    val size: Long,
    val mime: String,
    val kind: Kind,
    val durationMs: Long = 0,
    val location: String = "",
    /** The folder chosen in Settings could not be used, so the file went to [location] instead. */
    val elsewhere: Boolean = false,
)

@Serializable
data class Job(
    val id: String = UUID.randomUUID().toString(),
    val spec: JobSpec,
    val state: JobState = JobState.QUEUED,
    val createdAt: Long = System.currentTimeMillis(),
    val finishedAt: Long = 0,
    val tookMs: Long = 0,
    val error: JobError? = null,
    val log: String = "",
    val outputs: List<OutputFile> = emptyList(),
    val inputBytes: Long = 0,
    val outputBytes: Long = 0,
    /** VMAF score when quality was measured. */
    val score: Double? = null,
    /** The hardware encoder failed and the job was finished in software. */
    val fellBack: Boolean = false,
    /** Android stopped the app while this was running. */
    val interrupted: Boolean = false,
    val originalDeleted: Boolean = false,
    /** Removed from the queue screen; the finished file stays in the library. */
    val cleared: Boolean = false,
) {
    val title get() = spec.inputs.firstOrNull()?.name.orEmpty()

    /** It failed for want of space or a place to save, so a retry can pick up the finished work. */
    val canContinue get() = state == JobState.FAILED && (error == JobError.NO_SPACE || error == JobError.CANNOT_SAVE)
}

data class JobProgress(
    val phase: Phase = Phase.PREPARING,
    val fraction: Float = 0f,
    val speed: Float = 0f,
    val fps: Float = 0f,
    val etaMs: Long = -1,
    val bytesSoFar: Long = 0,
)

val AppJson = Json { ignoreUnknownKeys = true; encodeDefaults = false; coerceInputValues = true }

/** The queue and its history, kept in one small file that is replaced in one step. */
@OptIn(FlowPreview::class)
class JobStore(private val file: File, scope: CoroutineScope) {
    private val _jobs = MutableStateFlow(load())
    val jobs: StateFlow<List<Job>> = _jobs

    /** What the file holds now; null while it differs from anything in memory. */
    private var saved: List<Job>? = null

    init {
        // A full disk can refuse a write, so keep trying until the newest state is safe.
        scope.launch(Dispatchers.IO) { _jobs.debounce(250).collectLatest { while (!flush()) delay(RETRY_MS) } }
    }

    private fun load(): List<Job> {
        val text = runCatching { file.readText() }.getOrNull() ?: return emptyList()
        val found = runCatching { decode(text) }.getOrNull()
        // Something could not be read. Keep the file as it was, because the next save replaces it.
        if (found == null || found.second) runCatching { file.copyTo(File(file.path + ".damaged"), overwrite = true) }
        // Anything still "running" was cut short by a restart; it goes back in the queue and continues.
        return found?.first.orEmpty().map { if (it.state == JobState.RUNNING || it.state == JobState.PAUSED) it.copy(state = JobState.QUEUED, interrupted = true) else it }
    }

    /** Writes the newest state now; used for changes that must survive a crash. Returns false when that failed. */
    fun flush(): Boolean = synchronized(file) {
        // Read inside the lock: a slower thread must not put an older list over a newer one.
        val now = _jobs.value
        if (now === saved) return true
        val ok = replaceFile(file, AppJson.encodeToString(SERIALIZER, now))
        if (ok) saved = now
        ok
    }

    operator fun get(id: String) = _jobs.value.firstOrNull { it.id == id }
    fun add(list: List<Job>) = _jobs.update { trimHistory(it + list) }
    fun update(id: String, f: (Job) -> Job) = _jobs.update { l -> l.map { if (it.id == id) f(it) else it } }
    fun remove(ids: Set<String>) = _jobs.update { l -> l.filterNot { it.id in ids } }
    fun move(id: String, toIndex: Int) = _jobs.update { l ->
        val item = l.firstOrNull { it.id == id } ?: return@update l
        val rest = l.toMutableList().apply { remove(item) }
        rest.add(toIndex.coerceIn(0, rest.size), item); rest
    }

    /** Changes a job only if [test] still holds at that moment. Returns the new version, or null when nothing was changed. */
    fun change(id: String, test: (Job) -> Boolean, f: (Job) -> Job): Job? {
        while (true) {
            val old = _jobs.value
            val i = old.indexOfFirst { it.id == id }
            if (i < 0 || !test(old[i])) return null
            val new = f(old[i])
            if (_jobs.compareAndSet(old, old.toMutableList().also { it[i] = new })) return new
        }
    }

    companion object {
        private const val RETRY_MS = 10_000L
        private const val KEEP_DONE = 2000
        private const val KEEP_OTHER = 200
        private const val KEEP_LOGS = 30
        private val SERIALIZER = ListSerializer(Job.serializer())

        /** Reads each job on its own, so one that this version cannot understand does not take the others with it. The flag tells whether any was left out. */
        internal fun decode(text: String): Pair<List<Job>, Boolean> {
            val all = AppJson.parseToJsonElement(text).jsonArray
            val good = all.mapNotNull { e ->
                val job = runCatching { AppJson.decodeFromJsonElement(Job.serializer(), e) }.getOrNull() ?: return@mapNotNull null
                // Unknown values fall back to their default, which for the state would start the job again.
                val state = (e.jsonObject["state"] as? JsonPrimitive)?.contentOrNull
                if (state == null || JobState.entries.any { it.name == state }) job else job.copy(state = JobState.FAILED)
            }.distinctBy { it.id }
            return good to (good.size < all.size)
        }

        /** The whole list is written on every change, so very old entries are dropped. The finished files themselves stay where they are. */
        internal fun trimHistory(l: List<Job>): List<Job> {
            val (done, other) = l.filter { !it.state.isActive }.sortedByDescending { it.finishedAt }.partition { it.state == JobState.DONE }
            val drop = (done.drop(KEEP_DONE) + other.drop(KEEP_OTHER)).mapTo(HashSet()) { it.id }
            val quiet = other.drop(KEEP_LOGS).filter { it.log.isNotEmpty() }.mapTo(HashSet()) { it.id }
            return if (drop.isEmpty() && quiet.isEmpty()) l else l.filter { it.id !in drop }.map { if (it.id in quiet) it.copy(log = "") else it }
        }
    }
}

/** Puts [text] in [file] so that a crash or a full disk leaves either the old or the new content, never half of it. */
internal fun replaceFile(file: File, text: String): Boolean {
    val next = File(file.path + ".new")
    return runCatching {
        next.outputStream().use { it.write(text.encodeToByteArray()); it.flush(); it.fd.sync() }
        next.renameTo(file)
    }.getOrDefault(false).also { if (!it) next.delete() }
}

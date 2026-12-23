package com.riyadm.codeclyra.data

import kotlinx.serialization.Serializable
import java.io.File

/**
 * Remembers what a job has put into the user's folders until the queue has recorded how that job ended.
 *
 * Copying a long video takes a while and can be cut off by Cancel, by Android's time limit or by a killed
 * process. Without this note the half-written file would stay behind, and the next run would save a second copy.
 */
class Journal(private val file: File) {
    @Serializable
    data class Entry(
        val job: String,
        /** The file being written right now. */
        val open: String = "",
        val done: List<OutputFile> = emptyList(),
        /** Saving failed, so whatever is in [done] is not the whole result. */
        val broken: Boolean = false,
    )

    @Volatile
    var entry: Entry? = runCatching { AppJson.decodeFromString(Entry.serializer(), file.readText()) }.getOrNull()
        private set

    fun begin(job: String) = set(Entry(job))
    fun opened(uri: String) = change { it.copy(open = uri) }
    fun closed(out: OutputFile) = change { it.copy(open = "", done = it.done + out) }
    fun dropped() = change { it.copy(open = "") }
    fun failed() = change { it.copy(broken = true) }

    fun clear() = synchronized(this) { entry = null; file.delete(); Unit }

    /** All files of [job], or null if some are missing. [produced] is how many finished files are still in the work folder. */
    fun complete(job: String, produced: Int): List<OutputFile>? = entry?.takeIf { it.job == job && !it.broken && it.open.isEmpty() && it.done.isNotEmpty() && it.done.size >= produced }?.done

    private fun change(f: (Entry) -> Entry) = synchronized(this) { entry?.let { set(f(it)) }; Unit }

    private fun set(e: Entry) = synchronized(this) {
        entry = e
        // Most jobs never get as far as saving, so the file only exists while there is something to undo.
        if (e.open.isNotEmpty() || e.done.isNotEmpty()) replaceFile(file, AppJson.encodeToString(Entry.serializer(), e)) else file.delete()
        Unit
    }
}

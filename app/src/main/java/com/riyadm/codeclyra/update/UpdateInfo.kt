package com.riyadm.codeclyra.update

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** One APK of a release. */
@Serializable
data class UpdateFile(val url: String, val size: Long, val sha256: String)

/** The file `update.json` that every release carries. [files] is keyed by CPU type, or "universal". */
@Serializable
data class UpdateInfo(val versionName: String, val versionCode: Int, val notes: String = "", val files: Map<String, UpdateFile> = emptyMap()) {

    /** The smallest APK this phone can use. [abis] lists what it supports, best first. */
    fun fileFor(abis: List<String>): UpdateFile? = (abis + "universal").firstNotNullOfOrNull { files[it] }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        /** Null when the text is not a usable description of a release. */
        fun parse(text: String): UpdateInfo? = runCatching { json.decodeFromString(serializer(), text) }.getOrNull()?.takeIf { i ->
            i.versionCode > 0 && i.versionName.matches(Regex("[0-9][0-9A-Za-z.+-]{0,30}")) && i.files.isNotEmpty() &&
                i.files.values.all { it.size > 0 && it.sha256.matches(Regex("[0-9a-f]{64}")) }
        }
    }
}

package com.riyadm.codeclyra.ui

import android.app.Application
import android.graphics.Bitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.riyadm.codeclyra.App
import com.riyadm.codeclyra.data.AppJson
import com.riyadm.codeclyra.engine.DeviceCaps
import com.riyadm.codeclyra.engine.Planner
import com.riyadm.codeclyra.engine.SmartResult
import com.riyadm.codeclyra.engine.SmartSearch
import com.riyadm.codeclyra.engine.Source
import com.riyadm.codeclyra.media.Container
import com.riyadm.codeclyra.media.InputRef
import com.riyadm.codeclyra.media.JobSpec
import com.riyadm.codeclyra.media.Kind
import com.riyadm.codeclyra.media.Measured
import com.riyadm.codeclyra.media.MediaInfo
import com.riyadm.codeclyra.media.Profile
import com.riyadm.codeclyra.media.Tool
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

sealed interface QualityTest {
    data object None : QualityTest
    data class Running(val progress: Float) : QualityTest
    data class Done(val result: SmartResult, val before: Bitmap?, val after: Bitmap?) : QualityTest
    data object Failed : QualityTest
}

data class EditorState(
    val spec: JobSpec? = null,
    val infos: Map<String, MediaInfo> = emptyMap(),
    val unreadable: Set<String> = emptySet(),
    val loading: Boolean = true,
    val sourceBytes: Long = 0,
    val estimate: Long? = null,
    val outWidth: Int = 0,
    val outHeight: Int = 0,
    val usesHardware: Boolean = false,
    val copiesVideo: Boolean = false,
    val test: QualityTest = QualityTest.None,
    /** The profile these options came from, so changes can be saved back to it. */
    val profile: String? = null,
    /** Name of the preset or profile applied last, until something is changed by hand. */
    val setup: String? = null,
) {
    val first: InputRef? get() = spec?.inputs?.firstOrNull()
    val info: MediaInfo? get() = first?.let { infos[it.uri] }
    val isBatch get() = spec != null && !spec.tool.multiInput && spec.inputs.size > 1
    val durationMs get() = info?.durationMs ?: first?.durationMs ?: 0
}

/** Holds the options being edited. Lives as long as the activity, so adding files does not lose choices. */
class EditorViewModel(app: Application, private val saved: SavedStateHandle) : AndroidViewModel(app) {
    private val graph = (app as App).graph
    private val _state = MutableStateFlow(EditorState())
    val state: StateFlow<EditorState> = _state
    private var probing: Job? = null
    private var testing: Job? = null

    init {
        saved.get<String>("spec")?.let { runCatching { AppJson.decodeFromString(JobSpec.serializer(), it) }.getOrNull() }?.let { open(it) }
    }

    fun begin(tool: Tool, inputs: List<InputRef>) {
        val kindSafe = inputs.filter { it.size >= 0 }
        open(Defaults.spec(tool, kindSafe, graph.settings.state.value, graph.settings.lastSpec(tool), DeviceCaps.caps))
    }

    fun open(job: JobSpec) {
        val spec = job.copy(measured = null)
        testing?.cancel()
        _state.value = EditorState(spec)
        saved["spec"] = AppJson.encodeToString(JobSpec.serializer(), spec)
        probe()
    }

    fun append(inputs: List<InputRef>) {
        _state.update { s -> s.copy(spec = s.spec?.let { it.copy(inputs = it.inputs + inputs) }) }
        _state.value.spec?.let { saved["spec"] = AppJson.encodeToString(JobSpec.serializer(), it) }
        probe()
    }

    private fun probe() {
        probing?.cancel()
        _state.update { it.copy(loading = true) }
        probing = viewModelScope.launch {
            for (ref in _state.value.spec?.inputs.orEmpty()) {
                if (ref.uri in _state.value.infos || ref.uri in _state.value.unreadable) continue
                try {
                    val i = graph.previews.probe(ref)
                    _state.update { it.copy(infos = it.infos + (ref.uri to i)) }
                    recalculate()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    _state.update { it.copy(unreadable = it.unreadable + ref.uri) }
                }
            }
            _state.update { s ->
                val spec = s.spec ?: return@update s.copy(loading = false)
                s.copy(loading = false, spec = if (spec.inputs.size == 1) Defaults.withDuration(spec, s.durationMs) else spec)
            }
            recalculate()
        }
    }

    fun update(f: (JobSpec) -> JobSpec) {
        val old = _state.value.spec ?: return
        val new = f(old)
        if (new == old) return
        val pictureChanged = new.video != old.video || new.container != old.container || new.trim != old.trim || new.audio.codec != old.audio.codec
        if (pictureChanged) testing?.cancel()
        _state.update { it.copy(spec = new, setup = null, test = if (pictureChanged) QualityTest.None else it.test) }
        saved["spec"] = AppJson.encodeToString(JobSpec.serializer(), new)
        recalculate()
    }

    private fun recalculate() {
        val s = _state.value
        val spec = s.spec ?: return
        val sources = spec.inputs.mapNotNull { r -> s.infos[r.uri]?.let { Source(r, it) } }
        if (sources.isEmpty()) return
        val dir = File(getApplication<Application>().cacheDir, "estimate")
        var estimate: Long? = 0
        var hw = false; var copies = false; var w = 0; var h = 0
        val groups = if (spec.tool.multiInput) listOf(sources) else sources.map { listOf(it) }
        groups.forEachIndexed { i, g ->
            val p = Planner(spec.copy(inputs = g.map { it.ref }).sized(g.sumOf { it.info.sizeBytes }), g, DeviceCaps.caps, dir)
            estimate = p.estimateBytes()?.let { e -> estimate?.plus(e) }
            if (i == 0 && spec.container.kind == Kind.VIDEO && spec.container.video.isNotEmpty() && g[0].info.video != null) runCatching {
                val size = p.outputSize(); w = size.w; h = size.h
                copies = p.copiesVideo()
                hw = !copies && p.hardware(p.videoCodec, size.w, size.h, p.usesTenBit(g[0].info, p.videoCodec)) != null
            }
        }
        if (spec.tool in setOf(Tool.FRAMES, Tool.GIF, Tool.COMMAND) || estimate == 0L) estimate = null
        val kept = if (spec.tool in setOf(Tool.TRIM_VIDEO, Tool.TRIM_AUDIO) || spec.container.kind != spec.inputs.first().kind) 0 else sources.sumOf { it.info.sizeBytes }
        _state.update { it.copy(estimate = estimate, sourceBytes = kept, usesHardware = hw, copiesVideo = copies, outWidth = w, outHeight = h) }
    }

    /** Runs the quality search on the first file and shows a before/after picture. */
    fun testQuality() {
        val s = _state.value
        val spec = s.spec ?: return
        val info = s.info ?: return
        testing?.cancel()
        testing = viewModelScope.launch {
            _state.update { it.copy(test = QualityTest.Running(0f)) }
            try {
                val dir = File(getApplication<Application>().cacheDir, "quality").apply { deleteRecursively(); mkdirs() }
                val one = spec.copy(inputs = listOf(s.first!!))
                val r = withContext(Dispatchers.IO) {
                    SmartSearch(graph.ffmpeg, DeviceCaps.caps).find(one, Source(s.first!!, info), dir) { p -> _state.update { it.copy(test = QualityTest.Running(p)) } }
                }
                val at = 600L
                val a = graph.previews.frame(fileRef(r.reference), at, 1600)
                val b = graph.previews.frame(fileRef(r.encoded), at, 1600)
                dir.deleteRecursively()
                _state.update { it.copy(test = QualityTest.Done(r, a, b)) }
            } catch (e: CancellationException) {
                _state.update { it.copy(test = QualityTest.None) }
                throw e
            } catch (_: Exception) {
                _state.update { it.copy(test = QualityTest.Failed) }
            }
        }
    }

    fun cancelTest() { testing?.cancel() }

    private fun fileRef(f: File) = InputRef(android.net.Uri.fromFile(f).toString(), f.name, f.length())

    fun applyProfile(p: Profile) {
        applyOptions(p)
        _state.update { it.copy(profile = p.id, setup = p.name) }
    }

    fun applyPreset(p: Preset, name: String) {
        val v = _state.value.info?.video
        val short = v?.let { minOf(it.displayWidth, it.displayHeight) } ?: 0
        update { it.copy(container = p.container, video = p.video(short, graph.settings.state.value.encoder), audio = p.audio) }
        _state.update { it.copy(profile = null, setup = name) }
    }

    private fun applyOptions(p: Profile) = update { it.copy(container = p.container, video = p.video.copy(crop = it.video.crop), audio = p.audio, meta = p.meta.copy(edits = it.meta.edits)) }

    /** Saves the current options as a new profile, or over the one with [id]. */
    fun saveProfile(name: String, id: String? = null) {
        val s = _state.value.spec ?: return
        val p = Profile(id ?: UUID.randomUUID().toString(), name, s.container, s.video.copy(crop = null, watermark = null, burnSubtitle = -1), s.audio, s.meta.copy(edits = emptyMap(), coverUri = null))
        graph.settings.update { x -> x.copy(profiles = if (id == null) x.profiles + p else x.profiles.map { if (it.id == id) p else it }) }
        _state.update { it.copy(profile = p.id, setup = name) }
    }

    /** Queues the work. With several files, each becomes its own job with the same options. */
    fun start(): List<String> {
        val s = _state.value
        val spec = s.spec ?: return emptyList()
        val good = spec.inputs.filter { it.uri !in s.unreadable }.map { r -> s.infos[r.uri]?.let { i -> r.copy(durationMs = i.durationMs, size = i.sizeBytes.takeIf { b -> b > 0 } ?: r.size) } ?: r }
        if (good.isEmpty()) return emptyList()
        graph.settings.rememberSpec(spec)
        val measured = (s.test as? QualityTest.Done)?.result?.takeIf { !it.pointless && good.size == 1 }?.let { Measured(it.quality, it.videoKbps, it.score) }
        val specs = if (spec.tool.multiInput || spec.tool == Tool.COMMAND) listOf(spec.copy(inputs = good).sized(good.sumOf { it.size }))
        else good.mapIndexed { i, r -> spec.copy(inputs = listOf(r), outputName = if (good.size > 1 && spec.outputName.isNotBlank()) "${spec.outputName}_${i + 1}" else spec.outputName, measured = measured).sized(r.size) }
        testing?.cancel()
        return graph.queue.enqueue(specs)
    }

    fun setContainer(c: Container) = update { s ->
        // Options that the new file type cannot hold fall back to its recommended choice.
        s.copy(
            container = c,
            video = s.video.copy(codec = s.video.codec?.takeIf { it == com.riyadm.codeclyra.media.VCodec.COPY || it in c.video }),
            audio = s.audio.copy(codec = s.audio.codec?.takeIf { it == com.riyadm.codeclyra.media.ACodec.COPY || it == com.riyadm.codeclyra.media.ACodec.NONE || it in c.audio }),
        )
    }
}

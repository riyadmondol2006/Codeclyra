package com.riyadm.codeclyra.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.riyadm.codeclyra.R
import com.riyadm.codeclyra.data.Job
import com.riyadm.codeclyra.data.JobState
import com.riyadm.codeclyra.data.LibrarySort
import com.riyadm.codeclyra.data.OutputFile
import com.riyadm.codeclyra.media.InputRef
import com.riyadm.codeclyra.media.Kind
import com.riyadm.codeclyra.ui.LocalGraph
import com.riyadm.codeclyra.ui.components.Confirm
import com.riyadm.codeclyra.ui.components.EmptyState
import com.riyadm.codeclyra.ui.components.Glyph
import com.riyadm.codeclyra.ui.components.GlyphButton
import com.riyadm.codeclyra.ui.components.NavigationBarSpacer
import com.riyadm.codeclyra.ui.components.ScreenBar
import com.riyadm.codeclyra.ui.components.SizeStrip
import com.riyadm.codeclyra.ui.components.Thumb
import com.riyadm.codeclyra.ui.components.isolated
import com.riyadm.codeclyra.ui.exists
import com.riyadm.codeclyra.ui.formatBytes
import com.riyadm.codeclyra.ui.formatDuration
import com.riyadm.codeclyra.ui.rememberDeleter
import com.riyadm.codeclyra.ui.shareFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun LibraryScreen(onOpen: (String) -> Unit, onTools: () -> Unit) {
    val graph = LocalGraph.current
    val ctx = LocalContext.current
    val jobs by graph.store.jobs.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val s by graph.settings.state.collectAsStateWithLifecycle()
    var kind by rememberSaveable { mutableStateOf<Kind?>(null) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var confirm by rememberSaveable { mutableStateOf(false) }
    val picked = rememberSaveable(saver = listSaver({ it.toList() }, { it.toMutableStateList() })) { mutableStateListOf<String>() }

    // Files deleted elsewhere should not linger here. They are only hidden, because an SD card may just be out of the phone.
    var gone by remember { mutableStateOf(emptySet<String>()) }
    LifecycleResumeEffect(Unit) {
        val check = scope.launch { gone = withContext(Dispatchers.IO) { graph.store.jobs.value.filter { it.state == JobState.DONE && it.outputs.isNotEmpty() && it.outputs.none { o -> exists(ctx, o.uri) } }.map { it.id }.toSet() } }
        onPauseOrDispose { check.cancel() }
    }

    val done = remember(jobs, kind, query, s.sort, s.sortAscending, gone) {
        val by: Comparator<Job> = when (s.sort) {
            LibrarySort.DATE -> compareBy { it.finishedAt }
            LibrarySort.NAME -> compareBy(String.CASE_INSENSITIVE_ORDER) { it.outputs.first().name }
            LibrarySort.SIZE -> compareBy { it.outputBytes }
            LibrarySort.DURATION -> compareBy { it.outputs.first().durationMs }
        }
        jobs.filter { it.state == JobState.DONE && it.outputs.isNotEmpty() && it.id !in gone && (kind == null || it.outputs[0].kind == kind) && (query.isBlank() || it.outputs.any { o -> o.name.contains(query, true) }) }
            .sortedWith(if (s.sortAscending) by else by.reversed())
    }
    val chosen = done.filter { it.id in picked }
    val delete = rememberDeleter { gone ->
        jobs.filter { j -> j.outputs.isNotEmpty() && j.outputs.all { it.uri in gone } }.map { it.id }.toSet().let { graph.store.remove(it) }
        picked.clear()
    }
    BackHandler(picked.isNotEmpty() || searching) { if (searching) { searching = false; query = "" } else picked.clear() }

    Scaffold(containerColor = MaterialTheme.colorScheme.surface, contentWindowInsets = WindowInsets(0), topBar = {
        when {
            chosen.isNotEmpty() -> ScreenBar(pluralStringResource(R.plurals.files_selected, chosen.size, chosen.size), { picked.clear() }) {
                GlyphButton(R.drawable.ic_check_circle, stringResource(R.string.select_all)) { picked.clear(); picked.addAll(done.map { it.id }) }
                GlyphButton(R.drawable.ic_share, stringResource(R.string.share)) { shareFiles(ctx, chosen.flatMap { it.outputs }) }
                GlyphButton(R.drawable.ic_delete, stringResource(R.string.delete)) { confirm = true }
            }
            searching -> SearchBar(query, { query = it }) { searching = false; query = "" }
            else -> ScreenBar(stringResource(R.string.tab_library), null) {
                if (jobs.any { it.state == JobState.DONE && it.outputs.isNotEmpty() }) {
                    GlyphButton(R.drawable.ic_search, stringResource(R.string.search)) { searching = true }
                    SortMenu()
                    GlyphButton(if (s.grid) R.drawable.ic_view_list else R.drawable.ic_grid_view, stringResource(R.string.change_view)) { graph.settings.update { it.copy(grid = !it.grid) } }
                }
            }
        }
    }) { pad ->
        Column(Modifier.padding(top = pad.calculateTopPadding()).fillMaxSize()) {
            if (jobs.none { it.state == JobState.DONE && it.outputs.isNotEmpty() && it.id !in gone }) {
                EmptyState(R.drawable.ic_folder_open, stringResource(R.string.library_empty), stringResource(R.string.library_empty_text), Modifier.navigationBarsPadding()) { FilledTonalButton(onTools) { Text(stringResource(R.string.choose_tool)) } }
                return@Column
            }
            FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(null to R.string.all, Kind.VIDEO to R.string.videos, Kind.AUDIO to R.string.audio).forEach { (k, t) -> FilterChip(kind == k, { kind = k }, { Text(stringResource(t)) }) }
            }
            if (done.isEmpty()) EmptyState(R.drawable.ic_search, stringResource(R.string.no_match), if (query.isBlank()) "" else stringResource(R.string.no_match_text), Modifier.imePadding())
            else LazyVerticalGrid(GridCells.Adaptive(if (!s.grid) 320.dp else if (LocalWindowInfo.current.containerDpSize.width >= 600.dp) 180.dp else 132.dp), Modifier.fillMaxSize().imePadding(), contentPadding = PaddingValues(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(done, key = { it.id }) { j ->
                    val sel = j.id in picked
                    val mod = Modifier.animateItem().clip(MaterialTheme.shapes.medium).background(if (sel) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                        .combinedClickable(role = Role.Button, onLongClick = { if (!sel) picked.add(j.id) }) { if (picked.isEmpty()) onOpen(j.id) else if (sel) picked.remove(j.id) else picked.add(j.id) }
                        .semantics { if (picked.isNotEmpty()) selected = sel }
                    if (s.grid) Card(j, sel, mod) else Line(j, sel, mod)
                }
                item(key = "end", span = { GridItemSpan(maxLineSpan) }) { NavigationBarSpacer() }
            }
        }
    }
    if (confirm) Confirm(stringResource(R.string.delete_title), chosen.sumOf { it.outputs.size }.let { pluralStringResource(R.plurals.delete_text, it, it) }, stringResource(R.string.delete), { confirm = false }, danger = true) { delete(chosen.flatMap { j -> j.outputs.map { it.uri } }) }
}

fun OutputFile.toRef() = InputRef(uri, name, size, durationMs, kind)

/** Length or number of files, and the size. */
@Composable
fun meta(j: Job): String {
    val o = j.outputs.first()
    return listOfNotNull(if (j.outputs.size > 1) pluralStringResource(R.plurals.files, j.outputs.size, j.outputs.size) else o.durationMs.takeIf { it > 0 }?.let(::formatDuration), formatBytes(j.outputBytes)).joinToString("  ·  ") { it.isolated() }
}

@Composable
private fun Card(j: Job, sel: Boolean, modifier: Modifier) = Column(modifier.padding(4.dp)) {
    Box {
        Thumb(j.outputs.first().toRef(), Modifier.fillMaxWidth().aspectRatio(1.4f).clip(MaterialTheme.shapes.small), 170.dp)
        if (sel) Box(Modifier.align(Alignment.TopEnd).padding(6.dp).size(24.dp).background(MaterialTheme.colorScheme.primary, CircleShape), Alignment.Center) { Glyph(R.drawable.ic_check, size = 16.dp, tint = MaterialTheme.colorScheme.onPrimary) }
    }
    Text(j.outputs.first().name.isolated(), Modifier.padding(top = 6.dp, start = 2.dp, end = 2.dp), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
    Text(meta(j), Modifier.padding(horizontal = 2.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
}

@Composable
private fun Line(j: Job, sel: Boolean, modifier: Modifier) = Row(modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    Thumb(j.outputs.first().toRef(), Modifier.size(60.dp).clip(MaterialTheme.shapes.small), 60.dp)
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(j.outputs.first().name.isolated(), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (j.spec.tool in SHRINKS) SizeStrip(j.inputBytes, j.outputBytes, compact = true) else Text(meta(j), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (sel) Glyph(R.drawable.ic_check_circle, tint = MaterialTheme.colorScheme.primary)
}

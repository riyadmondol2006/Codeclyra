package com.riyadm.codeclyra.ui.screens

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings as SystemSettings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SecondaryScrollableTabRow
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.riyadm.codeclyra.R
import com.riyadm.codeclyra.data.AppJson
import com.riyadm.codeclyra.data.LibraryItem
import com.riyadm.codeclyra.data.LibrarySort
import com.riyadm.codeclyra.media.InputRef
import com.riyadm.codeclyra.media.Kind
import com.riyadm.codeclyra.media.Tool
import com.riyadm.codeclyra.ui.LocalGraph
import com.riyadm.codeclyra.ui.components.EmptyState
import com.riyadm.codeclyra.ui.components.Glyph
import com.riyadm.codeclyra.ui.components.GlyphButton
import com.riyadm.codeclyra.ui.components.Note
import com.riyadm.codeclyra.ui.components.ScreenBar
import com.riyadm.codeclyra.ui.components.Sheet
import com.riyadm.codeclyra.ui.components.Thumb
import com.riyadm.codeclyra.ui.components.isolated
import com.riyadm.codeclyra.ui.components.largeText
import com.riyadm.codeclyra.ui.components.sideInsets
import com.riyadm.codeclyra.ui.formatBytes
import com.riyadm.codeclyra.ui.formatDuration
import com.riyadm.codeclyra.ui.formatSize
import com.riyadm.codeclyra.ui.info
import kotlinx.coroutines.launch

enum class MediaAccess { FULL, PARTIAL, NONE }

fun mediaPermissions(kind: Kind): Array<String> = when {
    Build.VERSION.SDK_INT >= 34 && kind == Kind.VIDEO -> arrayOf(Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED, Manifest.permission.ACCESS_MEDIA_LOCATION)
    Build.VERSION.SDK_INT >= 33 -> if (kind == Kind.VIDEO) arrayOf(Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.ACCESS_MEDIA_LOCATION) else arrayOf(Manifest.permission.READ_MEDIA_AUDIO)
    // Without the location permission Android hides where a video was taken, and the result would lose it.
    Build.VERSION.SDK_INT >= 29 -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.ACCESS_MEDIA_LOCATION)
    else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE)
}

fun mediaAccess(c: Context, kind: Kind): MediaAccess {
    fun has(p: String) = ContextCompat.checkSelfPermission(c, p) == PackageManager.PERMISSION_GRANTED
    val main = when {
        Build.VERSION.SDK_INT >= 33 -> if (kind == Kind.VIDEO) Manifest.permission.READ_MEDIA_VIDEO else Manifest.permission.READ_MEDIA_AUDIO
        else -> Manifest.permission.READ_EXTERNAL_STORAGE
    }
    return when {
        has(main) -> MediaAccess.FULL
        Build.VERSION.SDK_INT >= 34 && kind == Kind.VIDEO && has(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) -> MediaAccess.PARTIAL
        else -> MediaAccess.NONE
    }
}

@OptIn(ExperimentalFoundationApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun PickerScreen(tool: Tool?, append: Boolean, onBack: () -> Unit, onDone: (List<InputRef>) -> Unit) {
    val graph = LocalGraph.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by graph.settings.state.collectAsStateWithLifecycle()
    val multi = tool != null && (tool.multiInput || (tool.info.batch && !append) || tool == Tool.COMMAND)
    val both = tool == null || tool.info.anyKind || tool == Tool.TRIM_AUDIO || tool == Tool.CLEAN_AUDIO || tool == Tool.SPLIT || tool == Tool.CONVERT_AUDIO || tool == Tool.MERGE_AUDIO
    var kind by rememberSaveable { mutableStateOf(tool?.kind ?: Kind.VIDEO) }
    var access by remember(kind) { mutableStateOf(mediaAccess(ctx, kind)) }
    var reload by remember { mutableIntStateOf(0) }
    var items by remember { mutableStateOf<List<LibraryItem>?>(null) }
    var page by rememberSaveable { mutableIntStateOf(0) }
    var folder by rememberSaveable { mutableStateOf<String?>(null) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    val picked = rememberSaveable(saver = PickedSaver) { mutableStateListOf<InputRef>() }
    // Sound has no pictures to show in a grid, and names matter most while searching.
    val grid = settings.grid && kind == Kind.VIDEO && query.isBlank()

    LifecycleResumeEffect(kind) { access = mediaAccess(ctx, kind); reload++; onPauseOrDispose { } }
    LaunchedEffect(kind, access, reload) { if (access != MediaAccess.NONE) items = graph.library.load(kind) }

    fun finish(uris: List<Uri>) {
        if (uris.isEmpty()) return
        scope.launch {
            uris.forEach { runCatching { ctx.contentResolver.takePersistableUriPermission(it, Intent.FLAG_GRANT_READ_URI_PERMISSION) } }
            onDone(uris.map { graph.library.describe(it) })
        }
    }
    var askedAt by remember { mutableLongStateOf(0L) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        access = mediaAccess(ctx, kind); reload++
        // Refused for good on an earlier visit: Android answers at once without showing anything, so the tap would seem to do nothing.
        if (access == MediaAccess.NONE && SystemClock.elapsedRealtime() - askedAt < 500) openAppSettings(ctx)
    }
    val browseMany = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { finish(it) }
    val browseOne = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { finish(listOfNotNull(it)) }
    val photosMany = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { finish(it) }
    val photosOne = rememberLauncherForActivityResult(PickVisualMedia()) { finish(listOfNotNull(it)) }
    // Many video types (.vob, .mts, .flv, .dav) are unknown to Android, so the file browser shows everything.
    fun browse() { if (multi) browseMany.launch(arrayOf("*/*")) else browseOne.launch(arrayOf("*/*")) }
    fun photos() { val r = PickVisualMediaRequest(PickVisualMedia.VideoOnly); if (multi) photosMany.launch(r) else photosOne.launch(r) }
    fun toggle(i: LibraryItem) {
        val ref = i.toRef()
        if (!multi) onDone(listOf(ref)) else if (!picked.removeAll { it.uri == ref.uri }) picked.add(ref)
    }

    BackHandler(searching || folder != null || picked.isNotEmpty()) { when { searching -> { searching = false; query = "" }; folder != null -> folder = null; else -> picked.clear() } }

    val shown = remember(items, query, folder, settings.sort, settings.sortAscending) {
        val base = items.orEmpty().filter { (folder == null || it.folderId == folder) && (query.isBlank() || it.name.contains(query, true)) }
        val by: Comparator<LibraryItem> = when (settings.sort) {
            LibrarySort.DATE -> compareBy { it.dateMs }
            LibrarySort.NAME -> compareBy(String.CASE_INSENSITIVE_ORDER) { it.name }
            LibrarySort.SIZE -> compareBy { it.size }
            LibrarySort.DURATION -> compareBy { it.durationMs }
        }
        base.sortedWith(if (settings.sortAscending) by else by.reversed())
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            if (searching) SearchBar(query, { query = it }) { searching = false; query = "" }
            else ScreenBar(tool?.let { stringResource(it.info.title) } ?: stringResource(R.string.tool_info), onBack) {
                if (access != MediaAccess.NONE) {
                    GlyphButton(R.drawable.ic_search, stringResource(R.string.search)) { searching = true }
                    SortMenu()
                    if (picked.isNotEmpty()) GlyphButton(R.drawable.ic_check_circle, stringResource(R.string.select_all)) { val have = picked.map { it.uri }.toSet(); picked.addAll(shown.map { it.toRef() }.filter { it.uri !in have }) }
                    else if (kind == Kind.VIDEO) GlyphButton(if (settings.grid) R.drawable.ic_view_list else R.drawable.ic_grid_view, stringResource(R.string.change_view)) { graph.settings.update { it.copy(grid = !it.grid) } }
                }
            }
        },
        bottomBar = {
            // Above the keyboard, or files found by searching could be ticked but not used.
            if (picked.isNotEmpty()) Surface(Modifier.imePadding(), color = MaterialTheme.colorScheme.surfaceContainer) {
                Row(Modifier.fillMaxWidth().sideInsets().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    GlyphButton(R.drawable.ic_close, stringResource(R.string.clear_selection)) { picked.clear() }
                    Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                        Text(pluralStringResource(R.plurals.files_selected, picked.size, picked.size), style = MaterialTheme.typography.titleSmall)
                        Text(formatBytes(picked.sumOf { it.size }).isolated(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Button({ onDone(picked.toList()) }, enabled = tool?.multiInput != true || append || picked.size >= 2) { Text(stringResource(R.string.next)) }
                }
            }
        },
    ) { pad ->
        Column(Modifier.padding(top = pad.calculateTopPadding()).sideInsets().fillMaxSize().imePadding()) {
            if (both) Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(kind == Kind.VIDEO, { if (kind != Kind.VIDEO) { kind = Kind.VIDEO; items = null; folder = null } }, { Text(stringResource(R.string.videos)) })
                FilterChip(kind == Kind.AUDIO, { if (kind != Kind.AUDIO) { kind = Kind.AUDIO; items = null; folder = null } }, { Text(stringResource(R.string.audio)) })
            }
            if (access == MediaAccess.NONE) {
                NoAccess(kind, { askedAt = SystemClock.elapsedRealtime(); ask.launch(mediaPermissions(kind)) }, ::browse, if (kind == Kind.VIDEO) ::photos else null)
                return@Column
            }
            val tabs: @Composable () -> Unit = {
                listOf(R.string.recent_files, R.string.folders, R.string.browse).forEachIndexed { i, t ->
                    Tab(page == i && i < 2, { if (i == 2) browse() else { page = i; folder = null } }, text = { Text(stringResource(t), maxLines = 1, overflow = TextOverflow.Ellipsis) })
                }
            }
            if (largeText()) SecondaryScrollableTabRow(page, containerColor = MaterialTheme.colorScheme.surface, edgePadding = 0.dp, tabs = tabs)
            else SecondaryTabRow(page, containerColor = MaterialTheme.colorScheme.surface, tabs = tabs)
            // Part of the list, so it scrolls away instead of taking room from the files.
            val note: (@Composable () -> Unit)? = if (access != MediaAccess.PARTIAL) null else ({ Note(stringResource(R.string.partial_access), Modifier.padding(bottom = 6.dp), action = stringResource(R.string.choose_more)) { ask.launch(mediaPermissions(kind)) } })
            val all = items
            // The column already ends above the keyboard, and so does the bar.
            val bottom = (pad.calculateBottomPadding() - WindowInsets.ime.asPaddingValues().calculateBottomPadding()).coerceAtLeast(0.dp) + 16.dp
            when {
                all == null -> LoadingGrid(grid)
                all.isEmpty() && note != null -> Column(Modifier.padding(12.dp)) { note(); FilledTonalButton(::browse) { Text(stringResource(R.string.browse_files)) } }
                all.isEmpty() -> EmptyState(R.drawable.ic_folder_open, stringResource(R.string.nothing_found), stringResource(R.string.nothing_found_text)) { FilledTonalButton(::browse) { Text(stringResource(R.string.browse_files)) } }
                page == 1 && folder == null && query.isBlank() -> FolderGrid(all, bottom, note) { folder = it }
                shown.isEmpty() -> EmptyState(R.drawable.ic_search, stringResource(R.string.no_match), stringResource(R.string.no_match_text))
                else -> LazyVerticalGrid(
                    cells(grid), Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 12.dp, bottom = bottom), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (note != null) item(key = "note", span = { GridItemSpan(maxLineSpan) }) { note() }
                    if (folder != null) item(key = "folder", span = { GridItemSpan(maxLineSpan) }) {
                        Row(Modifier.clip(MaterialTheme.shapes.small).clickable(role = Role.Button) { folder = null }.heightIn(min = 48.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Glyph(R.drawable.ic_arrow_back, size = 20.dp, label = stringResource(R.string.back)); Text(shown.firstOrNull()?.folder.orEmpty().isolated(), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    items(shown, key = { it.uri.toString() }) { i ->
                        val key = i.uri.toString()
                        val n = picked.indexOfFirst { it.uri == key }
                        val desc = listOf(i.name, facts(i)).joinToString(", ")
                        val mod = Modifier.clip(MaterialTheme.shapes.medium).combinedClickable(role = Role.Button, onLongClick = if (multi) ({ if (n < 0) picked.add(i.toRef()) }) else null) { toggle(i) }
                            .semantics { contentDescription = desc; if (multi) selected = n >= 0 }
                        if (grid) GridCell(i, n, mod) else ListCell(i, n, mod)
                    }
                }
            }
        }
    }
}

private val PickedSaver = listSaver<SnapshotStateList<InputRef>, String>(
    save = { l -> l.map { AppJson.encodeToString(InputRef.serializer(), it) } },
    restore = { l -> l.map { AppJson.decodeFromString(InputRef.serializer(), it) }.toMutableStateList() },
)

/** Pictures get larger on large screens and with large text; rows only split when two fit side by side. */
@Composable
private fun cells(grid: Boolean): GridCells {
    val text = LocalDensity.current.fontScale.coerceIn(1f, 1.35f)
    return GridCells.Adaptive(if (!grid) 320.dp else (if (LocalWindowInfo.current.containerDpSize.width >= 600.dp) 140.dp else 104.dp) * text)
}

private fun facts(i: LibraryItem) = listOfNotNull(i.durationMs.takeIf { it > 0 }?.let(::formatDuration), formatBytes(i.size), if (i.height > 0) formatSize(i.width, i.height) else i.artist.ifEmpty { null }).joinToString("  ·  ") { it.isolated() }

@Composable
private fun GridCell(i: LibraryItem, n: Int, modifier: Modifier) = Box(modifier.aspectRatio(1f)) {
    val c = MaterialTheme.colorScheme
    Thumb(i.toRef(), Modifier.fillMaxSize(), 120.dp)
    if (n >= 0) Box(Modifier.fillMaxSize().background(c.primary.copy(alpha = 0.32f)).border(3.dp, c.primary, MaterialTheme.shapes.medium))
    Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(5.dp), Arrangement.SpaceBetween) {
        if (!largeText()) Pill(formatBytes(i.size).isolated())
        if (i.durationMs > 0) Pill(formatDuration(i.durationMs))
    }
    if (n >= 0) Count(n, Modifier.align(Alignment.TopEnd).padding(6.dp))
}

@Composable
private fun Pill(text: String) = Text(text, Modifier.clip(MaterialTheme.shapes.extraSmall).background(Color.Black.copy(alpha = 0.62f)).padding(horizontal = 5.dp, vertical = 1.dp), style = MaterialTheme.typography.labelSmall, color = Color.White, maxLines = 1)

/** Shows the order of selection, which is also the order used when joining. */
@Composable
private fun Count(n: Int, modifier: Modifier) = Box(modifier.defaultMinSize(24.dp, 24.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary).padding(horizontal = 6.dp), Alignment.Center) {
    Text(com.riyadm.codeclyra.ui.components.localized("%d", n + 1), maxLines = 1, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onPrimary)
}

@Composable
private fun ListCell(i: LibraryItem, n: Int, modifier: Modifier) = Row(
    modifier.background(if (n >= 0) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent).fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
) {
    Thumb(i.toRef(), Modifier.size(56.dp).clip(MaterialTheme.shapes.small))
    Column(Modifier.weight(1f)) {
        Text(i.name.isolated(), style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(facts(i), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = if (largeText()) 2 else 1, overflow = TextOverflow.Ellipsis)
    }
    if (n >= 0) Count(n, Modifier)
}

@Composable
private fun FolderGrid(all: List<LibraryItem>, bottom: androidx.compose.ui.unit.Dp, note: (@Composable () -> Unit)?, onOpen: (String) -> Unit) {
    val folders = remember(all) { all.groupBy { it.folderId }.map { (id, l) -> com.riyadm.codeclyra.data.LibraryFolder(id, l[0].folder, l.size, l[0]) }.sortedBy { it.name.lowercase() } }
    LazyVerticalGrid(GridCells.Adaptive(320.dp), contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 12.dp, bottom = bottom)) {
        if (note != null) item(key = "note", span = { GridItemSpan(maxLineSpan) }) { note() }
        items(folders, key = { it.id }) { f ->
            Row(Modifier.clip(MaterialTheme.shapes.medium).clickable(role = Role.Button) { onOpen(f.id) }.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Thumb(f.cover.toRef(), Modifier.size(56.dp).clip(MaterialTheme.shapes.small))
                Column { Text(f.name.isolated(), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis); Text(pluralStringResource(R.plurals.files, f.count, f.count), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
    }
}

@Composable
private fun LoadingGrid(grid: Boolean) = LazyVerticalGrid(cells(grid), contentPadding = PaddingValues(12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp), userScrollEnabled = false) {
    items(24) { Box(Modifier.then(if (grid) Modifier.aspectRatio(1f) else Modifier.fillMaxWidth().heightIn(min = 72.dp)).clip(MaterialTheme.shapes.medium).background(MaterialTheme.colorScheme.surfaceContainer)) }
}

private fun openAppSettings(c: Context) = c.startActivity(Intent(SystemSettings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${c.packageName}".toUri()))

@Composable
private fun NoAccess(kind: Kind, onAsk: () -> Unit, onBrowse: () -> Unit, onPhotos: (() -> Unit)?) {
    val ctx = LocalContext.current
    var asked by rememberSaveable(kind) { mutableStateOf(false) }
    val activity = LocalActivity.current
    // After two refusals Android stops showing the dialog, so the button goes to the app's settings instead.
    var refused by remember(kind) { mutableStateOf(false) }
    LifecycleResumeEffect(kind) { refused = asked && activity?.shouldShowRequestPermissionRationale(mediaPermissions(kind)[0]) != true; onPauseOrDispose { } }
    EmptyState(
        if (kind == Kind.VIDEO) R.drawable.ic_video_library else R.drawable.ic_library_music,
        stringResource(if (kind == Kind.VIDEO) R.string.access_title_video else R.string.access_title_audio), stringResource(R.string.access_text),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({
                if (refused) openAppSettings(ctx) else { asked = true; onAsk() }
            }) { Text(stringResource(if (refused) R.string.open_settings else R.string.allow_access)) }
            if (onPhotos != null) FilledTonalButton(onPhotos) { Text(stringResource(R.string.system_picker)) }
            FilledTonalButton(onBrowse) { Text(stringResource(R.string.browse_files)) }
        }
    }
}

/** Takes the place of the title bar at the same height, so the list below does not jump. */
@Composable
fun SearchBar(query: String, onQuery: (String) -> Unit, onClose: () -> Unit) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val hint = stringResource(R.string.search_hint)
    val c = MaterialTheme.colorScheme
    var shown by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) { if (!shown) { focus.requestFocus(); shown = true } }
    Row(Modifier.fillMaxWidth().background(c.surface).statusBarsPadding().sideInsets().heightIn(min = 64.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        GlyphButton(R.drawable.ic_arrow_back, stringResource(R.string.back), onClick = onClose)
        BasicTextField(
            query, onQuery, Modifier.weight(1f).focusRequester(focus).semantics { contentDescription = hint }, singleLine = true, textStyle = MaterialTheme.typography.bodyLarge.copy(color = c.onSurface), cursorBrush = SolidColor(c.primary),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions { keyboard?.hide() },
        ) { field -> Box(Modifier.heightIn(min = 48.dp).padding(horizontal = 8.dp), Alignment.CenterStart) { if (query.isEmpty()) Text(hint, style = MaterialTheme.typography.bodyLarge, color = c.onSurfaceVariant); field() } }
        if (query.isNotEmpty()) GlyphButton(R.drawable.ic_close, stringResource(R.string.clear)) { onQuery("") }
    }
}

@Composable
fun SortMenu() {
    val graph = LocalGraph.current
    val s by graph.settings.state.collectAsStateWithLifecycle()
    var open by remember { mutableStateOf(false) }
    Box {
        GlyphButton(R.drawable.ic_sort, stringResource(R.string.sort)) { open = true }
        DropdownMenu(open, { open = false }) {
            listOf(LibrarySort.DATE to R.string.sort_date, LibrarySort.NAME to R.string.sort_name, LibrarySort.SIZE to R.string.sort_size, LibrarySort.DURATION to R.string.sort_duration).forEach { (k, t) ->
                DropdownMenuItem({ Text(stringResource(t)) }, {
                    // Choosing the current order again flips its direction.
                    graph.settings.update { if (it.sort == k) it.copy(sortAscending = !it.sortAscending) else it.copy(sort = k, sortAscending = k == LibrarySort.NAME) }; open = false
                }, trailingIcon = { if (s.sort == k) Glyph(if (s.sortAscending) R.drawable.ic_arrow_upward else R.drawable.ic_arrow_downward, size = 18.dp, label = stringResource(if (s.sortAscending) R.string.sort_ascending else R.string.sort_descending)) })
            }
        }
    }
}

/** Every tool that can work with files like these, the most common ones first. */
fun toolsFor(kind: Kind, count: Int): List<Tool> = when {
    kind == Kind.VIDEO -> listOf(Tool.COMPRESS, Tool.CONVERT, Tool.TRIM_VIDEO, Tool.MERGE_VIDEO, Tool.EXTRACT_AUDIO, Tool.CROP, Tool.SPLIT, Tool.SPEED, Tool.REPLACE_AUDIO, Tool.SUBTITLES, Tool.WATERMARK, Tool.STABILIZE, Tool.GIF, Tool.FRAMES)
    else -> listOf(Tool.CONVERT_AUDIO, Tool.TRIM_AUDIO, Tool.MERGE_AUDIO, Tool.CLEAN_AUDIO)
}.plus(listOf(Tool.TAGS, Tool.REPAIR)).filter { if (count > 1) it.multiInput || it.info.batch else !it.multiInput }

/** Files that arrived from another app: ask what to do with them. */
@Composable
fun SharedFilesSheet(uris: List<String>, onClose: () -> Unit, onPick: (Tool?, List<InputRef>) -> Unit) {
    val lib = LocalGraph.current.library
    var files by remember { mutableStateOf<List<InputRef>?>(null) }
    LaunchedEffect(uris) { files = uris.map { lib.describe(it.toUri()) } }
    val f = files ?: return
    val tools = toolsFor(if (f.any { it.kind == Kind.VIDEO }) Kind.VIDEO else Kind.AUDIO, f.size)
    Sheet(if (f.size == 1) f[0].name.isolated() else pluralStringResource(R.plurals.files, f.size, f.size), onClose) {
        ToolSheetCells(tools, { onPick(null, f) }.takeIf { f.size == 1 }) { onPick(it, f) }
    }
}

@Composable
fun ToolSheetCells(tools: List<Tool>, onInfo: (() -> Unit)?, onTool: (Tool) -> Unit) =
    ToolCells(tools.map { t -> Triple(t.info.title, t.info.icon) { onTool(t) } } + listOfNotNull(onInfo?.let { Triple(R.string.tool_info, R.drawable.ic_info, it) }), if (largeText()) 1 else 2, Modifier.padding(horizontal = 8.dp))

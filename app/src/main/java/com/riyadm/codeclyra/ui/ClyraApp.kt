package com.riyadm.codeclyra.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.NavDisplay
import com.riyadm.codeclyra.Entry
import com.riyadm.codeclyra.Graph
import com.riyadm.codeclyra.MainActivity
import com.riyadm.codeclyra.R
import com.riyadm.codeclyra.data.JobState
import com.riyadm.codeclyra.media.InputRef
import com.riyadm.codeclyra.media.Tool
import com.riyadm.codeclyra.ui.components.Glyph
import com.riyadm.codeclyra.ui.components.sideInsets
import com.riyadm.codeclyra.ui.screens.AboutScreen
import com.riyadm.codeclyra.ui.screens.EditorScreen
import com.riyadm.codeclyra.ui.screens.HelpScreen
import com.riyadm.codeclyra.ui.screens.HomeScreen
import com.riyadm.codeclyra.ui.screens.InfoScreen
import com.riyadm.codeclyra.ui.screens.LibraryScreen
import com.riyadm.codeclyra.ui.screens.LicencesScreen
import com.riyadm.codeclyra.ui.screens.PickerScreen
import com.riyadm.codeclyra.ui.screens.ProfilesScreen
import com.riyadm.codeclyra.ui.screens.QueueScreen
import com.riyadm.codeclyra.ui.screens.ResultScreen
import com.riyadm.codeclyra.ui.screens.SettingsScreen
import com.riyadm.codeclyra.ui.screens.SharedFilesSheet
import kotlinx.serialization.Serializable

val LocalGraph = staticCompositionLocalOf<Graph> { error("no graph") }

@Serializable sealed interface Route : NavKey {
    @Serializable data object Home : Route
    @Serializable data class Picker(val tool: Tool?, val append: Boolean = false) : Route
    @Serializable data object Editor : Route
    @Serializable data class Result(val jobId: String) : Route
    @Serializable data class Info(val file: InputRef) : Route
    @Serializable data object Settings : Route
    @Serializable data object Profiles : Route
    @Serializable data object Help : Route
    @Serializable data object Licences : Route
    @Serializable data object About : Route
}

enum class Tab { TOOLS, QUEUE, LIBRARY }

@Composable
fun ClyraApp(graph: Graph, entry: Entry?, onEntryUsed: () -> Unit) = CompositionLocalProvider(LocalGraph provides graph) {
    val stack = rememberNavBackStack(Route.Home)
    val editor: EditorViewModel = viewModel()
    var tab by rememberSaveable { mutableStateOf(Tab.TOOLS) }
    var shared by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    val ctx = LocalContext.current
    val notify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}

    fun go(r: Route) { if (stack.lastOrNull() != r) stack.add(r) }
    fun back() { if (stack.size > 1) stack.removeLastOrNull() }
    fun home(t: Tab) { tab = t; while (stack.size > 1) stack.removeLastOrNull() }

    LaunchedEffect(entry) {
        when (entry) {
            null -> return@LaunchedEffect
            is Entry.Tab -> { shared = emptyList(); home(when (entry.name) { MainActivity.TAB_LIBRARY -> Tab.LIBRARY; MainActivity.TAB_TOOLS -> Tab.TOOLS; else -> Tab.QUEUE }) }
            is Entry.Start -> { shared = emptyList(); home(Tab.TOOLS); go(Route.Picker(entry.tool)) }
            is Entry.Files -> { home(Tab.TOOLS); shared = entry.uris.map { it.toString() } }
        }
        onEntryUsed()
    }

    // New screens arrive from the side reading continues to, so the direction flips with the language.
    val side = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -6 else 6
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        NavDisplay(
            backStack = stack,
            onBack = { back() },
            transitionSpec = { (slideInHorizontally(tween(260)) { it / side } + fadeIn(tween(200))) togetherWith fadeOut(tween(120)) },
            popTransitionSpec = { fadeIn(tween(200)) togetherWith (slideOutHorizontally(tween(220)) { it / side } + fadeOut(tween(160))) },
            predictivePopTransitionSpec = { fadeIn(tween(200)) togetherWith (slideOutHorizontally(tween(220)) { it / side } + fadeOut(tween(160))) },
            entryProvider = entryProvider {
                entry<Route.Home> {
                    HomeShell(tab, { tab = it }) { t ->
                        when (t) {
                            Tab.TOOLS -> HomeScreen({ go(Route.Picker(it)) }, { go(Route.Picker(null)) }, { go(Route.Settings) }, { tab = Tab.QUEUE }, { go(Route.Result(it)) })
                            Tab.QUEUE -> QueueScreen({ go(Route.Result(it)) }, { tab = Tab.TOOLS }, { job -> editor.open(job.spec); go(Route.Editor) })
                            Tab.LIBRARY -> LibraryScreen({ go(Route.Result(it)) }, { tab = Tab.TOOLS })
                        }
                    }
                }
                entry<Route.Picker> { r ->
                    PickerScreen(r.tool, r.append, ::back) { files ->
                        back()
                        when {
                            r.append -> editor.append(files)
                            r.tool == null -> go(Route.Info(files.first()))
                            else -> { editor.begin(r.tool, files); go(Route.Editor) }
                        }
                    }
                }
                entry<Route.Editor> {
                    EditorScreen(editor, ::back, { t -> go(Route.Picker(t, append = true)) }, { go(Route.Info(it)) }, { go(Route.Profiles) }) { ids ->
                        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) notify.launch(Manifest.permission.POST_NOTIFICATIONS)
                        if (ids.isNotEmpty()) home(Tab.QUEUE)
                    }
                }
                entry<Route.Result> { r ->
                    ResultScreen(r.jobId, ::back, { go(Route.Info(it)) }) { tool, file -> editor.begin(tool, listOf(file)); go(Route.Editor) }
                }
                entry<Route.Info> { r -> InfoScreen(r.file, ::back) }
                entry<Route.Settings> { SettingsScreen(::back, { go(Route.Profiles) }, { go(Route.Help) }, { go(Route.About) }) }
                entry<Route.Profiles> { ProfilesScreen(::back) }
                entry<Route.Help> { HelpScreen(::back) }
                entry<Route.Licences> { LicencesScreen(::back) }
                entry<Route.About> { AboutScreen(::back, { go(Route.Help) }) { go(Route.Licences) } }
            },
        )
        if (shared.isNotEmpty()) SharedFilesSheet(shared, { shared = emptyList() }) { tool, files ->
            shared = emptyList()
            if (tool == null) go(Route.Info(files.first())) else { editor.begin(tool, files); go(Route.Editor) }
        }
    }
}

@Composable
private fun HomeShell(tab: Tab, onTab: (Tab) -> Unit, content: @Composable (Tab) -> Unit) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val graph = LocalGraph.current
    val jobs by graph.store.jobs.collectAsStateWithLifecycle()
    val active = jobs.count { it.state.isActive }
    val wide = maxWidth >= 600.dp
    val items = listOf(
        Triple(Tab.TOOLS, R.string.tab_tools, R.drawable.ic_home),
        Triple(Tab.QUEUE, R.string.tab_queue, R.drawable.ic_stacks),
        Triple(Tab.LIBRARY, R.string.tab_library, R.drawable.ic_folder),
    )
    val icon: @Composable (Tab, Int) -> Unit = { t, i -> BadgedBox({ if (t == Tab.QUEUE && active > 0) Badge(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary) { Text("$active") } }) { Glyph(i) } }
    // Each tab keeps its scroll position and filters while another one is open.
    val kept = rememberSaveableStateHolder()
    val page: @Composable () -> Unit = {
        AnimatedContent(tab, transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(90)) }, label = "tab") { t -> kept.SaveableStateProvider(t.name) { content(t) } }
    }
    BackHandler(tab != Tab.TOOLS) { onTab(Tab.TOOLS) }
    if (wide) Row(Modifier.fillMaxSize()) {
        NavigationRail(containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp, Alignment.CenterVertically)) {
                items.forEach { (t, label, i) -> NavigationRailItem(tab == t, { onTab(t) }, { icon(t, i) }, label = { Text(stringResource(label), maxLines = 1) }) }
            }
        }
        // The rail already keeps clear of a cutout on its side, so the page beside it must not do so again.
        Box(Modifier.weight(1f).consumeWindowInsets(WindowInsets.safeDrawing.only(WindowInsetsSides.Start)).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.End))) { page() }
    } else Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        contentWindowInsets = WindowInsets(0),
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                items.forEach { (t, label, i) -> NavigationBarItem(tab == t, { onTab(t) }, { icon(t, i) }, label = { Text(stringResource(label), maxLines = 1, overflow = TextOverflow.Ellipsis) }) }
            }
        },
    ) { pad -> Box(Modifier.padding(pad).consumeWindowInsets(pad).sideInsets()) { page() } }
}

val JobState.labelRes: Int
    get() = when (this) {
        JobState.QUEUED -> R.string.state_queued
        JobState.RUNNING -> R.string.state_running
        JobState.PAUSED -> R.string.state_paused
        JobState.DONE -> R.string.state_done
        JobState.KEPT_ORIGINAL -> R.string.state_kept
        JobState.FAILED -> R.string.state_failed
        JobState.CANCELLED -> R.string.state_cancelled
    }

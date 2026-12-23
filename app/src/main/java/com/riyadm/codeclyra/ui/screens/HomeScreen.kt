package com.riyadm.codeclyra.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.riyadm.codeclyra.R
import com.riyadm.codeclyra.data.JobState
import com.riyadm.codeclyra.media.InputRef
import com.riyadm.codeclyra.media.Tool
import com.riyadm.codeclyra.ui.LocalGraph
import com.riyadm.codeclyra.ui.components.Glyph
import com.riyadm.codeclyra.ui.components.GlyphButton
import com.riyadm.codeclyra.ui.components.Thumb
import com.riyadm.codeclyra.ui.components.isolated
import com.riyadm.codeclyra.ui.components.largeText
import com.riyadm.codeclyra.ui.formatEta
import com.riyadm.codeclyra.ui.info
import com.riyadm.codeclyra.ui.savedPercent

private val VIDEO_TOOLS = listOf(Tool.TRIM_VIDEO, Tool.MERGE_VIDEO, Tool.CROP, Tool.SPLIT, Tool.SPEED, Tool.REPLACE_AUDIO, Tool.SUBTITLES, Tool.WATERMARK, Tool.STABILIZE, Tool.GIF, Tool.FRAMES)
private val AUDIO_TOOLS = listOf(Tool.EXTRACT_AUDIO, Tool.CONVERT_AUDIO, Tool.TRIM_AUDIO, Tool.MERGE_AUDIO, Tool.CLEAN_AUDIO)
private val FILE_TOOLS = listOf(Tool.TAGS, Tool.REPAIR, Tool.COMMAND)

@Composable
fun HomeScreen(onTool: (Tool) -> Unit, onInfo: () -> Unit, onSettings: () -> Unit, onQueue: () -> Unit, onResult: (String) -> Unit) = BoxWithConstraints(Modifier.fillMaxSize()) {
    // Larger text needs wider columns, so it counts as a narrower screen.
    val room = maxWidth / LocalDensity.current.fontScale.coerceIn(1f, 2f)
    val columns = when { room >= 900.dp -> 4; room >= 640.dp -> 3; room >= 300.dp -> 2; else -> 1 }
    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).navigationBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = 1100.dp).fillMaxWidth().padding(horizontal = 16.dp)) {
            Row(Modifier.fillMaxWidth().heightIn(min = 64.dp), verticalAlignment = Alignment.CenterVertically) {
                Glyph(R.drawable.ic_mark, size = 30.dp, tint = MaterialTheme.colorScheme.primary)
                Text(stringResource(R.string.app_name), Modifier.padding(start = 8.dp).weight(1f).semantics { heading() }, style = MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                GlyphButton(R.drawable.ic_settings, stringResource(R.string.settings), onClick = onSettings)
            }
            UpdateNote()
            NowRunning(onQueue)
            MainActions(onTool)
            Recent(onResult)
            ToolGroup(stringResource(R.string.group_video), VIDEO_TOOLS, columns, onTool)
            ToolGroup(stringResource(R.string.group_audio), AUDIO_TOOLS, columns, onTool)
            ToolGroup(stringResource(R.string.group_files), FILE_TOOLS, columns, onTool, extra = Triple(R.string.tool_info, R.drawable.ic_info, onInfo))
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** The two jobs most people come for. Compress is larger because it is the one that shows the size strip. */
@Composable
private fun MainActions(onTool: (Tool) -> Unit) = BoxWithConstraints(Modifier.padding(top = 4.dp)) {
    val c = MaterialTheme.colorScheme
    // The names differ a lot in length between languages, so they decide how the width is shared.
    val measure = rememberTextMeasurer()
    val title = MaterialTheme.typography.titleLarge
    val (compress, convert) = listOf(Tool.COMPRESS, Tool.CONVERT).map { t -> with(LocalDensity.current) { measure.measure(stringResource(t.info.title), title, softWrap = false).size.width.toDp() } + 34.dp }
    val room = maxWidth - 10.dp
    val stacked = compress + convert > room || largeText()
    val second = if (stacked) 0.dp else (room / 2.45f).coerceIn(convert, room - compress)
    val strings: @Composable () -> Unit = {
        // The lyre strings from the logo, doing what the button does.
        Row(Modifier.height(28.dp), horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.Bottom) {
            listOf(1f, 0.72f, 0.5f, 0.34f, 0.24f).forEach { Box(Modifier.width(5.dp).fillMaxHeight(it).clip(RoundedCornerShape(3.dp)).background(c.onPrimary)) }
        }
    }
    val swap: @Composable () -> Unit = { Glyph(R.drawable.ic_swap_horiz, size = 28.dp) }
    if (stacked) Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Action(Tool.COMPRESS, Modifier.fillMaxWidth(), c.primary, c.onPrimary, onTool, strings)
        Action(Tool.CONVERT, Modifier.fillMaxWidth(), c.secondaryContainer, c.onSecondaryContainer, onTool, swap)
    } else Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Action(Tool.COMPRESS, Modifier.weight(1f).fillMaxHeight().heightIn(min = 136.dp), c.primary, c.onPrimary, onTool, strings)
        Action(Tool.CONVERT, Modifier.width(second).fillMaxHeight().heightIn(min = 136.dp), c.secondaryContainer, c.onSecondaryContainer, onTool, swap)
    }
}

@Composable
private fun Action(tool: Tool, modifier: Modifier, color: Color, on: Color, onTool: (Tool) -> Unit, mark: @Composable () -> Unit) =
    Surface({ onTool(tool) }, modifier, shape = RoundedCornerShape(20.dp), color = color, contentColor = on) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.SpaceBetween) {
            mark()
            Column(Modifier.padding(top = 16.dp)) {
                Text(stringResource(tool.info.title), style = MaterialTheme.typography.titleLarge)
                Text(stringResource(tool.info.hint), style = MaterialTheme.typography.bodySmall.copy(hyphens = Hyphens.Auto), color = on)
            }
        }
    }

@Composable
private fun NowRunning(onQueue: () -> Unit) {
    val graph = LocalGraph.current
    val p by graph.queue.progress.collectAsStateWithLifecycle()
    val jobs by graph.store.jobs.collectAsStateWithLifecycle()
    val now = p ?: return
    val job = jobs.firstOrNull { it.id == now.first } ?: return
    val ctx = LocalContext.current
    Surface(onQueue, Modifier.fillMaxWidth().padding(bottom = 12.dp), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(job.title.isolated(), Modifier.weight(1f).padding(end = 12.dp), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(when { job.state == JobState.PAUSED -> stringResource(R.string.state_paused); now.second.etaMs > 0 -> stringResource(R.string.time_left, formatEta(ctx, now.second.etaMs)); else -> "${(now.second.fraction * 100).toInt()}%" },
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            LinearProgressIndicator({ now.second.fraction }, Modifier.fillMaxWidth(), trackColor = MaterialTheme.colorScheme.surfaceContainerHighest, drawStopIndicator = {})
        }
    }
}

@Composable
private fun Recent(onResult: (String) -> Unit) {
    val jobs by LocalGraph.current.store.jobs.collectAsStateWithLifecycle()
    val done = remember(jobs) { jobs.filter { it.state == JobState.DONE && it.outputs.isNotEmpty() }.sortedByDescending { it.finishedAt }.take(8) }
    if (done.isEmpty()) return
    Heading(stringResource(R.string.recent))
    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(horizontal = 16.dp), modifier = Modifier.layout { m, c ->
        // The strip runs to the edges of the screen, so cards slide out of view instead of being cut off at the margin.
        val extra = 32.dp.roundToPx()
        val p = m.measure(c.copy(maxWidth = c.maxWidth + extra, minWidth = 0))
        layout(p.width - extra, p.height) { p.placeRelative(-extra / 2, 0) }
    }) {
        items(done, key = { it.id }) { j ->
            val o = j.outputs.first()
            Column(Modifier.width(128.dp).clip(MaterialTheme.shapes.medium).clickable(role = Role.Button) { onResult(j.id) }) {
                Box {
                    Thumb(InputRef(o.uri, o.name, o.size, o.durationMs, o.kind), Modifier.fillMaxWidth().aspectRatio(1.5f).clip(MaterialTheme.shapes.medium), 128.dp)
                    val s = savedPercent(j.inputBytes, j.outputBytes)
                    if (j.spec.tool in setOf(Tool.COMPRESS, Tool.CONVERT) && s > 0) Text("−$s%".isolated(), Modifier.align(Alignment.BottomStart).padding(6.dp).clip(RoundedCornerShape(6.dp)).background(MaterialTheme.colorScheme.primaryContainer).padding(horizontal = 6.dp, vertical = 2.dp),
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
                }
                Text(o.name.isolated(), Modifier.padding(vertical = 6.dp, horizontal = 2.dp), style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun Heading(text: String) = Text(text, Modifier.padding(top = 24.dp, bottom = 10.dp).semantics { heading() }, style = MaterialTheme.typography.titleMedium)

/** Tools as plain rows in columns: quick to scan, and every label fits in full. */
@Composable
private fun ToolGroup(title: String, tools: List<Tool>, columns: Int, onTool: (Tool) -> Unit, extra: Triple<Int, Int, () -> Unit>? = null) {
    Heading(title)
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        ToolCells(tools.map { t -> Triple(t.info.title, t.info.icon) { onTool(t) } } + listOfNotNull(extra), columns, Modifier.padding(4.dp))
    }
}

/** Title, icon and action of each tool, side by side where there is room. */
@Composable
fun ToolCells(cells: List<Triple<Int, Int, () -> Unit>>, columns: Int, modifier: Modifier = Modifier) = Column(modifier.fillMaxWidth()) {
    cells.chunked(columns).forEach { row ->
        Row(Modifier.fillMaxWidth()) {
            row.forEach { (label, icon, click) ->
                Row(Modifier.weight(1f).clip(MaterialTheme.shapes.medium).clickable(role = Role.Button, onClick = click).heightIn(min = 56.dp).padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Glyph(icon, size = 22.dp, tint = MaterialTheme.colorScheme.primary)
                    Text(stringResource(label), style = MaterialTheme.typography.bodyMedium.copy(hyphens = Hyphens.Auto), maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
            }
            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

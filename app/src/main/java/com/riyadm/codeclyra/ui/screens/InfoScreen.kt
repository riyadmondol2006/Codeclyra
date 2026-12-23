package com.riyadm.codeclyra.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.getSystemService
import com.riyadm.codeclyra.R
import com.riyadm.codeclyra.media.Hdr
import com.riyadm.codeclyra.media.InputRef
import com.riyadm.codeclyra.media.MediaInfo
import com.riyadm.codeclyra.media.StreamInfo
import com.riyadm.codeclyra.media.StreamType
import com.riyadm.codeclyra.media.friendlyRatio
import com.riyadm.codeclyra.ui.LocalGraph
import com.riyadm.codeclyra.ui.components.EmptyState
import com.riyadm.codeclyra.ui.components.GlyphButton
import com.riyadm.codeclyra.ui.components.Group
import com.riyadm.codeclyra.ui.components.ScreenBar
import com.riyadm.codeclyra.ui.components.isolated
import com.riyadm.codeclyra.ui.components.largeText
import com.riyadm.codeclyra.ui.components.sideInsets
import com.riyadm.codeclyra.ui.formatSize
import com.riyadm.codeclyra.ui.formatBitrate
import com.riyadm.codeclyra.ui.formatBytes
import com.riyadm.codeclyra.ui.formatFps
import com.riyadm.codeclyra.ui.formatTimecode
import com.riyadm.codeclyra.ui.toast
import kotlin.math.abs

@Composable
fun InfoScreen(file: InputRef, onBack: () -> Unit) {
    val g = LocalGraph.current
    val ctx = LocalContext.current
    val info by produceState<Result<MediaInfo>?>(null, file.uri) { value = runCatching { g.previews.probe(file) } }
    val i = info?.getOrNull()
    val rows = i?.let { describe(it, file) }.orEmpty()
    Scaffold(Modifier.sideInsets(), containerColor = MaterialTheme.colorScheme.surface, topBar = {
        ScreenBar(stringResource(R.string.tool_info), onBack) {
            if (rows.isNotEmpty()) GlyphButton(R.drawable.ic_content_copy, stringResource(R.string.copy)) {
                ctx.getSystemService<ClipboardManager>()?.setPrimaryClip(ClipData.newPlainText("media info", rows.joinToString("\n\n") { (t, l) -> t + "\n" + l.joinToString("\n") { "${it.first}: ${it.second}" } }))
                if (android.os.Build.VERSION.SDK_INT < 33) toast(ctx, R.string.copied)
            }
        }
    }) { pad ->
        when {
            info == null -> Column(Modifier.fillMaxSize().padding(pad), Arrangement.Center, Alignment.CenterHorizontally) { CircularProgressIndicator() }
            i == null -> EmptyState(R.drawable.ic_error, stringResource(R.string.cannot_open), stringResource(R.string.cannot_open_text), Modifier.padding(pad))
            else -> BoxWithConstraints(Modifier.padding(top = pad.calculateTopPadding()).fillMaxSize()) {
                val wide = maxWidth >= 840.dp && rows.size > 1
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
                    SelectionContainer {
                        if (wide) Row(Modifier.widthIn(max = 1200.dp).padding(16.dp), Arrangement.spacedBy(20.dp)) {
                            // The file itself on one side, its tracks and tags on the other, split where the lengths match best.
                            val half = rows.sumOf { it.second.size + 2 } / 2
                            val cut = rows.indices.minBy { n -> abs(rows.take(n + 1).sumOf { it.second.size + 2 } - half) } + 1
                            listOf(rows.take(cut), rows.drop(cut)).forEach { side -> Column(Modifier.weight(1f), Arrangement.spacedBy(20.dp)) { side.forEach { (t, l) -> Group(t) { Table(l) } } } }
                        } else Column(Modifier.widthIn(max = 640.dp).padding(16.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) { rows.forEach { (t, l) -> Group(t) { Table(l) } } }
                    }
                }
            }
        }
    }
}

@Composable
private fun Table(rows: List<Pair<String, String>>) = Column(Modifier.padding(vertical = 8.dp)) {
    val stacked = largeText()
    rows.forEach { (k, v) ->
        val line = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)
        if (stacked) Column(line) {
            Text(k, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(v.isolated(), style = MaterialTheme.typography.bodyMedium)
        } else Row(line, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(k, Modifier.weight(0.42f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(v.isolated(), Modifier.weight(0.58f), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** Common tags get a readable name; anything else is shown as it is written in the file. */
private val TAG_NAMES = mapOf(
    "title" to R.string.tag_title, "artist" to R.string.tag_artist, "album" to R.string.tag_album, "album_artist" to R.string.tag_album_artist, "genre" to R.string.tag_genre,
    "date" to R.string.sort_date, "year" to R.string.tag_year, "track" to R.string.tag_track, "composer" to R.string.tag_composer, "comment" to R.string.tag_comment, "copyright" to R.string.tag_copyright,
)

@Composable
private fun describe(i: MediaInfo, f: InputRef): List<Pair<String, List<Pair<String, String>>>> {
    val out = mutableListOf<Pair<String, List<Pair<String, String>>>>()
    out += stringResource(R.string.file) to listOfNotNull(
        stringResource(R.string.name) to f.name, stringResource(R.string.size) to formatBytes(i.sizeBytes), stringResource(R.string.container) to i.formatName,
        stringResource(R.string.duration) to formatTimecode(i.durationMs), stringResource(R.string.bitrate) to formatBitrate(i.bitrate), i.chapters.takeIf { it > 0 }?.let { stringResource(R.string.chapters) to "$it" },
    )
    i.streams.filter { it.type != StreamType.DATA && it.type != StreamType.ATTACHMENT && !it.coverArt }.forEach { s ->
        val n = i.streams.filter { it.type == s.type }.indexOf(s) + 1
        val title = stringResource(when (s.type) { StreamType.VIDEO -> R.string.video; StreamType.AUDIO -> R.string.audio; else -> R.string.subtitles }) + if (i.streams.count { it.type == s.type && !it.coverArt } > 1) " $n" else ""
        out += title to stream(s)
    }
    val tags = i.tags.filterKeys { it !in setOf("major_brand", "minor_version", "compatible_brands") }.map { (k, v) -> (TAG_NAMES[k.lowercase()]?.let { stringResource(it) } ?: k) to v }
    if (tags.isNotEmpty()) out += stringResource(R.string.tags) to tags
    return out
}

@Composable
private fun stream(s: StreamInfo): List<Pair<String, String>> = buildList {
    add(stringResource(R.string.codec) to s.codecName)
    if (s.profile.isNotEmpty() && s.profile != "unknown") add(stringResource(R.string.profile) to s.profile)
    if (s.type == StreamType.VIDEO) {
        add(stringResource(R.string.resolution) to listOfNotNull(formatSize(s.displayWidth, s.displayHeight), friendlyRatio(s.displayWidth, s.displayHeight)).joinToString("  ·  "))
        if (s.rotation != 0) add(stringResource(R.string.rotation) to "${s.rotation}°")
        if (s.fps > 0) add(stringResource(R.string.frame_rate) to "${formatFps(s.fps)} fps" + if (s.variableFps) "  ·  ${stringResource(R.string.variable)}" else "")
        add(stringResource(R.string.colour_depth) to "${s.bitDepth} bit")
        if (s.hdr != Hdr.NONE) add(stringResource(R.string.dynamic_range) to s.hdr.label)
        if (s.colorSpace.isNotEmpty() && s.colorSpace != "unknown") add(stringResource(R.string.colour_space) to listOf(s.colorSpace, s.primaries, s.transfer).filter { it.isNotEmpty() && it != "unknown" }.distinct().joinToString(" / "))
        if (s.interlaced) add(stringResource(R.string.scan) to stringResource(R.string.interlaced))
    }
    if (s.type == StreamType.AUDIO) {
        add(stringResource(R.string.sample_rate) to "${s.sampleRate} Hz")
        add(stringResource(R.string.channels) to listOf("${s.channels}", s.channelLayout).filter { it.isNotEmpty() }.joinToString("  ·  "))
    }
    if (s.bitrate > 0) add(stringResource(R.string.bitrate) to formatBitrate(s.bitrate))
    if (s.language.isNotEmpty()) add(stringResource(R.string.language) to s.language)
    if (s.title.isNotEmpty()) add(stringResource(R.string.tag_title) to s.title)
}

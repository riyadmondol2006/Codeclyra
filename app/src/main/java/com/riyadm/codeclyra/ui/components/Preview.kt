@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.riyadm.codeclyra.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.ui.compose.PlayerSurface
import androidx.media3.ui.compose.SURFACE_TYPE_TEXTURE_VIEW
import com.riyadm.codeclyra.R
import com.riyadm.codeclyra.media.InputRef
import com.riyadm.codeclyra.media.Kind
import com.riyadm.codeclyra.ui.LocalGraph
import com.riyadm.codeclyra.ui.formatDuration
import kotlinx.coroutines.delay

/** Plays a file for previewing. When Android cannot play it, still pictures from ffmpeg take over. */
@Stable
class PreviewState(val player: ExoPlayer, val ref: InputRef) {
    var position by mutableLongStateOf(0L)
    var duration by mutableLongStateOf(ref.durationMs)
    var playing by mutableStateOf(false)
    var failed by mutableStateOf(false)
    var aspect by mutableFloatStateOf(0f)

    /** Playback stays inside this range while set. */
    var range: LongRange? = null

    /**
     * Opens the file. A decoder that starts before there is a place to draw on has to move over to it later, and often
     * loses the first picture on the way: the preview then stays black until something is played.
     */
    fun start() { if (player.playbackState == Player.STATE_IDLE && player.playerError == null) player.prepare() }

    fun toggle() {
        if (failed) return
        if (player.isPlaying) player.pause() else {
            range?.let { if (position !in it || position >= it.last - 50) seek(it.first) }
            if (player.playbackState == Player.STATE_ENDED) player.seekTo(range?.first ?: 0)
            player.play()
        }
    }

    fun seek(ms: Long) {
        position = ms.coerceIn(0, duration.coerceAtLeast(0))
        if (!failed) player.seekTo(position)
    }
}

@Composable
fun rememberPreview(ref: InputRef, durationMs: Long = ref.durationMs): PreviewState {
    val ctx = LocalContext.current
    val state = remember(ref.uri) {
        PreviewState(ExoPlayer.Builder(ctx).build().apply {
            setMediaItem(MediaItem.fromUri(ref.uri)); setSeekParameters(SeekParameters.EXACT)
        }, ref)
    }
    // Where only the sound or the times are needed, no picture will ever be asked for.
    LaunchedEffect(state) { delay(500); state.start() }
    LaunchedEffect(durationMs) { if (state.duration <= 0) state.duration = durationMs }
    DisposableEffect(state) {
        val l = object : Player.Listener {
            override fun onIsPlayingChanged(p: Boolean) { state.playing = p }
            override fun onSurfaceSizeChanged(width: Int, height: Int) { if (width > 0) state.start() }
            override fun onPlayerError(e: PlaybackException) { state.failed = true; state.playing = false }
            override fun onVideoSizeChanged(v: VideoSize) { if (v.height > 0) state.aspect = v.width * v.pixelWidthHeightRatio / v.height }
            override fun onPlaybackStateChanged(s: Int) {
                if (s == Player.STATE_READY) {
                    if (state.player.duration != C.TIME_UNSET) state.duration = state.player.duration
                    // Audio plays but the picture has no decoder on this phone.
                    val t = state.player.currentTracks
                    if (ref.kind == Kind.VIDEO && t.containsType(C.TRACK_TYPE_VIDEO) && !t.isTypeSupported(C.TRACK_TYPE_VIDEO)) state.failed = true
                }
            }
        }
        state.player.addListener(l)
        if (ref.kind != Kind.VIDEO) state.start()
        onDispose { state.player.removeListener(l); state.player.release() }
    }
    LifecycleResumeEffect(state) { onPauseOrDispose { state.player.pause() } }
    LaunchedEffect(state, state.playing) {
        while (state.playing) {
            state.position = state.player.currentPosition
            state.range?.let { if (state.position >= it.last) { state.player.pause(); state.seek(it.first) } }
            delay(33)
        }
    }
    return state
}

/**
 * The picture alone, with whatever the caller wants to draw over it. [content] is laid out exactly over
 * the visible picture, which is what crop handles need.
 */
@Composable
fun Picture(state: PreviewState, aspect: Float, modifier: Modifier = Modifier, rotate: Int = 0, flipH: Boolean = false, flipV: Boolean = false, content: @Composable BoxScope.() -> Unit = {}) = BoxWithConstraints(modifier, Alignment.Center) {
    val a = (if (aspect > 0) aspect else if (state.aspect > 0) state.aspect else 16f / 9)
    val turned = rotate % 180 != 0
    val shown = if (turned) 1 / a else a
    val byWidth = maxWidth / shown <= maxHeight
    val w = if (byWidth) maxWidth else maxHeight * shown
    val h = if (byWidth) maxWidth / shown else maxHeight
    Box(Modifier.size(w, h)) {
        val pic = Modifier.align(Alignment.Center).size(if (turned) h else w, if (turned) w else h).graphicsLayer { rotationZ = rotate.toFloat(); scaleX = if (if (turned) flipV else flipH) -1f else 1f; scaleY = if (if (turned) flipH else flipV) -1f else 1f }
        if (state.failed) {
            val g = LocalGraph.current
            val bmp by produceState<Bitmap?>(null, state.ref.uri, state.position / 200) { delay(120); g.previews.frame(state.ref, state.position, 960)?.let { value = it } }
            bmp?.let { Image(it.asImageBitmap(), null, pic, contentScale = ContentScale.FillBounds) }
        } else PlayerSurface(state.player, pic, SURFACE_TYPE_TEXTURE_VIEW)
        content()
    }
}

/** Picture with play button and position bar. */
@Composable
fun MediaPreview(state: PreviewState, ref: InputRef, modifier: Modifier = Modifier, aspect: Float = 0f, rotate: Int = 0, flipH: Boolean = false, flipV: Boolean = false, controls: Boolean = true, bigButton: Boolean = true, share: Float = 0.42f, overlay: @Composable BoxScope.() -> Unit = {}) {
    val a = (if (aspect > 0) aspect else state.aspect).takeIf { it > 0 } ?: (16f / 9)
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (ref.kind == Kind.VIDEO) BoxWithConstraints(Modifier.fillMaxWidth()) {
            val shown = if (rotate % 180 != 0) 1 / a else a
            // Leaves the first options in view, also for an upright video on a small phone.
            val window = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.let { it.width.toDp() to it.height.toDp() } }
            val h = (maxWidth / shown).coerceIn(160.dp, (window.second * if (window.second > window.first) share else if (controls) 0.55f else 0.36f).coerceIn(160.dp, 380.dp))
            Box(Modifier.fillMaxWidth().height(h).clip(if (bigButton) MaterialTheme.shapes.medium else androidx.compose.ui.graphics.RectangleShape /* The corners of a crop frame have to be within reach. */).background(Color.Black).clickable(remember { MutableInteractionSource() }, null) { state.toggle() }, Alignment.Center) {
                Picture(state, a, Modifier.fillMaxSize(), rotate, flipH, flipV, overlay)
                if (bigButton && !state.playing && !state.failed) Box(Modifier.size(56.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.55f)), Alignment.Center) { Glyph(R.drawable.ic_play_arrow, size = 32.dp, tint = Color.White, label = stringResource(R.string.play)) }
                if (state.failed) Text(stringResource(R.string.preview_unavailable), Modifier.align(Alignment.BottomCenter).padding(8.dp).clip(MaterialTheme.shapes.small).background(Color.Black.copy(alpha = 0.65f)).padding(horizontal = 10.dp, vertical = 4.dp), style = MaterialTheme.typography.labelSmall, color = Color.White)
            }
        }
        if (controls) TransportBar(state, showButton = true)
    }
}

@Composable
fun TransportBar(state: PreviewState, showButton: Boolean) = Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
    if (showButton) GlyphButton(if (state.playing) R.drawable.ic_pause else R.drawable.ic_play_arrow, stringResource(if (state.playing) R.string.pause else R.string.play), enabled = !state.failed) { state.toggle() }
    Text(formatDuration(state.position), style = MaterialTheme.typography.labelMedium)
    val desc = stringResource(R.string.position)
    Slider(state.position.toFloat().coerceIn(0f, state.duration.coerceAtLeast(1).toFloat()), { state.seek(it.toLong()) }, Modifier.weight(1f).semantics { contentDescription = desc }, valueRange = 0f..state.duration.coerceAtLeast(1).toFloat())
    Text(formatDuration(state.duration), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

fun PreviewState.setSpeed(speed: Float, keepPitch: Boolean) { player.playbackParameters = PlaybackParameters(speed.coerceIn(0.25f, 8f), if (keepPitch) 1f else speed.coerceIn(0.25f, 4f)) }
fun PreviewState.setVolume(percent: Int) { player.volume = (percent / 100f).coerceIn(0f, 1f) }

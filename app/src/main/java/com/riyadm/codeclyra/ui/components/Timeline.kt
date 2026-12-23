package com.riyadm.codeclyra.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.riyadm.codeclyra.R
import com.riyadm.codeclyra.media.CropRect
import com.riyadm.codeclyra.media.InputRef
import com.riyadm.codeclyra.media.Kind
import com.riyadm.codeclyra.media.Segment
import com.riyadm.codeclyra.ui.LocalGraph
import com.riyadm.codeclyra.ui.formatDuration
import com.riyadm.codeclyra.ui.formatTimecode
import com.riyadm.codeclyra.ui.parseTimecode
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val FRAMES = 14
private const val MIN_LEN = 100L

/**
 * Film strip or waveform with draggable cut points. Dragging a handle seeks the preview, so the exact
 * frame is visible while choosing. Zooming in makes long recordings easy to cut precisely.
 */
@Composable
fun Timeline(ref: InputRef, durationMs: Long, segments: List<Segment>, selected: Int, remove: Boolean, preview: PreviewState, onSelect: (Int) -> Unit, onChange: (Segment) -> Unit) {
    if (durationMs <= 0) return
    val g = LocalGraph.current
    val c = MaterialTheme.colorScheme
    val haptic = LocalHapticFeedback.current
    val frames = remember(ref.uri) { mutableStateMapOf<Int, Bitmap>() }
    if (ref.kind == Kind.VIDEO) LaunchedEffect(ref.uri, durationMs) { g.previews.filmstrip(ref, durationMs, FRAMES, 160) { i, b -> frames[i] = b } }
    val wave by produceState<FloatArray?>(null, ref.uri, durationMs) { if (ref.kind == Kind.AUDIO) value = runCatching { g.previews.waveform(ref, durationMs, 3000) }.getOrElse { FloatArray(0) } }
    var zoom by remember { mutableFloatStateOf(1f) }
    var from by remember { mutableFloatStateOf(0f) } // left edge, ms

    val span = durationMs / zoom
    val left = from.coerceIn(0f, durationMs - span)
    LaunchedEffect(preview.position, zoom) { // keep the playhead visible while zoomed
        if (preview.playing && (preview.position < left || preview.position > left + span)) from = (preview.position - span * 0.1f).coerceIn(0f, durationMs - span)
    }
    val seg by rememberUpdatedState(segments); val sel by rememberUpdatedState(selected)
    val vLeft by rememberUpdatedState(left); val vSpan by rememberUpdatedState(span)
    val change by rememberUpdatedState(onChange); val pick by rememberUpdatedState(onSelect)
    val desc = stringResource(R.string.timeline_desc)

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            GlyphButton(if (preview.playing) R.drawable.ic_pause else R.drawable.ic_play_arrow, stringResource(if (preview.playing) R.string.pause else R.string.play), enabled = !preview.failed) { preview.toggle() }
            Text(formatTimecode(preview.position), style = MaterialTheme.typography.titleSmall)
            Text("  /  " + formatDuration(durationMs), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant, maxLines = 1)
            GlyphButton(R.drawable.ic_zoom_out, stringResource(R.string.zoom_out), enabled = zoom > 1f) { val m = left + span / 2; zoom = max(1f, zoom / 2); from = m - durationMs / zoom / 2 }
            Text("${zoom.roundToInt()}×", style = MaterialTheme.typography.labelMedium)
            GlyphButton(R.drawable.ic_zoom_in, stringResource(R.string.zoom_in), enabled = zoom < 64f && span > 1000) { zoom = min(64f, zoom * 2); from = preview.position - durationMs / zoom / 2 }
        }
        Box(
            Modifier.fillMaxWidth().height(if (ref.kind == Kind.AUDIO) 112.dp else 72.dp).clip(MaterialTheme.shapes.small).background(c.surfaceContainerHighest).semantics { contentDescription = desc }.systemGestureExclusion()
                .pointerInput(ref.uri, durationMs) {
                    awaitEachGesture {
                        val d = awaitFirstDown()
                        fun x(ms: Long) = (ms - vLeft) / vSpan * size.width
                        fun ms(x: Float) = (vLeft + x / size.width * vSpan).toLong().coerceIn(0, durationMs)
                        val slop = 26.dp.toPx()
                        // Prefer the selected part's handles, then any handle, then scrubbing.
                        val order = listOf(sel) + seg.indices.filter { it != sel }
                        var grab: Pair<Int, Boolean>? = null
                        for (i in order) {
                            val s = seg.getOrNull(i) ?: continue
                            val a = abs(d.position.x - x(s.startMs)); val b = abs(d.position.x - x(s.endMs))
                            if (min(a, b) < slop) { grab = i to (a < b || (a == b && d.position.x < x(s.startMs))); break }
                        }
                        preview.player.pause()
                        val got = grab
                        if (got == null) {
                            seg.indexOfFirst { ms(d.position.x) in it.startMs..it.endMs }.takeIf { it >= 0 && it != sel }?.let(pick)
                            preview.seek(ms(d.position.x))
                            drag(d.id) { preview.seek(ms(it.position.x)); it.consume() }
                        } else {
                            if (got.first != sel) pick(got.first)
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            val s0 = seg[got.first]
                            val shift = d.position.x - x(if (got.second) s0.startMs else s0.endMs)
                            drag(d.id) {
                                val t = ms(it.position.x - shift)
                                val s = seg.getOrNull(got.first) ?: return@drag
                                val n = if (got.second) s.copy(startMs = t.coerceAtMost(s.endMs - MIN_LEN).coerceAtLeast(0)) else s.copy(endMs = t.coerceAtLeast(s.startMs + MIN_LEN))
                                change(n); preview.seek(if (got.second) n.startMs else n.endMs); it.consume()
                            }
                        }
                    }
                },
        ) {
            Canvas(Modifier.fillMaxSize()) {
                fun x(ms: Long) = (ms - left) / span * size.width
                if (ref.kind == Kind.VIDEO) strip(frames, durationMs, left, span) else wave?.let { bars(it, durationMs, left, span, c.onSurfaceVariant) }
                // Dim what will not be in the result.
                val shade = c.surface.copy(alpha = 0.72f)
                if (remove) segments.forEach { drawRect(c.tertiary.copy(alpha = 0.55f), Offset(x(it.startMs), 0f), Size(x(it.endMs) - x(it.startMs), size.height)) }
                else {
                    var at = 0f
                    segments.sortedBy { it.startMs }.forEach { s -> val a = x(s.startMs); if (a > at) drawRect(shade, Offset(at, 0f), Size(a - at, size.height)); at = max(at, x(s.endMs)) }
                    if (at < size.width) drawRect(shade, Offset(at, 0f), Size(size.width - at, size.height))
                }
                segments.forEachIndexed { i, s -> handles(x(s.startMs), x(s.endMs), if (remove) c.tertiary else c.primary, if (remove) c.onTertiary else c.onPrimary, i == selected) }
                val p = x(preview.position)
                drawLine(Color.Black.copy(alpha = 0.5f), Offset(p, 0f), Offset(p, size.height), 5.dp.toPx())
                drawLine(Color.White, Offset(p, 0f), Offset(p, size.height), 2.dp.toPx())
            }
        }
        if (zoom > 1f) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(formatDuration(left.toLong()), style = MaterialTheme.typography.labelSmall, color = c.onSurfaceVariant)
            Text(formatDuration((left + span).toLong()), style = MaterialTheme.typography.labelSmall, color = c.onSurfaceVariant)
        }
    }
}

private fun DrawScope.strip(frames: Map<Int, Bitmap>, duration: Long, left: Float, span: Float) {
    val slot = duration.toFloat() / FRAMES
    val w = slot / span * size.width
    frames.forEach { (i, b) ->
        val x = (i * slot - left) / span * size.width
        if (x + w < 0 || x > size.width) return@forEach
        // Repeat the picture when zoomed in, so it never looks stretched.
        val natural = size.height * b.width / b.height
        val n = max(1, (w / natural).roundToInt())
        val each = w / n
        val srcW = min(b.width.toFloat(), b.height * each / size.height).roundToInt()
        repeat(n) { k ->
            drawImage(b.asImageBitmap(), IntOffset((b.width - srcW) / 2, 0), IntSize(srcW, b.height), IntOffset((x + k * each).roundToInt(), 0), IntSize(each.roundToInt() + 1, size.height.roundToInt()))
        }
    }
}

private fun DrawScope.bars(wave: FloatArray, duration: Long, left: Float, span: Float, color: Color) {
    if (wave.isEmpty()) return
    val step = 4.dp.toPx(); val w = 2.4.dp.toPx()
    val count = (size.width / step).toInt()
    for (i in 0 until count) {
        val a = ((left + span * i / count) / duration * wave.size).toInt().coerceIn(0, wave.lastIndex)
        val b = ((left + span * (i + 1) / count) / duration * wave.size).toInt().coerceIn(a, wave.lastIndex)
        var top = 0f
        for (k in a..b) top = max(top, wave[k])
        val h = max(3.dp.toPx(), top * size.height * 0.86f)
        drawRoundRect(color, Offset(i * step, (size.height - h) / 2), Size(w, h), CornerRadius(w / 2))
    }
}

private fun DrawScope.handles(a: Float, b: Float, color: Color, on: Color, active: Boolean) {
    val w = 12.dp.toPx(); val t = 3.dp.toPx(); val alpha = if (active) 1f else 0.55f
    drawLine(color.copy(alpha = alpha), Offset(a, t / 2), Offset(b, t / 2), t); drawLine(color.copy(alpha = alpha), Offset(a, size.height - t / 2), Offset(b, size.height - t / 2), t)
    for ((x, l) in listOf(a to max(0f, a), b to min(size.width - w, b - w))) {
        if (x < -w || x > size.width + w) continue
        drawRoundRect(color.copy(alpha = alpha), Offset(l, 0f), Size(w, size.height), CornerRadius(4.dp.toPx()))
        drawLine(on, Offset(l + w / 2, size.height * 0.36f), Offset(l + w / 2, size.height * 0.64f), 2.dp.toPx())
    }
}

/** Exact time entry with small steps on both sides. */
@Composable
fun TimeField(label: String, ms: Long, maxMs: Long, stepMs: Long, modifier: Modifier = Modifier, onChange: (Long) -> Unit) {
    var text by remember(ms) { mutableStateOf(formatTimecode(ms)) }
    Column(modifier) {
        OutlinedTextField(text, { t -> text = t; parseTimecode(t)?.takeIf { it <= maxMs && t.contains(':') && t.substringAfter('.', "").length == 3 }?.let(onChange) }, Modifier.fillMaxWidth(), label = { Text(label, maxLines = 1) }, singleLine = true,
            isError = parseTimecode(text)?.let { it > maxMs } ?: true, textStyle = MaterialTheme.typography.bodyMedium, shape = MaterialTheme.shapes.small,
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Done, keyboardType = androidx.compose.ui.text.input.KeyboardType.Text),
            keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { parseTimecode(text)?.let { onChange(it.coerceAtMost(maxMs)) } ; defaultKeyboardAction(androidx.compose.ui.text.input.ImeAction.Done) }))
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            FilledTonalIconButton({ onChange((ms - stepMs).coerceAtLeast(0)) }, Modifier.width(56.dp)) { Glyph(R.drawable.ic_keyboard_arrow_left, label = stringResource(R.string.step_back)) }
            FilledTonalIconButton({ onChange((ms + stepMs).coerceAtMost(maxMs)) }, Modifier.width(56.dp)) { Glyph(R.drawable.ic_keyboard_arrow_right, label = stringResource(R.string.step_forward)) }
        }
    }
}

/** Crop frame drawn over the picture. [ratio] is width divided by height in picture pixels; 0 is free. */
@Composable
fun CropFrame(rect: CropRect, ratio: Float, pictureAspect: Float, onChange: (CropRect) -> Unit) {
    val cur by rememberUpdatedState(rect); val r by rememberUpdatedState(ratio); val cb by rememberUpdatedState(onChange)
    val accent = MaterialTheme.colorScheme.primary
    val desc = stringResource(R.string.crop_desc)
    Canvas(Modifier.fillMaxSize().semantics { contentDescription = desc }.systemGestureExclusion().pointerInput(pictureAspect) {
        awaitEachGesture {
            val d = awaitFirstDown()
            d.consume()
            val slop = 32.dp.toPx()
            val s = cur
            val px = d.position.x; val py = d.position.y
            val l = abs(px - s.left * size.width) < slop; val rr = abs(px - s.right * size.width) < slop
            val t = abs(py - s.top * size.height) < slop; val b = abs(py - s.bottom * size.height) < slop
            val inside = Rect(s.left * size.width, s.top * size.height, s.right * size.width, s.bottom * size.height).inflate(slop).contains(d.position)
            if (!inside) return@awaitEachGesture
            var last = d.position
            drag(d.id) {
                val dx = (it.position.x - last.x) / size.width; val dy = (it.position.y - last.y) / size.height
                last = it.position; it.consume()
                cb(resize(cur, dx, dy, l && !rr, t && !b, rr && !l || (l && rr && px > (s.left + s.right) / 2 * size.width), b && !t || (t && b && py > (s.top + s.bottom) / 2 * size.height), r / pictureAspect))
            }
        }
    }) {
        val a = Offset(rect.left * size.width, rect.top * size.height); val z = Size((rect.right - rect.left) * size.width, (rect.bottom - rect.top) * size.height)
        val dim = Color.Black.copy(alpha = 0.6f)
        drawRect(dim, Offset.Zero, Size(size.width, a.y)); drawRect(dim, Offset(0f, a.y + z.height), Size(size.width, size.height - a.y - z.height))
        drawRect(dim, Offset(0f, a.y), Size(a.x, z.height)); drawRect(dim, Offset(a.x + z.width, a.y), Size(size.width - a.x - z.width, z.height))
        for (i in 1..2) {
            drawLine(Color.White.copy(alpha = 0.35f), Offset(a.x + z.width * i / 3, a.y), Offset(a.x + z.width * i / 3, a.y + z.height), 1.dp.toPx())
            drawLine(Color.White.copy(alpha = 0.35f), Offset(a.x, a.y + z.height * i / 3), Offset(a.x + z.width, a.y + z.height * i / 3), 1.dp.toPx())
        }
        drawRect(Color.White, a, z, style = Stroke(1.5.dp.toPx()))
        val k = 22.dp.toPx(); val w = 4.dp.toPx()
        for (cx in listOf(a.x to 1f, a.x + z.width to -1f)) for (cy in listOf(a.y to 1f, a.y + z.height to -1f)) {
            drawLine(accent, Offset(cx.first, cy.first), Offset(cx.first + k * cx.second, cy.first), w); drawLine(accent, Offset(cx.first, cy.first), Offset(cx.first, cy.first + k * cy.second), w)
        }
    }
}

/** Moves or resizes a crop frame, keeping it inside the picture and in shape. [unit] is the ratio in 0..1 space. */
fun resize(c: CropRect, dx: Float, dy: Float, left: Boolean, top: Boolean, right: Boolean, bottom: Boolean, unit: Float): CropRect {
    val m = 0.08f
    if (!left && !top && !right && !bottom) {
        val x = dx.coerceIn(-c.left, 1 - c.right); val y = dy.coerceIn(-c.top, 1 - c.bottom)
        return CropRect(c.left + x, c.top + y, c.right + x, c.bottom + y)
    }
    var l = c.left; var t = c.top; var r = c.right; var b = c.bottom
    if (left) l = (l + dx).coerceIn(0f, r - m); if (right) r = (r + dx).coerceIn(l + m, 1f)
    if (top) t = (t + dy).coerceIn(0f, b - m); if (bottom) b = (b + dy).coerceIn(t + m, 1f)
    if (unit > 0f) {
        var w = r - l; var h = w / unit
        if ((top || bottom) && !left && !right) { h = b - t; w = h * unit }
        if (top) { if (h > b) { h = b; w = h * unit }; t = b - h } else { if (t + h > 1) { h = 1 - t; w = h * unit }; b = t + h }
        if (left) { if (w > r) { w = r; val nh = w / unit; if (top) t = b - nh else b = t + nh }; l = r - w } else { if (l + w > 1) { w = 1 - l; val nh = w / unit; if (top) t = b - nh else b = t + nh }; r = l + w }
    }
    return CropRect(l, t, r, b)
}

/** The largest centred frame with the given shape. */
fun centredCrop(ratio: Float, pictureAspect: Float): CropRect {
    if (ratio <= 0f) return CropRect(0.1f, 0.1f, 0.9f, 0.9f)
    val u = ratio / pictureAspect
    val w = if (u >= 1) 1f else u; val h = if (u >= 1) 1 / u else 1f
    return CropRect((1 - w) / 2, (1 - h) / 2, (1 + w) / 2, (1 + h) / 2)
}

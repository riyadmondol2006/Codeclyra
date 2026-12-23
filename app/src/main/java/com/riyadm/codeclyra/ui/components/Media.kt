package com.riyadm.codeclyra.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.riyadm.codeclyra.R
import com.riyadm.codeclyra.media.InputRef
import com.riyadm.codeclyra.media.Kind
import com.riyadm.codeclyra.ui.LocalGraph

/** Picture of a file, or a quiet placeholder with its type while loading or when it has none. */
@Composable
fun Thumb(ref: InputRef, modifier: Modifier = Modifier, size: Dp = 56.dp) {
    val previews = LocalGraph.current.previews
    val px = with(LocalDensity.current) { size.roundToPx() }.coerceIn(96, 640)
    // Keyed, so a row that is reused for another file never keeps the old picture.
    var bmp by remember(ref.uri, px) { mutableStateOf(previews.cached(ref.uri, px)) }
    LaunchedEffect(ref.uri, px) { if (bmp == null) bmp = previews.thumbnail(ref, px) }
    Box(modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest), Alignment.Center) {
        val b = bmp
        if (b != null) Image(b.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Glyph(if (ref.kind == Kind.AUDIO) R.drawable.ic_music_note else R.drawable.ic_movie, size = 24.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Two pictures of the same moment with a divider that can be dragged. */
@Composable
fun BeforeAfter(before: Bitmap, after: Bitmap, modifier: Modifier = Modifier) {
    var split by remember { mutableFloatStateOf(0.5f) }
    val desc = stringResource(R.string.compare_desc)
    // The pictures do not mirror, so the labels must not either.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) { Box(
        modifier.fillMaxWidth().wrapContentWidth().heightIn(max = 460.dp).aspectRatio((before.width.toFloat() / before.height).coerceIn(0.4f, 3f)).clip(MaterialTheme.shapes.medium).background(Color.Black)
            .semantics {
                contentDescription = desc
                progressBarRangeInfo = ProgressBarRangeInfo(split, 0f..1f)
                setProgress { split = it.coerceIn(0f, 1f); true }
            }
            // Only sideways movement is taken, so the page still scrolls when a swipe starts on the picture.
            .pointerInput(Unit) { detectTapGestures { split = (it.x / size.width).coerceIn(0f, 1f) } }
            .pointerInput(Unit) { detectHorizontalDragGestures { ch, _ -> split = (ch.position.x / size.width).coerceIn(0f, 1f); ch.consume() } },
    ) {
        Image(after.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        Image(before.asImageBitmap(), null, Modifier.fillMaxSize().drawWithContent { clipRect(right = size.width * split) { this@drawWithContent.drawContent() } }, contentScale = ContentScale.Fit)
        Canvas(Modifier.fillMaxSize()) {
            val x = size.width * split
            drawLine(Color.White, Offset(x, 0f), Offset(x, size.height), 2.dp.toPx())
            drawCircle(Color.White, 14.dp.toPx(), Offset(x, size.height / 2))
            val y = size.height / 2; val s = 4.dp.toPx()
            drawLine(Color.Black, Offset(x - 3.dp.toPx(), y - s), Offset(x - 7.dp.toPx(), y), 2.dp.toPx()); drawLine(Color.Black, Offset(x - 7.dp.toPx(), y), Offset(x - 3.dp.toPx(), y + s), 2.dp.toPx())
            drawLine(Color.Black, Offset(x + 3.dp.toPx(), y - s), Offset(x + 7.dp.toPx(), y), 2.dp.toPx()); drawLine(Color.Black, Offset(x + 7.dp.toPx(), y), Offset(x + 3.dp.toPx(), y + s), 2.dp.toPx())
        }
        Text(stringResource(R.string.before), Modifier.align(Alignment.TopStart).padding(8.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.6f)).padding(horizontal = 10.dp, vertical = 4.dp), color = Color.White, style = MaterialTheme.typography.labelSmall)
        Text(stringResource(R.string.after), Modifier.align(Alignment.TopEnd).padding(8.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.6f)).padding(horizontal = 10.dp, vertical = 4.dp), color = Color.White, style = MaterialTheme.typography.labelSmall)
    } }
}

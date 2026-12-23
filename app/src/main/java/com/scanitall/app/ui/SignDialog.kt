package com.scanitall.app.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.scanitall.app.pdf.PdfVersion
import kotlin.math.roundToInt

private val ink = Color(0xFF12235A)

/** Draw a signature, then drag it into place. The signature is not kept afterwards. */
@Composable
fun SignDialog(doc: PdfVersion, startPage: Int, onClose: () -> Unit, onPlace: (Int, Bitmap, Float, Float, Float) -> Unit) = FullScreen(onClose) {
    var signature by remember { mutableStateOf<Bitmap?>(null) }
    Column(Modifier.padding(bottom = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClose) { Icon(Icons.Outlined.Close, "Cancel signing") }
            Text(if (signature == null) "Draw your signature" else "Drag it into place", style = MaterialTheme.typography.titleMedium)
        }
        val s = signature
        if (s == null) DrawPad { signature = it } else Placement(doc, startPage, s, onPlace)
    }
}

@Composable
private fun DrawPad(onDone: (Bitmap) -> Unit) {
    val strokes = remember { mutableStateListOf<List<Offset>>() }
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        androidx.compose.foundation.Canvas(
            Modifier.fillMaxWidth().weight(1f, fill = false).size(width = 640.dp, height = 280.dp).clip(RoundedCornerShape(16.dp))
                .background(Color.White).border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(16.dp))
                .semantics { contentDescription = "Signature area" }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        down.consume()
                        strokes += listOf(down.position)
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            strokes[strokes.lastIndex] = strokes.last() + change.position
                            change.consume()
                        }
                    }
                },
        ) {
            val width = 4.dp.toPx()
            strokes.forEach { points ->
                if (points.size == 1) drawCircle(ink, width / 2, points[0])
                points.zipWithNext { a, b -> drawLine(ink, a, b, width, StrokeCap.Round) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ picture(strokes)?.let(onDone) }, enabled = strokes.isNotEmpty()) { Text("Continue") }
            OutlinedButton({ strokes.clear() }, enabled = strokes.isNotEmpty()) { Text("Start over") }
        }
    }
}

/** The strokes as a see-through picture, trimmed to the ink and about 900 pixels wide. */
private fun picture(strokes: List<List<Offset>>): Bitmap? {
    val all = strokes.flatten().ifEmpty { return null }
    val left = all.minOf { it.x }
    val top = all.minOf { it.y }
    val w = (all.maxOf { it.x } - left).coerceAtLeast(20f)
    val h = (all.maxOf { it.y } - top).coerceAtLeast(20f)
    val scale = 900f / maxOf(w, h)
    val line = maxOf(w, h) * .012f * scale
    val bitmap = Bitmap.createBitmap((w * scale + 2 * line).toInt(), (h * scale + 2 * line).toInt(), Bitmap.Config.ARGB_8888)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.rgb(0x12, 0x23, 0x5A); style = Paint.Style.STROKE; strokeWidth = line * 1.3f
        strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    val canvas = Canvas(bitmap)
    strokes.forEach { points ->
        val path = Path()
        points.forEachIndexed { i, p ->
            val x = (p.x - left) * scale + line
            val y = (p.y - top) * scale + line
            if (i == 0) { path.moveTo(x, y); path.lineTo(x + .1f, y) } else path.lineTo(x, y)
        }
        canvas.drawPath(path, paint)
    }
    return bitmap
}

@Composable
private fun Placement(doc: PdfVersion, startPage: Int, signature: Bitmap, onPlace: (Int, Bitmap, Float, Float, Float) -> Unit) {
    var page by remember { mutableIntStateOf(startPage) }
    var width by remember { mutableFloatStateOf(.35f) }
    // Top-left corner as a fraction of the page, so it survives page and size changes.
    var at by remember { mutableStateOf(Offset(.55f, .8f)) }
    val image by produceState<Bitmap?>(null, page) { value = doc.preview.render(page, 1800) }
    Column {
        BoxWithConstraints(
            Modifier.weight(1f).fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHighest).padding(12.dp),
            contentAlignment = Alignment.Center,
        ) {
            val b = image
            if (b == null) {
                CircularProgressIndicator()
            } else {
                val fit = minOf(constraints.maxWidth / b.width.toFloat(), constraints.maxHeight / b.height.toFloat())
                val pw = b.width * fit
                val ph = b.height * fit
                val sw = width * pw
                val sh = sw * signature.height / signature.width
                fun inside(o: Offset) = Offset(
                    o.x.coerceIn(0f, (1 - sw / pw).coerceAtLeast(0f)), o.y.coerceIn(0f, (1 - sh / ph).coerceAtLeast(0f)),
                )
                val shown = inside(at)
                with(LocalDensity.current) {
                    Box(Modifier.size(pw.toDp(), ph.toDp())) {
                        Image(b.asImageBitmap(), "Page ${page + 1}", Modifier.size(pw.toDp(), ph.toDp()))
                        Image(
                            signature.asImageBitmap(), "Your signature, drag to move",
                            Modifier.offset { IntOffset((shown.x * pw).roundToInt(), (shown.y * ph).roundToInt()) }.size(sw.toDp(), sh.toDp())
                                .border(1.dp, MaterialTheme.colorScheme.primary)
                                .pointerInput(page, width, b) {
                                    detectDragGestures { change, drag ->
                                        change.consume()
                                        at = inside(Offset(inside(at).x + drag.x / pw, inside(at).y + drag.y / ph))
                                    }
                                },
                        )
                    }
                }
                Button({ onPlace(page, signature, shown.x, shown.y, width) }, Modifier.align(Alignment.TopEnd)) { Text("Place") }
            }
        }
        Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Size")
            Slider(width, { width = it }, Modifier.weight(1f).semantics { contentDescription = "Signature size" }, valueRange = .1f..0.9f)
        }
        PageStepper(page, doc.preview.count) { page = it }
    }
}

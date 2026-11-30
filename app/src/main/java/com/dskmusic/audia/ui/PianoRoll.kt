package com.dskmusic.audia.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.dskmusic.audia.midi.Note
import kotlin.math.floor
import kotlin.math.max

private val BLACK = setOf(1, 3, 6, 8, 10)
private val NOTE_NAMES = listOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")

fun noteName(p: Int) = NOTE_NAMES[p % 12] + (p / 12 - 1)

/**
 * Piano roll: toca una nota para seleccionarla o un hueco para añadir una; se desplaza en horizontal.
 * La regla de arriba mueve el cursor al tocarla; con [follow] la vista acompaña al cursor mientras suena.
 */
@Composable
fun PianoRoll(
    notes: List<Note>, selected: Int, durationSec: Float, playheadSec: Float, ppsDp: Float, follow: Boolean,
    onTap: (timeSec: Float, pitch: Int) -> Unit, onSelect: (Int) -> Unit, onSeek: (Float) -> Unit,
) {
    var lo = (notes.minOfOrNull { it.pitch } ?: 60) - 3
    var hi = (notes.maxOfOrNull { it.pitch } ?: 72) + 3
    while (hi - lo < 23) { lo -= 1; hi += 1 }
    lo = lo.coerceAtLeast(21); hi = hi.coerceAtMost(108)
    val rows = hi - lo + 1
    val rowDp = 12f
    val totalSec = max(durationSec, notes.maxOfOrNull { it.end } ?: 0f) + 1f
    val primary = MaterialTheme.colorScheme.primary
    val onPrimary = MaterialTheme.colorScheme.onPrimary
    val rowDark = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.07f)
    val grid = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f)
    val cLine = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.30f)
    val head = MaterialTheme.colorScheme.tertiary
    val scroll = rememberScrollState()
    var vw by remember { mutableIntStateOf(0) }
    val dens = LocalDensity.current.density
    LaunchedEffect(playheadSec) {
        if (follow && vw > 0) {
            val x = (playheadSec * ppsDp * dens).toInt()
            if (x > scroll.value + vw * 0.9f || x < scroll.value) scroll.scrollTo((x - vw * 0.15f).toInt().coerceAtLeast(0))
        }
    }
    Box(Modifier.fillMaxWidth().clipToBounds().onSizeChanged { vw = it.width }.horizontalScroll(scroll)) {
        Column(Modifier.width((totalSec * ppsDp).dp)) {
            // Regla de tiempo: tocar mueve el cursor.
            Canvas(
                Modifier.fillMaxWidth().height(22.dp).pointerInput(ppsDp) { detectTapGestures { off -> onSeek(off.x / (ppsDp * density)) } },
            ) {
                val pps = ppsDp * density
                var s = 0
                while (s <= totalSec) {
                    val tall = s % 5 == 0
                    drawLine(cLine, Offset(s * pps, size.height), Offset(s * pps, size.height - (if (tall) 12.dp.toPx() else 6.dp.toPx())), 1.5f)
                    s++
                }
                drawLine(head, Offset(playheadSec * pps, 0f), Offset(playheadSec * pps, size.height), 3f)
            }
            Canvas(
                Modifier.fillMaxWidth().height((rows * rowDp).dp)
                    .pointerInput(notes, lo, hi, ppsDp) {
                        detectTapGestures { off ->
                            val pps = ppsDp * density
                            val rowPx = rowDp * density
                            val t = off.x / pps
                            val p = hi - floor(off.y / rowPx).toInt()
                            val idx = notes.indexOfFirst { it.pitch == p && t >= it.start && t <= it.end }
                            if (idx >= 0) onSelect(idx) else onTap(t, p)
                        }
                    },
            ) {
                val pps = ppsDp * density
                val rowPx = rowDp * density
                for (r in 0 until rows) {
                    val pitch = hi - r
                    val y = r * rowPx
                    if (pitch % 12 in BLACK) drawRect(rowDark, Offset(0f, y), Size(size.width, rowPx))
                    if (pitch % 12 == 0) drawLine(cLine, Offset(0f, y + rowPx), Offset(size.width, y + rowPx), 1.5f)
                }
                var s = 0
                while (s <= totalSec) { drawLine(grid, Offset(s * pps, 0f), Offset(s * pps, size.height), 1f); s++ }
                notes.forEachIndexed { i, n ->
                    val x = n.start * pps
                    val w = max(3f, (n.end - n.start) * pps)
                    val y = (hi - n.pitch) * rowPx
                    val alpha = 0.45f + 0.55f * (n.vel / 127f)
                    drawRoundRect(primary.copy(alpha = alpha), Offset(x, y + 1f), Size(w, rowPx - 2f), CornerRadius(3f))
                    if (i == selected) drawRoundRect(Color.White, Offset(x, y + 1f), Size(w, rowPx - 2f), CornerRadius(3f), style = Stroke(3f))
                    else drawRoundRect(onPrimary.copy(alpha = 0.25f), Offset(x, y + 1f), Size(w, rowPx - 2f), CornerRadius(3f), style = Stroke(1f))
                }
                drawLine(head, Offset(playheadSec * pps, 0f), Offset(playheadSec * pps, size.height), 3f)
            }
        }
    }
}

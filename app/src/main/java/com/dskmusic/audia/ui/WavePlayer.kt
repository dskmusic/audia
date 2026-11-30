package com.dskmusic.audia.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.dskmusic.audia.R
import java.util.Locale

fun timeText(sec: Float): String {
    val s = sec.toInt().coerceAtLeast(0)
    return String.format(Locale.US, "%d:%02d", s / 60, s % 60)
}

/** Forma de onda con cursor (toca o arrastra para ir a un punto). */
@Composable
fun Waveform(peaks: FloatArray, fraction: Float, loopFrom: Float?, loopTo: Float?, onSeek: (Float) -> Unit, modifier: Modifier = Modifier) {
    val bar = MaterialTheme.colorScheme.primary
    val dim = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
    val region = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
    val head = MaterialTheme.colorScheme.onSurface
    // Mientras se arrastra solo se mueve el cursor dibujado; el reproductor se mueve una vez, al soltar.
    var drag by remember { mutableStateOf<Float?>(null) }
    val cursor = drag ?: fraction
    Canvas(
        modifier.fillMaxWidth().height(96.dp)
            .pointerInput(Unit) { detectTapGestures { onSeek((it.x / size.width).coerceIn(0f, 1f)) } }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { drag = (it.x / size.width).coerceIn(0f, 1f) },
                    onDragEnd = { drag?.let { f -> onSeek(f) }; drag = null },
                    onDragCancel = { drag = null },
                ) { change, _ -> change.consume(); drag = (change.position.x / size.width).coerceIn(0f, 1f) }
            },
    ) {
        val w = size.width
        val h = size.height
        if (loopFrom != null && loopTo != null) drawRect(region, Offset(loopFrom * w, 0f), Size((loopTo - loopFrom) * w, h))
        if (peaks.isNotEmpty()) {
            val n = peaks.size
            val step = w / n
            val stroke = (step * 0.7f).coerceAtLeast(1.5f)
            for (i in 0 until n) {
                val x = i * step + step / 2
                val amp = (peaks[i] * h * 0.46f).coerceAtLeast(1.5f)
                drawLine(if (i.toFloat() / n <= cursor) bar else dim, Offset(x, h / 2 - amp), Offset(x, h / 2 + amp), stroke, StrokeCap.Round)
            }
        }
        drawLine(head, Offset(cursor * w, 0f), Offset(cursor * w, h), 3f)
    }
}

/** Reproductor del audio de origen: onda, play/pausa, bucle de región y velocidad (sin cambiar el tono). */
@Composable
fun WavePlayer(vm: ToolsViewModel) {
    val dur = vm.durationSec
    val frac = if (dur > 0f) (vm.positionSec / dur).coerceIn(0f, 1f) else 0f
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Waveform(vm.peaks, frac, if (vm.loopOn) vm.loopA else null, if (vm.loopOn) vm.loopB else null, { vm.seekFraction(it) })
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FilledIconButton({ vm.togglePlay() }) {
                Icon(if (vm.playing) Icons.Default.Pause else Icons.Default.PlayArrow, stringResource(if (vm.playing) R.string.pause else R.string.play))
            }
            Text("${timeText(vm.positionSec)} / ${timeText(dur)}", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            IconToggleButton(vm.loopOn, { vm.configureLoop(it, vm.loopA, vm.loopB) }) {
                Icon(Icons.Default.Repeat, stringResource(R.string.loop), tint = if (vm.loopOn) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (vm.loopOn) {
            RangeSlider(
                value = vm.loopA..vm.loopB, onValueChange = { vm.updateLoop(true, it.start, it.endInclusive) },
                onValueChangeFinished = { vm.applyLoop() },
                valueRange = 0f..1f, modifier = Modifier.fillMaxWidth(),
            )
            Text(
                "${timeText(vm.loopA * dur)} – ${timeText(vm.loopB * dur)}", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f).forEach { s ->
                FilterChip(vm.speed == s, { vm.changeSpeed(s) }, { Text("${s}×", maxLines = 1) })
            }
        }
    }
}

/**
 * Forma de onda de las pistas separadas: cada pista con su color, superpuestas; una pista silenciada
 * (o que no suena por haber otra en solo) desaparece de la onda. [levels] = volumen efectivo de cada pista (0 = no suena).
 */
@Composable
fun StemsWave(peaks: List<FloatArray>, colors: List<Color>, levels: List<Float>, fraction: Float, onSeek: (Float) -> Unit, modifier: Modifier = Modifier) {
    val head = MaterialTheme.colorScheme.onSurface
    val axis = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.25f)
    var drag by remember { mutableStateOf<Float?>(null) }
    val cursor = drag ?: fraction
    Canvas(
        modifier.fillMaxWidth().height(120.dp)
            .pointerInput(Unit) { detectTapGestures { onSeek((it.x / size.width).coerceIn(0f, 1f)) } }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { drag = (it.x / size.width).coerceIn(0f, 1f) },
                    onDragEnd = { drag?.let { f -> onSeek(f) }; drag = null },
                    onDragCancel = { drag = null },
                ) { change, _ -> change.consume(); drag = (change.position.x / size.width).coerceIn(0f, 1f) }
            },
    ) {
        val w = size.width
        val h = size.height
        drawLine(axis, Offset(0f, h / 2), Offset(w, h / 2), 1f)
        val n = peaks.firstOrNull()?.size ?: 0
        if (n > 0) {
            val step = w / n
            val stroke = (step * 0.75f).coerceAtLeast(1.5f)
            for (i in 0 until n) {
                val x = i * step + step / 2
                val played = i.toFloat() / n <= cursor
                // De mayor a menor amplitud, para que las pistas pequeñas se vean por encima de las grandes.
                val order = peaks.indices.filter { levels[it] > 0f }.sortedByDescending { peaks[it][i] * levels[it] }
                for (s in order) {
                    val amp = ((peaks[s][i] * levels[s]).coerceAtMost(1f) * h * 0.47f).coerceAtLeast(1.5f)
                    drawLine(colors[s].copy(alpha = if (played) 0.95f else 0.5f), Offset(x, h / 2 - amp), Offset(x, h / 2 + amp), stroke, StrokeCap.Round)
                }
            }
        }
        drawLine(head, Offset(cursor * w, 0f), Offset(cursor * w, h), 3f)
    }
}

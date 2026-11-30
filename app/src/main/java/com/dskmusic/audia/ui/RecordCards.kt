package com.dskmusic.audia.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dskmusic.audia.R
import kotlin.math.max
import kotlin.math.sqrt

/** Cuenta atrás: anillo que se llena en cada segundo y número grande que "late". */
@Composable
fun CountdownCard(n: Int, onCancel: () -> Unit) {
    val prog = remember(n) { Animatable(0f) }
    LaunchedEffect(n) { prog.animateTo(1f, tween(1000, easing = LinearEasing)) }
    val primary = MaterialTheme.colorScheme.primary
    val track = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)
    val scale = 1.3f - 0.3f * (prog.value * 4f).coerceAtMost(1f)
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(
            Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(primary.copy(alpha = 0.22f), Color.Transparent))).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(stringResource(R.string.rec_get_ready), style = MaterialTheme.typography.titleMedium)
            Box(Modifier.size(190.dp), contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize()) {
                    val stroke = 12.dp.toPx()
                    val tl = Offset(stroke / 2, stroke / 2)
                    val sz = Size(size.width - stroke, size.height - stroke)
                    drawArc(track, 0f, 360f, false, topLeft = tl, size = sz, style = Stroke(stroke))
                    drawArc(primary, -90f, 360f * prog.value, false, topLeft = tl, size = sz, style = Stroke(stroke, cap = StrokeCap.Round))
                }
                Text(
                    "$n", fontSize = 88.sp, fontWeight = FontWeight.Black, color = primary,
                    modifier = Modifier.graphicsLayer { scaleX = scale; scaleY = scale },
                )
            }
            Text(
                stringResource(R.string.rec_tip), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
            )
            OutlinedButton(onCancel) { Text(stringResource(R.string.cancel), maxLines = 1) }
        }
    }
}

/** Grabando: punto rojo que parpadea, tiempo grande, medidor de nivel en vivo y botón de parar redondo. */
@Composable
fun RecordingCard(seconds: Float, levels: FloatArray, onStop: () -> Unit) {
    val inf = rememberInfiniteTransition(label = "rec")
    val pulse by inf.animateFloat(0.3f, 1f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "dot")
    val err = MaterialTheme.colorScheme.error
    val primary = MaterialTheme.colorScheme.primary
    val axis = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.18f)
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(
            Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(err.copy(alpha = 0.16f), Color.Transparent))).padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.size(12.dp).graphicsLayer { alpha = pulse }.background(err, CircleShape))
                Text(stringResource(R.string.rec_label), style = MaterialTheme.typography.titleSmall, color = err, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
            }
            Text(timeText(seconds), fontSize = 58.sp, fontWeight = FontWeight.Black, fontFamily = FontFamily.Monospace)
            // Medidor en vivo: lo más reciente a la derecha; lo antiguo se desvanece.
            Canvas(Modifier.fillMaxWidth().height(90.dp)) {
                val h = size.height
                drawLine(axis, Offset(0f, h / 2), Offset(size.width, h / 2), 1f)
                val n = levels.size
                if (n > 0) {
                    val step = size.width / n
                    val stroke = max(2f, step * 0.7f)
                    for (i in 0 until n) {
                        val v = sqrt(levels[i]).coerceIn(0f, 1f)          // raíz: se ven mejor los sonidos suaves
                        val amp = max(2.dp.toPx(), v * h * 0.48f)
                        val x = i * step + step / 2
                        drawLine(primary.copy(alpha = 0.25f + 0.75f * i / n), Offset(x, h / 2 - amp), Offset(x, h / 2 + amp), stroke, StrokeCap.Round)
                    }
                }
            }
            FilledIconButton(
                onStop, Modifier.size(76.dp),
                colors = IconButtonDefaults.filledIconButtonColors(containerColor = err, contentColor = MaterialTheme.colorScheme.onError),
            ) { Icon(Icons.Default.Stop, stringResource(R.string.stop_recording), Modifier.size(38.dp)) }
            Text(stringResource(R.string.stop_recording), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

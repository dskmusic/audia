package com.dskmusic.audia.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.dskmusic.audia.AudiaApp
import com.dskmusic.audia.R
import com.dskmusic.audia.audio.Saver

/** Guardar: nombre, formato (WAV / M4A) y tasa de bits. Con [midi] solo pide el nombre (.mid). */
@Composable
fun SaveDialog(defaultName: String, midi: Boolean, onDismiss: () -> Unit, onSave: (name: String, fmt: Int, kbps: Int) -> Unit) {
    val p = AudiaApp.prefs
    var name by remember { mutableStateOf(defaultName) }
    var format by remember { mutableIntStateOf(p.exportFormat.coerceIn(0, 1)) }
    var kbps by remember { mutableIntStateOf(p.exportQuality) }
    val ext = if (midi) "mid" else if (format == 1) "m4a" else "wav"
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.save_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(name, { name = it }, singleLine = true, label = { Text(stringResource(R.string.file_name)) }, suffix = { Text(".$ext") })
                if (!midi) {
                    Text(stringResource(R.string.format), style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("WAV", "M4A (AAC)").forEachIndexed { i, l -> FilterChip(format == i, { format = i }, { Text(l, maxLines = 1) }) }
                    }
                    if (format == 1) LabeledSlider(stringResource(R.string.bitrate), kbps.toFloat(), 96f..320f, "$kbps kbps") { kbps = it.toInt() }
                    else Text(stringResource(R.string.wav_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        confirmButton = {
            Button({
                if (!midi) { p.exportFormat = format; p.exportQuality = kbps }
                onSave(Saver.cleanName(name, defaultName), format, kbps)
            }) { Text(stringResource(R.string.save), maxLines = 1) }
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel), maxLines = 1) } },
    )
}

package com.dskmusic.audia.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.dskmusic.audia.AudiaApp
import com.dskmusic.audia.Nav
import com.dskmusic.audia.R
import com.dskmusic.audia.ai.Catalog
import com.dskmusic.audia.ai.ModelDef
import com.dskmusic.audia.models.Err
import com.dskmusic.audia.models.Status

fun groupTitle(g: String) = when (g) {
    Catalog.MIDI -> R.string.group_midi
    Catalog.KARAOKE -> R.string.group_karaoke
    Catalog.GENERATE -> R.string.group_generate
    Catalog.SFX -> R.string.group_sfx
    Catalog.TRANSLATE -> R.string.group_translate
    else -> R.string.group_stems
}

private fun tierLabel(t: String) = when (t) { "light" -> R.string.tier_light; "quality" -> R.string.tier_quality; else -> R.string.tier_balanced }
private fun errLabel(e: Err) = when (e) { Err.NO_NET -> R.string.err_no_net; Err.SPACE -> R.string.err_space; Err.CORRUPT -> R.string.err_corrupt; Err.NETWORK -> R.string.err_network }
fun sizeText(bytes: Long): String = if (bytes >= (10L shl 20)) "${bytes shr 20} MB" else String.format(java.util.Locale.US, "%.1f MB", bytes / 1048576.0)

/** Devuelve la acción "descargar": en datos móviles (con "solo Wi-Fi" activo) pide confirmación antes. */
@Composable
fun rememberDownloader(): (String) -> Unit {
    var pending by remember { mutableStateOf<String?>(null) }
    val mm = AudiaApp.models
    pending?.let { id ->
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text(stringResource(R.string.mobile_data_title)) },
            text = { Text(stringResource(R.string.mobile_data_body, sizeText(mm.def(id)?.totalSize ?: 0L))) },
            confirmButton = { Button({ mm.download(id); pending = null }) { Text(stringResource(R.string.download_anyway)) } },
            dismissButton = { TextButton({ pending = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    return { id -> if (AudiaApp.prefs.wifiOnly && mm.isMetered()) pending = id else mm.download(id) }
}

@Composable
fun ModelsScreen(nav: Nav) {
    val mm = AudiaApp.models
    val download = rememberDownloader()
    Scaffold(topBar = { TopAppBar(title = { Text(stringResource(R.string.ai_models)) }, navigationIcon = { BackButton { nav.pop() } }) }) { pad ->
        Column(Modifier.padding(pad).padding(horizontal = 16.dp).hintedScroll(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.models_intro), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Catalog.groups.forEach { g ->
                Section(groupTitle(g))
                mm.variants(g).forEach { def -> ModelCard(def, download) }
            }
            Text(stringResource(R.string.models_footer), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 32.dp))
        }
    }
}

@Composable
private fun ModelCard(def: ModelDef, download: (String) -> Unit) {
    val mm = AudiaApp.models
    val st = mm.state(def.id)
    val chosen = mm.selected(def.group)?.id == def.id
    var confirmDelete by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RadioButton(chosen, { AudiaApp.prefs.setModel(def.group, def.id) })
                Column(Modifier.weight(1f)) {
                    Text("${def.name} · ${stringResource(tierLabel(def.tier))}", style = MaterialTheme.typography.titleSmall)
                    Text("${sizeText(def.totalSize)} · ${def.license}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            when (st.status) {
                Status.READY -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.model_ready), Modifier.weight(1f), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
                    OutlinedButton({ confirmDelete = true }) { Text(stringResource(R.string.delete)) }
                }
                Status.DOWNLOADING -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    LinearProgressIndicator({ st.progress }, Modifier.fillMaxWidth())
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${(st.progress * 100).toInt()} %", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                        OutlinedButton({ mm.cancel(def.id) }) { Text(stringResource(R.string.cancel)) }
                    }
                }
                else -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    st.err?.let { Text(stringResource(errLabel(it)), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                    if (st.progress > 0f) LinearProgressIndicator({ st.progress }, Modifier.fillMaxWidth())
                    Row {
                        Button({ download(def.id) }) { Text(stringResource(if (st.progress > 0f) R.string.resume else R.string.download)) }
                        if (st.progress > 0f) TextButton({ mm.delete(def.id) }) { Text(stringResource(R.string.delete)) }
                    }
                }
            }
        }
    }
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text(stringResource(R.string.delete_model_title, def.name)) },
        text = { Text(stringResource(R.string.delete_model_body, sizeText(def.totalSize))) },
        confirmButton = { Button({ mm.delete(def.id); confirmDelete = false }) { Text(stringResource(R.string.delete)) } },
        dismissButton = { TextButton({ confirmDelete = false }) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Aviso del editor: falta el modelo de una función. Permite descargarlo ahí mismo y se cierra al terminar. */
@Composable
fun NeedModelDialog(group: String, onDismiss: () -> Unit, onManage: () -> Unit, onReady: () -> Unit, onSkip: (() -> Unit)? = null) {
    val mm = AudiaApp.models
    val def = mm.selected(group) ?: run { onDismiss(); return }
    val st = mm.state(def.id)
    val download = rememberDownloader()
    LaunchedEffect(st.status) { if (st.status == Status.READY) onReady() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.need_model_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.need_model_body, def.name, sizeText(def.totalSize)))
                if (st.status == Status.DOWNLOADING) LinearProgressIndicator({ st.progress }, Modifier.fillMaxWidth())
                st.err?.let { Text(stringResource(errLabel(it)), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            if (st.status == Status.DOWNLOADING) TextButton({ mm.cancel(def.id) }) { Text(stringResource(R.string.cancel)) }
            else Button({ download(def.id) }) { Text(stringResource(R.string.download)) }
        },
        dismissButton = { Row { TextButton(onManage) { Text(stringResource(R.string.manage_models)) }; if (onSkip != null) TextButton(onSkip) { Text(stringResource(R.string.skip_translate)) } else TextButton(onDismiss) { Text(stringResource(R.string.close)) } } },
    )
}

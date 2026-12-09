package com.dskmusic.audia.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Pets
import androidx.compose.material.icons.filled.Piano
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dskmusic.audia.Nav
import com.dskmusic.audia.R
import com.dskmusic.audia.Screen

/** Inicio compacto: todo cabe sin scroll en un móvil normal (el scroll queda solo como respaldo en pantallas muy bajas). */
@Composable
fun HomeScreen(vm: ToolsViewModel, nav: Nav) {
    // La herramienta se abre siempre: si aún no hay audio, ofrece elegir un archivo o grabar con el micrófono.
    val open: (ToolKind) -> Unit = { kind -> nav.push(Screen.Tool(kind)) }
    Box(Modifier.fillMaxSize().systemBarsPadding()) {
        // El espacio sobrante se reparte entre los bloques (SpaceEvenly); si la pantalla es muy baja, hace scroll como respaldo.
        BoxWithConstraints(Modifier.fillMaxSize()) {
            Column(
                Modifier.fillMaxWidth().heightIn(min = maxHeight).verticalScroll(rememberScrollState())
                    .padding(start = 20.dp, end = 20.dp, top = 36.dp, bottom = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceEvenly,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy((-6).dp)) {
                    AppLogo(72.dp)
                    AppTitle(38.sp)
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ToolCard(Icons.Default.GraphicEq, R.string.tool_stems, R.string.tool_stems_d) { open(ToolKind.STEMS) }
                    ToolCard(Icons.Default.Speed, R.string.tool_analyze, R.string.tool_analyze_d) { open(ToolKind.ANALYZE) }
                    ToolCard(Icons.Default.AutoAwesome, R.string.tool_generate, R.string.tool_generate_d, experimental = true) { open(ToolKind.GENERATE) }
                    ToolCard(Icons.Default.Pets, R.string.tool_sfx, R.string.tool_sfx_d, experimental = true) { open(ToolKind.SFX) }
                    ToolCard(Icons.Default.Piano, R.string.tool_midi, R.string.tool_midi_d, experimental = true) { open(ToolKind.MIDI) }
                }
                OutlinedButton({ nav.push(Screen.Models) }, Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.CloudDownload, null); Text(stringResource(R.string.ai_models), Modifier.padding(start = 8.dp), maxLines = 1)
                }
                Text(stringResource(R.string.privacy_short), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                AttributionFooter()
            }
        }
        // Botones flotantes después del contenido con scroll (encima), para que reciban los toques.
        IconButton({ open(ToolKind.PLAYER) }, Modifier.align(Alignment.TopStart)) { Icon(Icons.Default.FolderOpen, stringResource(R.string.open_audio)) }
        Row(Modifier.align(Alignment.TopEnd)) {
            IconButton({ nav.push(Screen.Help) }) { Icon(Icons.AutoMirrored.Filled.HelpOutline, stringResource(R.string.help)) }
            IconButton({ nav.push(Screen.Settings) }) { Icon(Icons.Default.Settings, stringResource(R.string.settings)) }
        }
    }
}

@Composable
private fun ToolCard(icon: ImageVector, title: Int, desc: Int, experimental: Boolean = false, onClick: () -> Unit) {
    Card(
        Modifier.fillMaxWidth().clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(stringResource(title), style = MaterialTheme.typography.titleSmall)
                    if (experimental) Text(stringResource(R.string.experimental), Modifier.padding(start = 6.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(stringResource(desc), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
            }
        }
    }
}

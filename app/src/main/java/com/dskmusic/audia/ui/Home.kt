package com.dskmusic.audia.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Loop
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

/**
 * Inicio sin scroll en un móvil normal: generativos (loops y SFX) arriba, "Separar pistas" destacado en el centro y
 * tempo / MIDI abajo. El scroll queda solo como respaldo en pantallas muy bajas.
 */
@Composable
fun HomeScreen(vm: ToolsViewModel, nav: Nav) {
    // La herramienta se abre siempre: si aún no hay audio, ofrece elegir un archivo o grabar con el micrófono.
    val open: (ToolKind) -> Unit = { kind -> nav.push(Screen.Tool(kind)) }
    Box(Modifier.fillMaxSize().systemBarsPadding()) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            Column(
                Modifier.fillMaxWidth().heightIn(min = maxHeight).verticalScroll(rememberScrollState())
                    .padding(start = 20.dp, end = 20.dp, top = 44.dp, bottom = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceEvenly,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy((-6).dp)) {
                    AppLogo(72.dp)
                    AppTitle(38.sp)
                }
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    ToolRow {
                        TallCard(Icons.Default.Loop, R.string.tool_generate, R.string.tool_generate_d, Modifier.weight(1f).fillMaxHeight()) { open(ToolKind.GENERATE) }
                        TallCard(Icons.Default.Bolt, R.string.tool_sfx, R.string.tool_sfx_d, Modifier.weight(1f).fillMaxHeight()) { open(ToolKind.SFX) }
                    }
                    HeroCard(Icons.Default.GraphicEq, R.string.tool_stems, R.string.tool_stems_d) { open(ToolKind.STEMS) }
                    ToolRow {
                        TallCard(Icons.Default.Speed, R.string.tool_analyze, R.string.tool_analyze_d, Modifier.weight(1f).fillMaxHeight()) { open(ToolKind.ANALYZE) }
                        TallCard(Icons.Default.Piano, R.string.tool_midi, R.string.tool_midi_d, Modifier.weight(1f).fillMaxHeight(), experimental = true) { open(ToolKind.MIDI) }
                    }
                }
                Text(stringResource(R.string.privacy_short), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                AttributionFooter()
            }
        }
        // Botones flotantes después del contenido con scroll (encima), para que reciban los toques.
        IconButton({ open(ToolKind.PLAYER) }, Modifier.align(Alignment.TopStart)) { Icon(Icons.Default.FolderOpen, stringResource(R.string.open_audio)) }
        Row(Modifier.align(Alignment.TopEnd)) {
            IconButton({ nav.push(Screen.Models) }) { Icon(Icons.Default.CloudDownload, stringResource(R.string.ai_models)) }
            IconButton({ nav.push(Screen.Help) }) { Icon(Icons.AutoMirrored.Filled.HelpOutline, stringResource(R.string.help)) }
            IconButton({ nav.push(Screen.Settings) }) { Icon(Icons.Default.Settings, stringResource(R.string.settings)) }
        }
    }
}

@Composable
private fun ToolRow(content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp), content = content)
}

/** Tarjeta vertical: icono arriba, título y descripción centrados. */
@Composable
private fun TallCard(icon: ImageVector, title: Int, desc: Int, modifier: Modifier, experimental: Boolean = false, onClick: () -> Unit) {
    Card(
        modifier.clip(RoundedCornerShape(24.dp)).clickable(onClick = onClick), shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 14.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon(icon, null, Modifier.size(32.dp), tint = MaterialTheme.colorScheme.primary)
            Text(stringResource(title), style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center)
            if (experimental) Text(stringResource(R.string.experimental), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            Text(stringResource(desc), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, maxLines = 3)
        }
    }
}

/** Tarjeta ancha destacada con degradado (función principal). */
@Composable
private fun HeroCard(icon: ImageVector, title: Int, desc: Int, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Box(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp))
            .background(Brush.horizontalGradient(listOf(c.primary.copy(alpha = 0.40f), c.tertiary.copy(alpha = 0.40f))))
            .clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(Modifier.size(48.dp).clip(CircleShape).background(c.primary.copy(alpha = 0.30f)), contentAlignment = Alignment.Center) {
                Icon(icon, null, Modifier.size(28.dp), tint = c.onSurface)
            }
            Column(Modifier.weight(1f)) {
                Text(stringResource(title), style = MaterialTheme.typography.titleLarge)
                Text(stringResource(desc), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant, maxLines = 2)
            }
        }
    }
}

package com.dskmusic.audia.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Language
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dskmusic.audia.BuildConfig
import com.dskmusic.audia.AudiaApp
import com.dskmusic.audia.Nav
import com.dskmusic.audia.R
import com.dskmusic.audia.Screen

private val accents = listOf(0xFF00B0FF, 0xFF7C4DFF, 0xFF00E676, 0xFFFFC400, 0xFFFF5252, 0xFFFF4081, 0xFFFF6E40).map { it.toInt() }

@Composable
fun Modifier.horizontalScrollCompat() = this.then(Modifier.horizontalScroll(rememberScrollState()))

@Composable
fun SettingsScreen(nav: Nav) {
    val p = AudiaApp.prefs
    val ctx = LocalContext.current
    var accentDialog by remember { mutableStateOf(false) }
    Scaffold(topBar = { TopAppBar(title = { Text(stringResource(R.string.settings)) }, navigationIcon = { BackButton { nav.pop() } }) }) { pad ->
        Column(Modifier.padding(pad).padding(horizontal = 16.dp).hintedScroll(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Section(R.string.language)
            Row(Modifier.horizontalScrollCompat(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(stringResource(R.string.lang_auto), "Español", "English").forEachIndexed { i, label ->
                    FilterChip(p.lang == i, { if (p.lang != i) { p.lang = i; (ctx as? android.app.Activity)?.recreate() } }, { Text(label) })
                }
            }
            Section(R.string.theme)
            val themes = listOf(R.string.theme_auto, R.string.theme_light, R.string.theme_dark, R.string.theme_oled)
            Row(Modifier.horizontalScrollCompat(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                themes.forEachIndexed { i, r -> FilterChip(p.theme == i, { p.theme = i }, { Text(stringResource(r)) }) }
            }
            Section(R.string.accent)
            Row(Modifier.horizontalScrollCompat(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                accents.forEach { c -> ColorSwatch(c) { p.accent = c } }
                OutlinedButton({ accentDialog = true }) { Text(stringResource(R.string.custom)) }
            }
            HorizontalDivider()
            Section(R.string.ai_models)
            OutlinedButton({ nav.push(Screen.Models) }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.manage_models)) }
            SwitchRow(R.string.wifi_only, R.string.wifi_only_hint, p.wifiOnly) { p.wifiOnly = it }
            SwitchRow(R.string.accel, R.string.accel_hint, p.accel) { p.accel = it }
            SwitchRow(R.string.translate_setting, R.string.translate_hint, p.translatePrompts) { p.translatePrompts = it }
            HorizontalDivider()
            Section(R.string.interface_section)
            SwitchRow(R.string.hint_scroll, R.string.hint_scroll_hint, p.hintScroll) { p.hintScroll = it }
            SwitchRow(R.string.vibrate_done, R.string.vibrate_done_hint, p.vibrateDone) { p.vibrateDone = it }
            SwitchRow(R.string.rec_countdown_setting, R.string.rec_countdown_hint, p.recordCountdown) { p.recordCountdown = it }
            HorizontalDivider()
            Section(R.string.export)
            Row(Modifier.horizontalScrollCompat(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("WAV", "M4A (AAC)").forEachIndexed { i, label -> FilterChip(p.exportFormat == i, { p.exportFormat = i }, { Text(label) }) }
            }
            if (p.exportFormat == 1) LabeledSlider(stringResource(R.string.bitrate), p.exportQuality.toFloat(), 96f..320f, "${p.exportQuality} kbps") { p.exportQuality = it.toInt() }
            Text(stringResource(R.string.export_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            HorizontalDivider()
            OutlinedButton({ nav.push(Screen.Tutorial) }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.replay_tutorial)) }
            OutlinedButton({ nav.push(Screen.Help) }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.help)) }
            HorizontalDivider()
            Section(R.string.about)
            Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val link = MaterialTheme.colorScheme.primary
                AppLogo(88.dp)
                AppTitle(34.sp, animate = false)
                Text("v${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(stringResource(R.string.privacy_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                Text(stringResource(R.string.licenses_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton({
                        try { ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:$DSK_MAIL")), DSK_MAIL).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) { android.widget.Toast.makeText(ctx, DSK_MAIL, android.widget.Toast.LENGTH_LONG).show() }
                    }) { Icon(Icons.Default.Email, DSK_MAIL, tint = link) }
                    IconButton({ try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(DSK_URL)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) { } }) { Icon(Icons.Default.Language, "DSK", tint = link) }
                }
                AttributionFooter()
            }
            Box(Modifier.height(24.dp))
        }
    }
    if (accentDialog) ColorPickerDialog(p.accent, { accentDialog = false }) { p.accent = it; accentDialog = false }
}

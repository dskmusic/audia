package com.dskmusic.audia.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.delay
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.dskmusic.audia.AudiaApp
import com.dskmusic.audia.Nav
import com.dskmusic.audia.R
import com.dskmusic.audia.Screen
import com.dskmusic.audia.ai.Catalog
import com.dskmusic.audia.audio.Exporter
import com.dskmusic.audia.audio.Saver

private sealed interface SaveReq {
    data object Audio : SaveReq
    data object Midi : SaveReq
    data object Mix : SaveReq
    data class Stem(val index: Int) : SaveReq
}

/** Pistas del resultado en el orden de pantalla: (índice del archivo, texto, color). Completa: voz, batería, bajo, otros. Karaoke: voz, instrumental. */
private class StemItem(val index: Int, val label: Int, val color: Color)
private val CORAL = Color(0xFFFF7A59)
private val CYAN = Color(0xFF3CD6E6)
private val VIOLET = Color(0xFF8A6BFF)
private val AMBER = Color(0xFFFFC400)
private fun stemItems(kind: Int): List<StemItem> =
    if (kind == 1) listOf(StemItem(0, R.string.stem_vocals, CORAL), StemItem(1, R.string.stem_instrumental, CYAN))
    else listOf(StemItem(3, R.string.stem_vocals, CORAL), StemItem(0, R.string.stem_drums, CYAN), StemItem(1, R.string.stem_bass, VIOLET), StemItem(2, R.string.stem_other, AMBER))

private fun mdxHint(id: String) = when (id) {
    "mdx9482" -> R.string.hint_mdx9482
    "mdxkara" -> R.string.hint_mdxkara
    "mdxinstmain" -> R.string.hint_mdxinstmain
    else -> R.string.hint_mdxinsthq3
}

fun toolTitle(k: ToolKind) = when (k) {
    ToolKind.PLAYER -> R.string.my_audio; ToolKind.MIDI -> R.string.tool_midi; ToolKind.STEMS -> R.string.tool_stems
    ToolKind.ANALYZE -> R.string.tool_analyze; ToolKind.GENERATE -> R.string.tool_generate
    ToolKind.SFX -> R.string.tool_sfx
}

@Composable
fun ToolScreen(kind: ToolKind, vm: ToolsViewModel, nav: Nav, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val mm = AudiaApp.models
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri -> if (uri != null) vm.load(uri) }
    val micPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) vm.requestRecording() else vm.permissionDenied() }
    var micWhy by remember { mutableStateOf(false) }
    var need by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }
    var saveReq by remember { mutableStateOf<SaveReq?>(null) }
    var confirmReplace by remember { mutableStateOf(false) }
    var midiWarn by remember { mutableStateOf(false) }
    var stemsWarn by remember { mutableStateOf(false) }
    var zoom by remember { mutableFloatStateOf(90f) }
    // Al terminar un trabajo, la pantalla se desplaza sola hasta el resultado.
    val scroll = rememberScrollState()
    val results = remember { BringIntoViewRequester() }
    val startTick = remember { vm.resultTick }
    LaunchedEffect(vm.resultTick) {
        if (vm.resultTick != startTick) { delay(250); results.bringIntoView() }
    }
    val resultMod = Modifier.bringIntoViewRequester(results)
    val major = stringResource(R.string.key_major)
    val minor = stringResource(R.string.key_minor)

    val requireModel: (String, () -> Unit) -> Unit = { group, action ->
        val def = mm.selected(group)
        if (def != null && mm.isReady(def.id)) { action() } else { need = group to action }
    }
    val startRecord: () -> Unit = {
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) { vm.requestRecording() } else { micWhy = true }
    }
    // Audio a MIDI: con Dettato (lento) se avisa antes; con Basic Pitch se ejecuta directamente.
    val startMidi: () -> Unit = {
        if (mm.selected(Catalog.MIDI)?.id == "dettato") { midiWarn = true } else { requireModel(Catalog.MIDI) { vm.runMidi() } }
    }
    // Generar: si la descripción parece español y el traductor no está descargado, se ofrece descargarlo o seguir sin traducir.
    var needSkip by remember { mutableStateOf<(() -> Unit)?>(null) }
    val startGen: (Boolean) -> Unit = { sfx ->
        val tm = mm.selected(Catalog.TRANSLATE)
        if (vm.wantsTranslationNeedsModel() && tm != null && !mm.isReady(tm.id)) {
            needSkip = { vm.runGenerate(sfx, translate = false) }
            need = Catalog.TRANSLATE to { vm.runGenerate(sfx) }
        } else vm.runGenerate(sfx)
    }
    val hasAudio = vm.audio != null
    val isGen = kind == ToolKind.GENERATE || kind == ToolKind.SFX
    // Mientras corre un trabajo largo: la pantalla no se apaga (se evita que el sistema duerma la CPU) y el título no se anima (menos calor).
    val view = androidx.compose.ui.platform.LocalView.current
    DisposableEffect(vm.busy) { view.keepScreenOn = vm.busy; onDispose { view.keepScreenOn = false } }

    Scaffold(
        topBar = { TopAppBar(title = { AppTitle(26.sp, animate = !vm.busy) }, navigationIcon = { BackButton(onBack) }) },
        bottomBar = {
            if (kind != ToolKind.PLAYER) {
                Surface(tonalElevation = 3.dp) {
                    Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        val busy = vm.busy
                        if (busy) {
                            val (text, prog) = when {
                                vm.genBusy -> stringResource(R.string.busy_generate, timeText(vm.genElapsedSec)) to vm.genProgress
                                vm.midiBusy -> stringResource(R.string.busy_midi, (vm.midiProgress * 100).toInt()) to vm.midiProgress
                                vm.stemsBusy -> {
                                    val d = vm.stemsDone
                                    val eta = if (d > 0) vm.stemsElapsedSec / d * (vm.stemsTotal - d) else 0f
                                    stringResource(R.string.busy_stems, d, vm.stemsTotal, timeText(vm.stemsElapsedSec), if (d > 0) timeText(eta) else "…") to
                                        (if (vm.stemsTotal > 0) d.toFloat() / vm.stemsTotal else 0f)
                                }
                                else -> stringResource(R.string.busy_analyze) to null
                            }
                            Text(text, style = MaterialTheme.typography.bodyMedium)
                            if (prog != null) LinearProgressIndicator({ prog }, Modifier.fillMaxWidth()) else LinearProgressIndicator(Modifier.fillMaxWidth())
                            OutlinedButton({ vm.cancelJob() }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.cancel), maxLines = 1) }
                        } else {
                            val label = when (kind) { ToolKind.MIDI -> R.string.convert_midi; ToolKind.STEMS -> R.string.separate; ToolKind.GENERATE, ToolKind.SFX -> R.string.generate; else -> R.string.analyze }
                            Button(
                                {
                                    when (kind) {
                                        ToolKind.MIDI -> if (vm.notes.isNotEmpty() && vm.midiDirty) confirmReplace = true else startMidi()
                                        ToolKind.STEMS -> stemsWarn = true
                                        ToolKind.GENERATE -> requireModel(Catalog.GENERATE) { startGen(false) }
                                        ToolKind.SFX -> requireModel(Catalog.SFX) { startGen(true) }
                                        else -> vm.runAnalyze(major, minor)
                                    }
                                },
                                Modifier.fillMaxWidth(),
                                enabled = if (isGen) vm.genPrompt.isNotBlank() && !vm.exporting else hasAudio && !vm.loading && !vm.recording && vm.countdown == 0 && !vm.exporting,
                            ) { Text(stringResource(label), maxLines = 1) }
                        }
                    }
                }
            }
        },
    ) { pad ->
        Column(Modifier.padding(pad).padding(horizontal = 16.dp).hintedScroll(scroll), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(stringResource(toolTitle(kind)), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                if (kind == ToolKind.MIDI || isGen) Text(stringResource(R.string.experimental), Modifier.padding(start = 8.dp, bottom = 3.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (kind == ToolKind.SFX) SfxCard(vm) else if (kind == ToolKind.GENERATE) GenerateCard(vm) else SourceCard(vm, { picker.launch("audio/*") }, startRecord, { vm.stopRecording() }, { saveReq = SaveReq.Audio })
            if (vm.exporting) {
                LinearProgressIndicator({ vm.exportProgress }, Modifier.fillMaxWidth())
                Text(stringResource(R.string.exporting), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val capturing = vm.countdown > 0 || vm.recording    // mientras se cuenta o se graba, solo se ve la grabación
            if (hasAudio && !capturing && (!isGen || vm.audioIsGenerated)) {
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                    Column(Modifier.padding(12.dp)) { WavePlayer(vm) }
                }
                when (kind) {
                    ToolKind.PLAYER -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.use_in_tool), style = MaterialTheme.typography.labelLarge)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilledTonalButton({ nav.push(Screen.Tool(ToolKind.MIDI)) }) { Text(stringResource(R.string.tool_midi), maxLines = 1) }
                            FilledTonalButton({ nav.push(Screen.Tool(ToolKind.STEMS)) }) { Text(stringResource(R.string.tool_stems), maxLines = 1) }
                            FilledTonalButton({ nav.push(Screen.Tool(ToolKind.ANALYZE)) }) { Text(stringResource(R.string.tool_analyze), maxLines = 1) }
                        }
                    }
                    ToolKind.MIDI -> MidiPanel(vm, zoom, { zoom = it }, resultMod) { saveReq = SaveReq.Midi }
                    ToolKind.STEMS -> StemsPanel(vm, resultMod) { saveReq = it }
                    ToolKind.ANALYZE -> AnalyzePanel(vm, resultMod)
                    ToolKind.GENERATE, ToolKind.SFX -> Column(resultMod.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (vm.genTranslated.isNotEmpty()) Text(stringResource(R.string.gen_translated, vm.genTranslated), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(stringResource(if (kind == ToolKind.SFX) R.string.sfx_gen_ai_label else R.string.gen_ai_label), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        vm.genLastSeed?.let { sd ->
                            // Tocar la semilla la copia al portapapeles (con la misma descripción y ajustes da el mismo resultado).
                            Text(
                                stringResource(R.string.gen_seed_used, sd.toString(), timeText(vm.genLastSeconds)),
                                Modifier.clickable {
                                    val cm = ctx.getSystemService(android.content.ClipboardManager::class.java)
                                    cm?.setPrimaryClip(android.content.ClipData.newPlainText("seed", sd.toString()))
                                    vm.seedCopied()
                                },
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        Button({ saveReq = SaveReq.Audio }, enabled = !vm.exporting) { Icon(Icons.Default.Save, null); Text(stringResource(R.string.save), Modifier.padding(start = 8.dp), maxLines = 1) }
                        Text(stringResource(R.string.use_in_tool), style = MaterialTheme.typography.labelLarge)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilledTonalButton({ nav.push(Screen.Tool(ToolKind.STEMS)) }) { Text(stringResource(R.string.tool_stems), maxLines = 1) }
                            FilledTonalButton({ nav.push(Screen.Tool(ToolKind.ANALYZE)) }) { Text(stringResource(R.string.tool_analyze), maxLines = 1) }
                            FilledTonalButton({ nav.push(Screen.Tool(ToolKind.MIDI)) }) { Text(stringResource(R.string.tool_midi), maxLines = 1) }
                        }
                    }
                }
            }
            if (kind == ToolKind.MIDI && !capturing) Text(stringResource(R.string.midi_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(16.dp))
        }
    }

    // ---- Diálogos ----
    need?.let { (g, a) ->
        val skip = needSkip.takeIf { g == Catalog.TRANSLATE }
        NeedModelDialog(g, onDismiss = { need = null; needSkip = null }, onManage = { need = null; needSkip = null; nav.push(Screen.Models) }, onReady = { need = null; needSkip = null; a() },
            onSkip = skip?.let { s -> { need = null; needSkip = null; s() } })
    }
    if (micWhy) AlertDialog(
        onDismissRequest = { micWhy = false },
        title = { Text(stringResource(R.string.mic_title)) },
        text = { Text(stringResource(R.string.mic_body)) },
        confirmButton = { Button({ micWhy = false; micPerm.launch(Manifest.permission.RECORD_AUDIO) }) { Text(stringResource(R.string.continue_btn), maxLines = 1) } },
        dismissButton = { TextButton({ micWhy = false }) { Text(stringResource(R.string.cancel), maxLines = 1) } },
    )
    if (confirmReplace) AlertDialog(
        onDismissRequest = { confirmReplace = false },
        title = { Text(stringResource(R.string.replace_title)) },
        text = { Text(stringResource(R.string.replace_body)) },
        confirmButton = { Button({ confirmReplace = false; startMidi() }) { Text(stringResource(R.string.replace), maxLines = 1) } },
        dismissButton = { TextButton({ confirmReplace = false }) { Text(stringResource(R.string.cancel), maxLines = 1) } },
    )
    if (midiWarn) {
        val mins = vm.durationSec / 60f
        val lo = maxOf(1, Math.round(mins * 5f))
        val hi = maxOf(2, Math.round(mins * 10f))
        AlertDialog(
            onDismissRequest = { midiWarn = false },
            title = { Text(stringResource(R.string.midi_slow_title)) },
            text = { Text(stringResource(R.string.midi_slow_body, timeText(vm.durationSec), lo, hi)) },
            confirmButton = { Button({ midiWarn = false; requireModel(Catalog.MIDI) { vm.runMidi() } }) { Text(stringResource(R.string.convert_midi), maxLines = 1) } },
            dismissButton = { TextButton({ midiWarn = false }) { Text(stringResource(R.string.cancel), maxLines = 1) } },
        )
    }
    if (stemsWarn) {
        val mins = vm.durationSec / 60f
        // Medido en un Dimensity 9300: ~1,25 s de proceso por segundo de audio; se da un margen para móviles más lentos.
        val lo = maxOf(1, Math.round(mins * 1.0f))
        val hi = maxOf(2, Math.round(mins * 2.5f))
        val karaoke = vm.stemMode == 1
        AlertDialog(
            onDismissRequest = { stemsWarn = false },
            title = { Text(stringResource(R.string.stems_warn_title)) },
            text = {
                Text(
                    if (karaoke) stringResource(R.string.stems_warn_karaoke, timeText(vm.durationSec))
                    else stringResource(R.string.stems_warn_body, timeText(vm.durationSec), lo, hi),
                )
            },
            confirmButton = { Button({ stemsWarn = false; requireModel(if (karaoke) Catalog.KARAOKE else Catalog.STEMS) { vm.runStems() } }) { Text(stringResource(R.string.separate), maxLines = 1) } },
            dismissButton = { TextButton({ stemsWarn = false }) { Text(stringResource(R.string.cancel), maxLines = 1) } },
        )
    }
    saveReq?.let { req ->
        val midi = req == SaveReq.Midi
        val base = when (req) {
            SaveReq.Audio -> Saver.defaultName("Audia", if (vm.audioIsGenerated) vm.genLastPrompt else "")
            SaveReq.Midi -> Saver.defaultName("Audia")
            SaveReq.Mix -> Saver.defaultName("Audia_mix")
            is SaveReq.Stem -> Saver.defaultName("Audia_" + stemFileName(vm.stemKind, req.index))
        }
        SaveDialog(base, midi, { saveReq = null }) { name, fmt, kbps ->
            saveReq = null
            when (req) {
                SaveReq.Audio -> vm.saveAudio(name, fmt, kbps)
                SaveReq.Midi -> vm.saveMidi(name)
                SaveReq.Mix -> vm.saveStem(-1, name, fmt, kbps)
                is SaveReq.Stem -> vm.saveStem(req.index, name, fmt, kbps)
            }
        }
    }
}

private fun stemFileName(kind: Int, i: Int) = if (kind == 1) listOf("vocals", "instrumental")[i] else com.dskmusic.audia.ai.Stems.NAMES[i]

@Composable
private fun SourceCard(vm: ToolsViewModel, onOpen: () -> Unit, onRecord: () -> Unit, onStopRecord: () -> Unit, onSave: () -> Unit) {
    if (vm.countdown > 0) { CountdownCard(vm.countdown) { vm.cancelCountdown() }; return }
    if (vm.recording) { RecordingCard(vm.recSeconds, vm.recWave, onStopRecord); return }
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val a = vm.audio
            when {
                vm.countdown > 0 -> {
                    Text(stringResource(R.string.rec_get_ready), style = MaterialTheme.typography.titleMedium)
                    Text("${vm.countdown}", style = MaterialTheme.typography.displayLarge, fontWeight = FontWeight.Black, color = MaterialTheme.colorScheme.primary)
                    OutlinedButton({ vm.cancelCountdown() }) { Text(stringResource(R.string.cancel), maxLines = 1) }
                }
                vm.recording -> {
                    Text(stringResource(R.string.recording, timeText(vm.recSeconds)), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.error)
                    Button(onStopRecord, Modifier.fillMaxWidth()) { Icon(Icons.Default.Stop, null); Text(stringResource(R.string.stop_recording), Modifier.padding(start = 8.dp), maxLines = 1) }
                }
                vm.loading -> {
                    Text(stringResource(R.string.loading_audio, (vm.loadProgress * 100).toInt()), style = MaterialTheme.typography.bodyMedium)
                    LinearProgressIndicator({ vm.loadProgress }, Modifier.fillMaxWidth())
                    OutlinedButton({ vm.cancelJob() }) { Text(stringResource(R.string.cancel), maxLines = 1) }
                }
                a == null -> {
                    Text(stringResource(R.string.no_audio), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onOpen) { Icon(Icons.Default.FolderOpen, null); Text(stringResource(R.string.open_audio), Modifier.padding(start = 8.dp), maxLines = 1) }
                        OutlinedButton(onRecord) { Icon(Icons.Default.Mic, null); Text(stringResource(R.string.record), Modifier.padding(start = 8.dp), maxLines = 1) }
                    }
                }
                else -> {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(Icons.Default.AudioFile, null, tint = MaterialTheme.colorScheme.primary)
                        Column(Modifier.weight(1f)) {
                            Text(vm.audioName, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                            Text(
                                "${timeText(vm.durationSec)} · ${String.format(LocalConfiguration.current.locales[0], "%.1f", a.rate / 1000f)} kHz · " + stringResource(if (a.channels == 1) R.string.mono else R.string.stereo),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onOpen) { Icon(Icons.Default.FolderOpen, null); Text(stringResource(R.string.open_other), Modifier.padding(start = 8.dp), maxLines = 1) }
                        OutlinedButton(onRecord) { Icon(Icons.Default.Mic, null); Text(stringResource(R.string.record), Modifier.padding(start = 8.dp), maxLines = 1) }
                        OutlinedButton(onSave, enabled = !vm.exporting) { Icon(Icons.Default.Save, null); Text(stringResource(R.string.save), Modifier.padding(start = 8.dp), maxLines = 1) }
                    }
                }
            }
        }
    }
}

@Composable
private fun MidiPanel(vm: ToolsViewModel, zoom: Float, onZoom: (Float) -> Unit, resultMod: Modifier, onSave: () -> Unit) {
    DetectionCard(vm)
    if (vm.notes.isEmpty()) {
        Text(stringResource(R.string.midi_empty), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    val sel = vm.notes.getOrNull(vm.selected)
    Card(resultMod.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.notes_count, vm.notes.size), style = MaterialTheme.typography.titleSmall)
            // ---- Transporte ----
            val dur = (vm.notes.maxOfOrNull { it.end } ?: 0f).coerceAtLeast(0.5f) + 0.5f   // la misma duración que el sintetizador
            var drag by remember { mutableStateOf<Float?>(null) }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                FilledTonalIconButton({ vm.seekMidi(0f) }) { Icon(Icons.Default.SkipPrevious, stringResource(R.string.to_start)) }
                FilledIconButton({ vm.toggleMidiPlay() }) { Icon(if (vm.midiPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, stringResource(if (vm.midiPlaying) R.string.pause else R.string.play)) }
                FilledTonalIconButton({ vm.stopMidi() }) { Icon(Icons.Default.Stop, stringResource(R.string.stop)) }
                IconToggleButton(vm.midiLoop, { vm.toggleMidiLoop() }) {
                    Icon(Icons.Default.Repeat, stringResource(R.string.loop_all), tint = if (vm.midiLoop) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text("${timeText(drag ?: vm.midiPosSec)} / ${timeText(dur)}", Modifier.weight(1f).padding(start = 6.dp), style = MaterialTheme.typography.bodyMedium)
            }
            Slider(
                (drag ?: vm.midiPosSec).coerceIn(0f, dur), { drag = it },
                onValueChangeFinished = { drag?.let { vm.seekMidi(it) }; drag = null }, valueRange = 0f..dur,
            )
            PianoRoll(
                vm.notes, vm.selected, vm.durationSec, vm.midiPosSec, zoom, vm.midiPlaying,
                onTap = { t, p -> vm.addNote(p, t) }, onSelect = { vm.select(it) }, onSeek = { vm.seekMidi(it) },
            )
            LabeledSlider(stringResource(R.string.zoom), zoom, 30f..300f, "${zoom.toInt()} px/s") { onZoom(it) }
            Text(
                if (sel != null) "${noteName(sel.pitch)} · ${String.format(LocalConfiguration.current.locales[0], "%.2f", sel.start)} s – ${String.format(LocalConfiguration.current.locales[0], "%.2f", sel.end)} s" else stringResource(R.string.no_note_selected),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                FilledTonalIconButton({ vm.undo() }, enabled = vm.canUndo) { Icon(Icons.AutoMirrored.Filled.Undo, stringResource(R.string.undo)) }
                FilledTonalIconButton({ vm.deleteSelected() }, enabled = sel != null) { Icon(Icons.Default.Delete, stringResource(R.string.delete)) }
                FilledTonalIconButton({ vm.nudge(-0.05f, 0) }, enabled = sel != null) { Icon(Icons.Default.ChevronLeft, stringResource(R.string.earlier)) }
                FilledTonalIconButton({ vm.nudge(0.05f, 0) }, enabled = sel != null) { Icon(Icons.Default.ChevronRight, stringResource(R.string.later)) }
                FilledTonalIconButton({ vm.nudge(0f, 1) }, enabled = sel != null) { Icon(Icons.Default.KeyboardArrowUp, stringResource(R.string.pitch_up)) }
                FilledTonalIconButton({ vm.nudge(0f, -1) }, enabled = sel != null) { Icon(Icons.Default.KeyboardArrowDown, stringResource(R.string.pitch_down)) }
                FilledTonalIconButton({ vm.resize(-0.05f) }, enabled = sel != null) { Icon(Icons.Default.Remove, stringResource(R.string.shorter)) }
                FilledTonalIconButton({ vm.resize(0.05f) }, enabled = sel != null) { Icon(Icons.Default.Add, stringResource(R.string.longer)) }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onSave, enabled = !vm.exporting) { Icon(Icons.Default.Save, null); Text(".mid", Modifier.padding(start = 6.dp), maxLines = 1) }
                OutlinedButton({ vm.shareMidi() }) { Icon(Icons.Default.Share, stringResource(R.string.share)) }
            }
        }
    }
}

@Composable
private fun StemsPanel(vm: ToolsViewModel, resultMod: Modifier, onSave: (SaveReq) -> Unit) {
    val mm = AudiaApp.models
    // ---- Modo y modelo ----
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.stems_mode), style = MaterialTheme.typography.labelLarge)
            ChipFlow {
                FilterChip(vm.stemMode == 0, { vm.selectStemMode(0) }, { Text(stringResource(R.string.mode_full), maxLines = 1) }, enabled = !vm.stemsBusy)
                FilterChip(vm.stemMode == 1, { vm.selectStemMode(1) }, { Text(stringResource(R.string.mode_karaoke), maxLines = 1) }, enabled = !vm.stemsBusy)
            }
            if (vm.stemMode == 1) {
                val chosen = mm.selected(Catalog.KARAOKE)
                ChipFlow {
                    mm.variants(Catalog.KARAOKE).forEach { def ->
                        FilterChip(chosen?.id == def.id, { AudiaApp.prefs.setModel(Catalog.KARAOKE, def.id) }, { Text("${def.name} · ${sizeText(def.totalSize)}", maxLines = 1) }, enabled = !vm.stemsBusy)
                    }
                }
                if (chosen != null) Text(stringResource(mdxHint(chosen.id)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Text(stringResource(R.string.mode_full_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    if (!vm.stemsReady) {
        Text(stringResource(R.string.stems_empty), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    // ---- Resultado: forma de onda por colores + mezclador ----
    val items = stemItems(vm.stemKind)
    val n = vm.stemPeaks.size
    val anySolo = (0 until n).any { vm.stemSolo[it] }
    val levels = List(n) { i -> if (anySolo) (if (vm.stemSolo[i]) vm.stemGain[i] else 0f) else if (vm.stemMute[i]) 0f else vm.stemGain[i] }
    val colors = List(n) { i -> items.firstOrNull { it.index == i }?.color ?: Color.Gray }
    Card(resultMod.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            StemsWave(vm.stemPeaks, colors, levels, if (vm.stemDurSec > 0f) (vm.stemPosSec / vm.stemDurSec).coerceIn(0f, 1f) else 0f, { vm.seekStems(it) })
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledIconButton({ vm.toggleStemPlay() }) { Icon(if (vm.stemPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, stringResource(if (vm.stemPlaying) R.string.pause else R.string.play)) }
                Text("${timeText(vm.stemPosSec)} / ${timeText(vm.stemDurSec)}", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            }
            items.forEach { item ->
                val i = item.index
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(stringResource(item.label), Modifier.padding(end = 4.dp).weight(0.9f), style = MaterialTheme.typography.titleSmall, color = item.color, maxLines = 1)
                    Slider(vm.stemGain[i], { vm.stemGain[i] = it; vm.stemChanged() }, Modifier.weight(1.6f), valueRange = 0f..1.5f)
                    FilterChip(vm.stemMute[i], { vm.stemMute[i] = !vm.stemMute[i]; vm.stemChanged() }, { Text("M", maxLines = 1) })
                    FilterChip(vm.stemSolo[i], { vm.stemSolo[i] = !vm.stemSolo[i]; vm.stemChanged() }, { Text("S", maxLines = 1) })
                }
            }
            Text(stringResource(R.string.save_stems), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 4.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ onSave(SaveReq.Mix) }, enabled = !vm.exporting) { Text(stringResource(R.string.save_mix), maxLines = 1) }
                items.forEach { item ->
                    OutlinedButton({ onSave(SaveReq.Stem(item.index)) }, enabled = !vm.exporting) { Text(stringResource(item.label), maxLines = 1) }
                }
            }
        }
    }
}

@Composable
private fun AnalyzePanel(vm: ToolsViewModel, resultMod: Modifier) {
    val r = vm.analysis
    Card(resultMod.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (r == null) {
                Text(stringResource(R.string.analyze_empty), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    Column {
                        Text(stringResource(R.string.bpm), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(if (r.bpm > 0) String.format(LocalConfiguration.current.locales[0], "%.1f", r.bpm) else "—", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    }
                    Column {
                        Text(stringResource(R.string.key), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(r.key, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    }
                }
                Text(stringResource(R.string.analyze_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun DetectionCard(vm: ToolsViewModel) {
    val p = vm.midiParams
    val mm = AudiaApp.models
    val engine = mm.selected(Catalog.MIDI)
    val dettato = engine?.id == "dettato"
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.midi_settings), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(R.string.midi_engine), style = MaterialTheme.typography.labelLarge)
            ChipFlow {
                mm.variants(Catalog.MIDI).forEach { def ->
                    FilterChip(engine?.id == def.id, { AudiaApp.prefs.setModel(Catalog.MIDI, def.id) }, { Text("${def.name} · ${sizeText(def.totalSize)}", maxLines = 1) }, enabled = !vm.midiBusy)
                }
            }
            Text(stringResource(if (dettato) R.string.hint_dettato else R.string.hint_basicpitch), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (vm.stemsReady) {
                Text(stringResource(R.string.midi_source), style = MaterialTheme.typography.labelLarge)
                ChipFlow {
                    FilterChip(vm.midiSource < 0, { vm.chooseMidiSource(-1) }, { Text(stringResource(R.string.midi_source_original), maxLines = 1) }, enabled = !vm.midiBusy)
                    stemItems(vm.stemKind).forEach { item ->
                        FilterChip(vm.midiSource == item.index, { vm.chooseMidiSource(item.index) }, { Text(stringResource(item.label), maxLines = 1) }, enabled = !vm.midiBusy)
                    }
                }
            }
            Text(stringResource(R.string.midi_mode), style = MaterialTheme.typography.labelLarge)
            ChipFlow {
                FilterChip(!p.melody, { vm.changeMidiParams(p.copy(melody = false)); vm.applyMidiParams() }, { Text(stringResource(R.string.mode_poly), maxLines = 1) })
                FilterChip(p.melody, { vm.changeMidiParams(p.copy(melody = true)); vm.applyMidiParams() }, { Text(stringResource(R.string.mode_melody), maxLines = 1) })
            }
            if (!dettato) LabeledSlider(stringResource(R.string.midi_sensitivity), p.sensitivity, 0f..1f, "${(p.sensitivity * 100).toInt()} %", { vm.applyMidiParams() }) { vm.changeMidiParams(p.copy(sensitivity = it)) }
            if (!dettato) LabeledSlider(stringResource(R.string.midi_minlen), p.minLenMs, 50f..400f, "${p.minLenMs.toInt()} ms", { vm.applyMidiParams() }) { vm.changeMidiParams(p.copy(minLenMs = it)) }
            if (!p.melody && !dettato) SwitchRow(R.string.midi_ghosts, R.string.midi_ghosts_hint, p.dropGhosts) { vm.changeMidiParams(p.copy(dropGhosts = it)); vm.applyMidiParams() }
            Text(stringResource(R.string.midi_settings_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private val GEN_EXAMPLES = listOf(
    "Lo-fi hip hop beat, mellow keys, 85 BPM",
    "Warm ambient pad with soft piano",
    "Tight funk drum loop, 100 BPM",
)

private val SFX_EXAMPLES = listOf(
    "Dog barking twice, outdoors",
    "Heavy rain on a tin roof with distant thunder",
    "Wooden door creaking open slowly",
    "Footsteps on gravel, steady walk",
    "Laser blast, sci-fi, short",
    "Crowd cheering in a stadium",
)

@Composable
private fun SfxCard(vm: ToolsViewModel) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                vm.genPrompt, { vm.changeGenPrompt(it) }, Modifier.fillMaxWidth(), enabled = !vm.genBusy,
                label = { Text(stringResource(R.string.sfx_label)) }, minLines = 2, maxLines = 4,
            )
            Text(stringResource(R.string.sfx_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(stringResource(R.string.prompt_examples), style = MaterialTheme.typography.labelLarge)
            ChipFlow {
                SFX_EXAMPLES.forEach { ex -> FilterChip(vm.genPrompt == ex, { vm.changeGenPrompt(ex) }, { Text(ex, maxLines = 1) }, enabled = !vm.genBusy) }
            }
            SwitchRow(R.string.sfx_loop, R.string.sfx_loop_hint, vm.sfxLoop) { vm.sfxLoop = it }
            LabeledSlider(stringResource(R.string.gen_duration), vm.genSeconds.toFloat(), 2f..30f, "${vm.genSeconds} s") { vm.changeGenSeconds(Math.round(it)) }
            LabeledSlider(stringResource(R.string.gen_steps), vm.genSteps.toFloat(), 4f..16f, "${vm.genSteps}") { vm.changeGenSteps(Math.round(it)) }
            OutlinedTextField(
                vm.genSeed, { vm.changeGenSeed(it) }, Modifier.fillMaxWidth(), enabled = !vm.genBusy, singleLine = true,
                label = { Text(stringResource(R.string.gen_seed)) }, placeholder = { Text(stringResource(R.string.gen_seed_random)) },
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number),
            )
            Text(stringResource(R.string.sfx_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun GenerateCard(vm: ToolsViewModel) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                vm.genPrompt, { vm.changeGenPrompt(it) }, Modifier.fillMaxWidth(), enabled = !vm.genBusy,
                label = { Text(stringResource(R.string.prompt_label)) }, minLines = 2, maxLines = 4,
            )
            Text(stringResource(R.string.prompt_examples), style = MaterialTheme.typography.labelLarge)
            ChipFlow {
                GEN_EXAMPLES.forEach { ex -> FilterChip(vm.genPrompt == ex, { vm.changeGenPrompt(ex) }, { Text(ex, maxLines = 1) }, enabled = !vm.genBusy) }
            }
            SwitchRow(R.string.gen_loop, R.string.gen_loop_hint, vm.genLoop) { vm.changeGenLoop(it) }
            if (vm.genLoop) {
                OutlinedTextField(
                    vm.genBpmText, { vm.changeGenBpm(it) }, Modifier.fillMaxWidth(), enabled = !vm.genBusy, singleLine = true,
                    label = { Text(stringResource(R.string.gen_bpm)) },
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number),
                )
                Text(stringResource(R.string.gen_bars), style = MaterialTheme.typography.labelLarge)
                ChipFlow {
                    com.dskmusic.audia.audio.LoopFit.validBars(vm.genBpm).forEach { b ->
                        FilterChip(vm.genBars == b, { vm.changeGenBars(b) }, { Text("$b", maxLines = 1) }, enabled = !vm.genBusy)
                    }
                }
                Text(
                    stringResource(R.string.gen_loop_len, String.format(LocalConfiguration.current.locales[0], "%.1f", com.dskmusic.audia.audio.LoopFit.barsSeconds(vm.genBars, vm.genBpm))),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                LabeledSlider(stringResource(R.string.gen_duration), vm.genSeconds.toFloat(), 5f..30f, "${vm.genSeconds} s") { vm.changeGenSeconds(Math.round(it)) }
            }
            LabeledSlider(stringResource(R.string.gen_steps), vm.genSteps.toFloat(), 4f..16f, "${vm.genSteps}") { vm.changeGenSteps(Math.round(it)) }
            OutlinedTextField(
                vm.genSeed, { vm.changeGenSeed(it) }, Modifier.fillMaxWidth(), enabled = !vm.genBusy, singleLine = true,
                label = { Text(stringResource(R.string.gen_seed)) }, placeholder = { Text(stringResource(R.string.gen_seed_random)) },
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number),
            )
            Text(stringResource(R.string.gen_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

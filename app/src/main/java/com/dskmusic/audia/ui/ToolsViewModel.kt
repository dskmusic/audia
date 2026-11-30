package com.dskmusic.audia.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.dskmusic.audia.AudiaApp
import com.dskmusic.audia.R
import com.dskmusic.audia.ai.BasicPitch
import com.dskmusic.audia.ai.Catalog
import com.dskmusic.audia.ai.Mdx
import com.dskmusic.audia.ai.Ort
import com.dskmusic.audia.ai.Posteriors
import com.dskmusic.audia.ai.StemMixSource
import com.dskmusic.audia.ai.Stems
import com.dskmusic.audia.audio.Analysis
import com.dskmusic.audia.audio.AudioDecoder
import com.dskmusic.audia.audio.AudioTooLongException
import com.dskmusic.audia.audio.Analyzer
import com.dskmusic.audia.audio.Exporter
import com.dskmusic.audia.audio.MemSource
import com.dskmusic.audia.audio.Pcm
import com.dskmusic.audia.audio.PcmPlayer
import com.dskmusic.audia.audio.Recorder
import com.dskmusic.audia.audio.Resample
import com.dskmusic.audia.audio.Saver
import com.dskmusic.audia.midi.Midi
import com.dskmusic.audia.midi.MidiParams
import com.dskmusic.audia.midi.Note
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

enum class ToolKind { PLAYER, MIDI, STEMS, ANALYZE }

/** Aviso centrado y breve. [toast] = además un Toast del sistema (resultado de guardar). */
data class Notice(@StringRes val res: Int, val args: List<Any> = emptyList(), val ok: Boolean = true, val toast: Boolean = false, val id: Long = System.nanoTime())

/** Estado y trabajos de las herramientas. Sobrevive a los giros de pantalla; los trabajos largos viven aquí, no en la UI. */
class ToolsViewModel(app: Application) : AndroidViewModel(app) {
    private val ctx get() = getApplication<Application>()

    // ---- Avisos ----
    var notice by mutableStateOf<Notice?>(null)
        private set
    private fun say(@StringRes res: Int, vararg args: Any, ok: Boolean = true, toast: Boolean = false) { notice = Notice(res, args.toList(), ok, toast) }

    // ---- Audio de origen ----
    var audio by mutableStateOf<Pcm?>(null)
        private set
    var audioName by mutableStateOf("")
        private set
    var peaks by mutableStateOf(FloatArray(0))
        private set
    var loading by mutableStateOf(false)
        private set
    var loadProgress by mutableFloatStateOf(0f)
        private set
    private var loadJob: Job? = null
    private var player: PcmPlayer? = null
    var playing by mutableStateOf(false)
        private set
    var positionSec by mutableFloatStateOf(0f)
        private set
    var loopOn by mutableStateOf(false)
        private set
    var loopA by mutableFloatStateOf(0f)
        private set
    var loopB by mutableFloatStateOf(1f)
        private set
    var speed by mutableFloatStateOf(1f)
        private set

    // ---- Grabación ----
    private var recorder: Recorder? = null
    var recording by mutableStateOf(false)
        private set
    var recSeconds by mutableFloatStateOf(0f)
        private set

    // ---- MIDI ----
    val notes = mutableStateListOf<Note>()
    var selected by mutableIntStateOf(-1)
        private set
    var midiDirty by mutableStateOf(false)
        private set
    var midiBusy by mutableStateOf(false)
        private set
    var midiProgress by mutableFloatStateOf(0f)
        private set
    var canUndo by mutableStateOf(false)
        private set
    /** Sube cada vez que termina con éxito un trabajo (MIDI, pistas, análisis): la pantalla se desplaza al resultado. */
    var resultTick by mutableIntStateOf(0)
        private set
    private val undoStack = ArrayList<List<Note>>()
    private var midiPlayer: PcmPlayer? = null
    private var synthStale = true
    var midiPlaying by mutableStateOf(false)
        private set
    var midiPosSec by mutableFloatStateOf(0f)
        private set
    var midiLoop by mutableStateOf(false)
        private set
    private var midiJob: Job? = null
    /** Ajustes de detección y fuente (-1 = el audio original; 0.. = una pista separada). */
    var midiParams by mutableStateOf(MidiParams())
        private set
    var midiSource by mutableIntStateOf(-1)
        private set
    private var post: Posteriors? = null
    private var redecodeJob: Job? = null

    // ---- Pistas ----
    var stemsBusy by mutableStateOf(false)
        private set
    var stemsDone by mutableIntStateOf(0)
        private set
    var stemsTotal by mutableIntStateOf(0)
        private set
    var stemsElapsedSec by mutableFloatStateOf(0f)
        private set
    var stemsReady by mutableStateOf(false)
        private set
    private var stemsFrames = 0
    private var stemFiles: List<File> = emptyList()
    /** Modo elegido en pantalla (0 completa, 1 karaoke) y modo del resultado que hay ahora (para las etiquetas). */
    var stemMode by mutableIntStateOf(0)
        private set
    var stemKind by mutableIntStateOf(0)
        private set
    /** Picos normalizados de cada pista (para dibujar la forma de onda por colores). */
    var stemPeaks by mutableStateOf<List<FloatArray>>(emptyList())
        private set
    private var stemMix: StemMixSource? = null
    private var stemPlayer: PcmPlayer? = null
    val stemGain = mutableStateListOf(1f, 1f, 1f, 1f)
    val stemMute = mutableStateListOf(false, false, false, false)
    val stemSolo = mutableStateListOf(false, false, false, false)
    var stemPlaying by mutableStateOf(false)
        private set
    var stemPosSec by mutableFloatStateOf(0f)
        private set
    var stemDurSec by mutableFloatStateOf(0f)
        private set
    private var stemsJob: Job? = null

    // ---- Análisis ----
    var analysis by mutableStateOf<Analysis?>(null)
        private set
    var analyzing by mutableStateOf(false)
        private set
    private var analyzeJob: Job? = null

    // ---- Exportación ----
    var exporting by mutableStateOf(false)
        private set
    var exportProgress by mutableFloatStateOf(0f)
        private set

    init {
        // Actualiza posición y estado de reproducción de los tres reproductores.
        viewModelScope.launch {
            while (true) {
                delay(50)
                player?.let { playing = it.isPlaying; positionSec = it.position().toFloat() / it.rate } ?: run { playing = false }
                midiPlayer?.let { midiPlaying = it.isPlaying; midiPosSec = it.position().toFloat() / it.rate } ?: run { midiPlaying = false }
                stemPlayer?.let { stemPlaying = it.isPlaying; stemPosSec = it.position().toFloat() / it.rate } ?: run { stemPlaying = false }
                recorder?.let { recSeconds = it.seconds }
            }
        }
    }

    val durationSec: Float get() = (audio?.seconds ?: 0.0).toFloat()

    fun permissionDenied() = say(R.string.err_mic_denied, ok = false)

    // =============== Carga ===============
    fun load(uri: Uri) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            loading = true; loadProgress = 0f
            try {
                val name = nameOf(uri)
                val pcm = withContext(Dispatchers.IO) { AudioDecoder.decode(ctx, uri) { loadProgress = it } }
                val pk = withContext(Dispatchers.Default) { computePeaks(pcm, 1000) }
                install(pcm, name, pk)
            } catch (e: CancellationException) { throw e
            } catch (e: AudioTooLongException) { say(R.string.err_too_long, AudioDecoder.MAX_SECONDS / 60, ok = false)
            } catch (e: OutOfMemoryError) { Log.e("Audia", "decode OOM", e); say(R.string.err_memory, ok = false)
            } catch (e: Throwable) { Log.e("Audia", "decode", e); say(R.string.err_decode, ok = false)
            } finally { loading = false }
        }
    }

    private fun nameOf(uri: Uri): String = try {
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    } catch (_: Exception) { null } ?: (uri.lastPathSegment ?: "audio")

    private fun computePeaks(p: Pcm, bins: Int): FloatArray {
        val n = p.frames
        val out = FloatArray(bins)
        var mx = 1f
        for (b in 0 until bins) {
            val a = (n.toLong() * b / bins).toInt()
            val z = max(a + 1, (n.toLong() * (b + 1) / bins).toInt())
            var m = 0
            val step = max(1, (z - a) / 64)
            var i = a
            while (i < z) {
                for (c in 0 until p.channels) m = max(m, abs(p.data[i * p.channels + c].toInt()))
                i += step
            }
            out[b] = m / 32768f
            if (out[b] > mx) mx = out[b]
        }
        if (mx < 1f) for (i in out.indices) out[i] /= max(mx, 0.05f)
        return out
    }

    private fun install(pcm: Pcm, name: String, pk: FloatArray) {
        releasePlayers()
        clearResults()
        audio = pcm; audioName = name; peaks = pk
        player = PcmPlayer(MemSource(pcm))
        loopOn = false; loopA = 0f; loopB = 1f; speed = 1f; positionSec = 0f
    }

    private fun clearResults() {
        midiJob?.cancel(); stemsJob?.cancel(); analyzeJob?.cancel()
        notes.clear(); undoStack.clear(); canUndo = false; selected = -1; midiDirty = false; synthStale = true
        post = null; midiSource = -1; redecodeJob?.cancel()
        stemsReady = false; stemMix?.close(); stemMix = null; stemPeaks = emptyList()
        analysis = null
    }

    private fun releasePlayers() {
        player?.release(); player = null
        midiPlayer?.release(); midiPlayer = null
        stemPlayer?.release(); stemPlayer = null
        playing = false; midiPlaying = false; stemPlaying = false
    }

    fun stopAllPlayback() { player?.pause(); midiPlayer?.pause(); stemPlayer?.pause() }

    // =============== Grabación ===============
    fun startRecording(): Boolean {
        val r = Recorder()
        if (!r.start()) { say(R.string.err_record, ok = false); return false }
        stopAllPlayback()
        recorder = r; recording = true; recSeconds = 0f
        return true
    }

    fun stopRecording() {
        val r = recorder ?: return
        recorder = null; recording = false
        val pcm = r.stop()
        if (pcm == null) { say(R.string.err_record_short, ok = false); return }
        val name = Saver.defaultName("Rec")
        viewModelScope.launch {
            val pk = withContext(Dispatchers.Default) { computePeaks(pcm, 1000) }
            install(pcm, name, pk)
        }
    }

    // =============== Reproductor de origen ===============
    fun togglePlay() {
        val p = player ?: return
        midiPlayer?.pause(); stemPlayer?.pause()
        if (p.isPlaying) p.pause() else p.play(p.position().let { if (it >= p.frames - 2) 0 else it })
    }

    fun seekFraction(f: Float) {
        val p = player ?: return
        p.seek((f.coerceIn(0f, 1f) * p.frames).toInt()); positionSec = p.position().toFloat() / p.rate
    }

    /** Solo actualiza el estado (mientras se arrastra el selector no se toca el reproductor). */
    fun updateLoop(on: Boolean, a: Float, b: Float) { loopOn = on; loopA = min(a, b); loopB = max(a, b) }

    /** Aplica el bucle al reproductor (una vez, al soltar). */
    fun applyLoop() {
        val p = player ?: return
        p.configureLoop(loopOn, (loopA * p.frames).toInt(), (loopB * p.frames).toInt())
    }

    fun configureLoop(on: Boolean, a: Float, b: Float) { updateLoop(on, a, b); applyLoop() }

    fun changeSpeed(v: Float) { speed = v; player?.changeSpeed(v) }

    // =============== MIDI ===============
    fun runMidi() {
        val pcm = audio ?: return
        val def = AudiaApp.models.selected(Catalog.MIDI) ?: return
        val path = AudiaApp.models.path(def)
        stopAllPlayback()
        midiJob?.cancel()
        midiJob = viewModelScope.launch {
            midiBusy = true; midiProgress = 0f; Ort.keepAlive = true
            try {
                val srcIdx = midiSource
                val src = withContext(Dispatchers.IO) { if (srcIdx >= 0 && stemsReady && srcIdx < stemFiles.size) readStem(srcIdx) else pcm }
                val x = withContext(Dispatchers.Default) { Resample.monoFloat(src, BasicPitch.RATE) }
                val po = withContext(Dispatchers.Default) { BasicPitch.infer(x, path, AudiaApp.prefs.accel) { midiProgress = it } }
                post = po
                val res = withContext(Dispatchers.Default) { BasicPitch.decode(po, midiParams) }
                notes.clear(); notes.addAll(res); undoStack.clear(); canUndo = false; selected = -1
                synthStale = true; midiDirty = res.isNotEmpty()
                if (res.isEmpty()) say(R.string.err_no_notes, ok = false) else { say(R.string.midi_done, res.size); resultTick++ }
            } catch (e: CancellationException) { throw e
            } catch (e: OutOfMemoryError) { Log.e("Audia", "midi OOM", e); say(R.string.err_memory, ok = false)
            } catch (e: Throwable) { Log.e("Audia", "midi", e); say(R.string.err_ai, ok = false)
            } finally { midiBusy = false; Ort.keepAlive = false; Ort.releaseMain() }
        }
    }

    private fun readStem(i: Int): Pcm {
        val sb = ByteBuffer.wrap(stemFiles[i].readBytes()).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val s = ShortArray(sb.remaining())
        sb.get(s)
        return Pcm(Stems.RATE, 2, s)
    }

    fun chooseMidiSource(i: Int) { if (!midiBusy) midiSource = i }

    /** Cambia los ajustes (sin recalcular todavía: eso lo hace [applyMidiParams] al soltar el control). */
    fun changeMidiParams(p: MidiParams) { midiParams = p }

    /** Vuelve a decodificar las notas con los ajustes actuales, sin repetir la IA. Lo anterior queda en "Deshacer". */
    fun applyMidiParams() {
        val po = post ?: return
        redecodeJob?.cancel()
        redecodeJob = viewModelScope.launch {
            delay(150)
            val res = withContext(Dispatchers.Default) { BasicPitch.decode(po, midiParams) }
            if (notes.isNotEmpty()) pushUndo()
            notes.clear(); notes.addAll(res); selected = -1; synthStale = true; midiDirty = res.isNotEmpty()
            if (res.isEmpty()) say(R.string.err_no_notes, ok = false)
        }
    }

    private fun pushUndo() { undoStack += notes.toList(); if (undoStack.size > 50) undoStack.removeAt(0); canUndo = true }
    private fun edited() { midiDirty = true; synthStale = true }

    fun select(i: Int) { selected = i }

    fun markMidiClean() { midiDirty = false }

    fun addNote(pitch: Int, startSec: Float) {
        pushUndo()
        val n = Note(pitch.coerceIn(21, 108), max(0f, startSec), max(0f, startSec) + 0.25f, 90)
        notes.add(n); selected = notes.lastIndex; edited()
    }

    fun deleteSelected() {
        if (selected !in notes.indices) return
        pushUndo(); notes.removeAt(selected); selected = -1; edited()
    }

    fun nudge(dt: Float, dp: Int) {
        val n = notes.getOrNull(selected) ?: return
        pushUndo()
        val s = max(0f, n.start + dt)
        val shift = s - n.start
        notes[selected] = n.copy(pitch = (n.pitch + dp).coerceIn(21, 108), start = s, end = n.end + shift); edited()
    }

    fun resize(dt: Float) {
        val n = notes.getOrNull(selected) ?: return
        pushUndo()
        notes[selected] = n.copy(end = max(n.start + 0.05f, n.end + dt)); edited()
    }

    fun undo() {
        if (undoStack.isEmpty()) return
        val prev = undoStack.removeAt(undoStack.lastIndex)
        notes.clear(); notes.addAll(prev); selected = -1; canUndo = undoStack.isNotEmpty(); edited()
    }

    fun toggleMidiPlay() {
        player?.pause(); stemPlayer?.pause()
        val cur = midiPlayer
        if (cur != null && cur.isPlaying) { cur.pause(); return }
        if (notes.isEmpty()) return
        viewModelScope.launch {
            val from = if (cur != null && !synthStale) cur.position() else (midiPosSec * Midi.SYNTH_RATE).toInt()
            if (cur == null || synthStale) {
                val snap = notes.toList()
                val pcm = withContext(Dispatchers.Default) { Midi.render(snap) }
                midiPlayer?.release()
                midiPlayer = PcmPlayer(MemSource(pcm)); synthStale = false
                midiPlayer?.let { it.configureLoop(midiLoop, 0, it.frames) }
            }
            midiPlayer?.play(if (from >= (midiPlayer?.frames ?: 0) - 2) 0 else from)
        }
    }

    fun seekMidi(sec: Float) { midiPlayer?.seek((sec * Midi.SYNTH_RATE).toInt()); midiPosSec = sec }

    /** Parar: pausa y vuelve al principio. */
    fun stopMidi() { midiPlayer?.pause(); midiPlayer?.seek(0); midiPosSec = 0f }

    /** Repetir todo el MIDI en bucle. */
    fun toggleMidiLoop() { midiLoop = !midiLoop; midiPlayer?.let { it.configureLoop(midiLoop, 0, it.frames) } }

    fun saveMidi(name: String) {
        val bytes = Midi.toBytes(notes.toList())
        viewModelScope.launch {
            exporting = true
            try {
                val clean = Saver.cleanName(name, Saver.defaultName("Audia"))
                val saved = withContext(Dispatchers.IO) { Saver.save(ctx, clean, "mid", "audio/midi") { fd -> FileOutputStream(fd).write(bytes) } }
                midiDirty = false
                say(R.string.saved_ok, saved, ok = true, toast = true)
            } catch (e: CancellationException) { throw e
            } catch (e: Throwable) { Log.e("Audia", "save midi", e); say(R.string.err_save, ok = false, toast = true)
            } finally { exporting = false }
        }
    }

    fun shareMidi() {
        val bytes = Midi.toBytes(notes.toList())
        viewModelScope.launch {
            try {
                val i = withContext(Dispatchers.IO) { Saver.shareIntent(ctx, "Audia", "mid", "audio/midi") { fd -> FileOutputStream(fd).write(bytes) } }
                ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e: CancellationException) { throw e
            } catch (e: Throwable) { Log.e("Audia", "share midi", e); say(R.string.err_save, ok = false) }
        }
    }

    // =============== Pistas ===============
    private fun stemDir() = File(ctx.cacheDir, "stems")

    /** Modo elegido para separar: 0 = completa (4 pistas, HTDemucs), 1 = karaoke (voz / instrumental, MDX-Net). */
    fun selectStemMode(m: Int) { if (!stemsBusy) stemMode = m }

    fun runStems() {
        val pcm = audio ?: return
        val karaoke = stemMode == 1
        val def = AudiaApp.models.selected(if (karaoke) Catalog.KARAOKE else Catalog.STEMS) ?: return
        val path = AudiaApp.models.path(def)
        stopAllPlayback()
        stemsReady = false; stemMix?.close(); stemMix = null; stemPlayer?.release(); stemPlayer = null; stemPeaks = emptyList()
        stemsJob?.cancel()
        stemsJob = viewModelScope.launch {
            Ort.keepAlive = true
            stemsBusy = true; stemsDone = 0; stemsElapsedSec = 0f
            val frames44 = (pcm.frames.toLong() * Stems.RATE / pcm.rate).toInt()
            stemsTotal = if (karaoke) Mdx.segments(frames44, def.mdx ?: return@launch) else Stems.segments(frames44)
            val t0 = System.nanoTime()
            try {
                val files = if (karaoke) Mdx.files(stemDir()) else Stems.files(stemDir())
                val frames = withContext(Dispatchers.Default) {
                    val st = Resample.convert(pcm, Stems.RATE, 2)
                    val prog = { d: Int, t: Int -> stemsDone = d; stemsTotal = t; stemsElapsedSec = (System.nanoTime() - t0) / 1e9f }
                    if (karaoke) Mdx.separate(st, def, path, AudiaApp.prefs.accel, stemDir(), prog)
                    else Stems.separate(st, path, AudiaApp.prefs.accel, stemDir(), prog)
                }
                val peaks = withContext(Dispatchers.IO) { Stems.peaks(files, frames, 1000) }
                stemsFrames = frames; stemFiles = files; stemKind = if (karaoke) 1 else 0; stemPeaks = peaks
                val mix = StemMixSource(files, frames)
                stemMix = mix; stemPlayer = PcmPlayer(mix); stemDurSec = frames.toFloat() / Stems.RATE
                for (i in 0 until 4) { stemGain[i] = 1f; stemMute[i] = false; stemSolo[i] = false }
                stemsReady = true
                say(R.string.stems_done); resultTick++
            } catch (e: CancellationException) { throw e
            } catch (e: OutOfMemoryError) { Log.e("Audia", "stems OOM", e); say(R.string.err_memory, ok = false)
            } catch (e: Throwable) { Log.e("Audia", "stems", e); say(R.string.err_ai, ok = false)
            } finally { stemsBusy = false; Ort.keepAlive = false; Ort.releaseMain() }
        }
    }

    fun stemChanged() {
        val m = stemMix ?: return
        for (i in 0 until m.count) { m.gain[i] = stemGain[i]; m.mute[i] = stemMute[i]; m.solo[i] = stemSolo[i] }
    }

    fun toggleStemPlay() {
        val p = stemPlayer ?: return
        player?.pause(); midiPlayer?.pause()
        if (p.isPlaying) p.pause() else p.play(p.position().let { if (it >= p.frames - 2) 0 else it })
    }

    fun seekStems(f: Float) {
        val p = stemPlayer ?: return
        p.seek((f.coerceIn(0f, 1f) * p.frames).toInt()); stemPosSec = p.position().toFloat() / p.rate
    }

    /** [index] = una pista (0..n-1); -1 = la mezcla tal como está en el mezclador. */
    fun saveStem(index: Int, name: String, fmt: Int, kbps: Int) {
        val base = stemMix ?: return
        val frames = stemsFrames
        val files = stemFiles
        viewModelScope.launch {
            exporting = true; exportProgress = 0f
            val src = StemMixSource(files, frames)
            try {
                if (index < 0) src.copySettingsFrom(base) else { for (i in 0 until src.count) { src.gain[i] = 1f; src.mute[i] = false; src.solo[i] = i == index } }
                val clean = Saver.cleanName(name, Saver.defaultName("Audia"))
                val saved = withContext(Dispatchers.IO) {
                    Saver.save(ctx, clean, Exporter.ext(fmt), Exporter.mime(fmt)) { fd -> Exporter.write(src, fmt, kbps, fd) { exportProgress = it } }
                }
                say(R.string.saved_ok, saved, ok = true, toast = true)
            } catch (e: CancellationException) { throw e
            } catch (e: Throwable) { Log.e("Audia", "save stem", e); say(R.string.err_save, ok = false, toast = true)
            } finally { src.close(); exporting = false }
        }
    }

    // =============== Guardar el audio de origen ===============
    fun saveAudio(name: String, fmt: Int, kbps: Int) {
        val pcm = audio ?: return
        viewModelScope.launch {
            exporting = true; exportProgress = 0f
            try {
                val clean = Saver.cleanName(name, Saver.defaultName("Audia"))
                val saved = withContext(Dispatchers.IO) {
                    Saver.save(ctx, clean, Exporter.ext(fmt), Exporter.mime(fmt)) { fd -> Exporter.write(MemSource(pcm), fmt, kbps, fd) { exportProgress = it } }
                }
                say(R.string.saved_ok, saved, ok = true, toast = true)
            } catch (e: CancellationException) { throw e
            } catch (e: Throwable) { Log.e("Audia", "save audio", e); say(R.string.err_save, ok = false, toast = true)
            } finally { exporting = false }
        }
    }

    // =============== Análisis ===============
    fun runAnalyze(major: String, minor: String) {
        val pcm = audio ?: return
        stopAllPlayback()
        analyzeJob?.cancel()
        analyzeJob = viewModelScope.launch {
            analyzing = true
            try {
                analysis = withContext(Dispatchers.Default) { Analyzer.analyze(Resample.monoFloat(pcm, BasicPitch.RATE), BasicPitch.RATE, major, minor) }
                resultTick++
            } catch (e: CancellationException) { throw e
            } catch (e: OutOfMemoryError) { say(R.string.err_memory, ok = false)
            } catch (e: Throwable) { Log.e("Audia", "analyze", e); say(R.string.err_ai, ok = false)
            } finally { analyzing = false }
        }
    }

    // =============== Cancelar ===============
    fun cancelJob() {
        if (midiBusy) { midiJob?.cancel(); Ort.cancelActive() }
        if (stemsBusy) { stemsJob?.cancel(); Ort.cancelActive() }
        if (analyzing) analyzeJob?.cancel()
        if (loading) loadJob?.cancel()
    }

    val busy: Boolean get() = midiBusy || stemsBusy || analyzing

    override fun onCleared() {
        releasePlayers()
        stemMix?.close()
        recorder?.stop()
        Ort.releaseAll()
    }
}

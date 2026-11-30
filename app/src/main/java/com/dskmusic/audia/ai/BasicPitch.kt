package com.dskmusic.audia.ai

import ai.onnxruntime.OrtException
import com.dskmusic.audia.midi.MidiParams
import com.dskmusic.audia.midi.Note
import com.dskmusic.audia.midi.NoteCleanup
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlin.coroutines.coroutineContext
import kotlin.math.max
import kotlin.math.min

/** Salida del modelo ya "desenvuelta": fotogramas de nota y de onset (n × 88). Se guarda para re-decodificar sin repetir la inferencia. */
class Posteriors(val frames: FloatArray, val onsets: FloatArray, val n: Int)

/**
 * Basic Pitch (Spotify, Apache-2.0) con ONNX Runtime. Entrada: audio mono 22 050 Hz en ventanas de 43 844 muestras
 * (solape de 30 fotogramas). Salidas verificadas: [onset 88, note 88, contour 264] (aquí se distinguen onset y note por dispersión).
 * El post-procesado es un port de basic_pitch/note_creation.py (output_to_notes_polyphonic, sin pitch bends).
 */
object BasicPitch {
    const val RATE = 22050
    private const val WIN = 43844
    private const val FFT_HOP = 256
    private const val OVERLAP_FRAMES = 30
    private const val HOP = WIN - OVERLAP_FRAMES * FFT_HOP   // 36 164
    private const val FRAMES_WIN = 172
    private const val KEEP = FRAMES_WIN - OVERLAP_FRAMES      // 142
    private const val PITCHES = 88
    private const val MIDI_OFFSET = 21
    private const val BATCH = 4

    private const val ENERGY_TOL = 11
    private val FPS = RATE.toFloat() / FFT_HOP

    /** Ejecuta el modelo sobre [x] (mono, 22 050 Hz) y devuelve las probabilidades de nota y onset. */
    suspend fun infer(x: FloatArray, modelPath: String, accel: Boolean, onProgress: (Float) -> Unit): Posteriors {
        val pad = OVERLAP_FRAMES * FFT_HOP / 2
        val total = x.size + pad
        val nWin = (total + HOP - 1) / HOP
        val tAll = System.nanoTime()
        val tSes = System.nanoTime()
        val session = Ort.main("basicpitch", modelPath, accel)
        Log.i("Audia", "basicpitch session ready in ${(System.nanoTime() - tSes) / 1_000_000} ms (accel=$accel)")
        val inName = session.inputNames.first()
        val onsetParts = ArrayList<FloatArray>()
        val noteParts = ArrayList<FloatArray>()
        var w = 0
        while (w < nWin) {
            coroutineContext.ensureActive()
            val b = min(BATCH, nWin - w)
            val data = FloatArray(b * WIN)
            for (k in 0 until b) {
                val start = (w + k) * HOP - pad       // posición en x (el relleno inicial son ceros)
                for (i in 0 until WIN) {
                    val xi = start + i
                    if (xi >= 0 && xi < x.size) data[k * WIN + i] = x[xi]
                }
            }
            val t = Ort.floats(data, b.toLong(), WIN.toLong(), 1L)
            try {
                val r = try { Ort.run(session, mapOf(inName to t)) } catch (e: OrtException) {
                    if (!coroutineContext.isActive) throw CancellationException("cancelled") else throw e
                }
                r.use { res ->
                    // Las dos salidas de 88 notas (se eligen por tamaño, no por posición; la de contorno mide 264):
                    // la "onset" es mucho más dispersa que la "note".
                    val two = (0 until session.outputNames.size).map { Ort.floatsOut(res, it) }.filter { it.size == b * FRAMES_WIN * PITCHES }
                    if (two.size != 2) error("unexpected Basic Pitch outputs: ${two.size}")
                    val a = two[0]
                    val c = two[1]
                    val (onset, note) = if (frac(a) <= frac(c)) a to c else c to a
                    for (k in 0 until b) {
                        onsetParts += unwrap(onset, k)
                        noteParts += unwrap(note, k)
                    }
                }
            } finally { t.close() }
            w += b
            onProgress(w.toFloat() / nWin)
        }
        val frames = (x.size.toDouble() / HOP * KEEP).toInt().coerceAtMost(onsetParts.size * KEEP)
        val onsets = FloatArray(frames * PITCHES)
        val notes = FloatArray(frames * PITCHES)
        for (f in 0 until frames) {
            val part = f / KEEP
            val j = f % KEEP
            System.arraycopy(onsetParts[part], j * PITCHES, onsets, f * PITCHES, PITCHES)
            System.arraycopy(noteParts[part], j * PITCHES, notes, f * PITCHES, PITCHES)
        }
        coroutineContext.ensureActive()
        Log.i("Audia", "basicpitch inference done: $frames frames, audio ${x.size / RATE} s, took ${(System.nanoTime() - tAll) / 1_000_000} ms")
        return Posteriors(notes, onsets, frames)
    }

    private fun frac(a: FloatArray): Float { var c = 0; for (v in a) if (v > 0.3f) c++; return c.toFloat() / a.size }

    /** Ventana [k] del lote → 142 fotogramas × 88 (se descartan 15 por cada lado). */
    private fun unwrap(out: FloatArray, k: Int): FloatArray {
        val res = FloatArray(KEEP * PITCHES)
        System.arraycopy(out, (k * FRAMES_WIN + OVERLAP_FRAMES / 2) * PITCHES, res, 0, KEEP * PITCHES)
        return res
    }

    /** Fotograma sin envolver → segundos: ventana w empieza en w*HOP muestras; dentro, j*256 (exacto, sin deriva). */
    private fun time(frame: Int): Float {
        val w = frame / KEEP
        val j = frame % KEEP
        return (w.toLong() * HOP + j.toLong() * FFT_HOP).toFloat() / RATE
    }

    /** Convierte las probabilidades en notas con los ajustes [p] (umbrales, longitud mínima) y la limpieza (melodía, armónicos). */
    fun decode(post: Posteriors, p: MidiParams): List<Note> {
        val frames = post.frames
        val onsetsIn = post.onsets
        val n = post.n
        val onsetT = p.onset
        val frameT = p.frame
        val minLen = max(1, Math.round(p.minLenMs / 1000f * FPS))
        if (n < 3) return emptyList()
        val P = PITCHES
        val onsets = inferOnsets(onsetsIn, frames, n)
        val rem = frames.copyOf()
        // Picos de onset (máximos locales estrictos en el tiempo), recorridos hacia atrás en el tiempo.
        val peakT = ArrayList<Int>()
        val peakF = ArrayList<Int>()
        for (t in n - 2 downTo 1) for (f in 0 until P) {
            val v = onsets[t * P + f]
            if (v >= onsetT && v > onsets[(t - 1) * P + f] && v > onsets[(t + 1) * P + f]) { peakT += t; peakF += f }
        }
        val events = ArrayList<IntArray>()      // start, end, pitch
        val amps = ArrayList<Float>()
        for (q in peakT.indices) {
            val s = peakT[q]; val f = peakF[q]
            if (s >= n - 1) continue
            var i = s + 1
            var k = 0
            while (i < n - 1 && k < ENERGY_TOL) {
                if (rem[i * P + f] < frameT) k++ else k = 0
                i++
            }
            i -= k
            if (i - s <= minLen) continue
            for (t in s until i) {
                rem[t * P + f] = 0f
                if (f < P - 1) rem[t * P + f + 1] = 0f
                if (f > 0) rem[t * P + f - 1] = 0f
            }
            events += intArrayOf(s, i, f + MIDI_OFFSET)
            var sum = 0f
            for (t in s until i) sum += frames[t * P + f]
            amps += sum / (i - s)
        }
        // "Melodia trick": notas sin onset a partir de la energía restante, de mayor a menor.
        val cand = ArrayList<Int>()
        for (idx in rem.indices) if (rem[idx] > frameT) cand += idx
        cand.sortByDescending { rem[it] }
        for (idx in cand) {
            if (rem[idx] <= frameT) continue
            val mid = idx / P
            val f = idx % P
            rem[idx] = 0f
            var i = mid + 1
            var k = 0
            while (i < n - 1 && k < ENERGY_TOL) {
                if (rem[i * P + f] < frameT) k++ else k = 0
                rem[i * P + f] = 0f
                if (f < P - 1) rem[i * P + f + 1] = 0f
                if (f > 0) rem[i * P + f - 1] = 0f
                i++
            }
            val end = i - 1 - k
            i = mid - 1
            k = 0
            while (i > 0 && k < ENERGY_TOL) {
                if (rem[i * P + f] < frameT) k++ else k = 0
                rem[i * P + f] = 0f
                if (f < P - 1) rem[i * P + f + 1] = 0f
                if (f > 0) rem[i * P + f - 1] = 0f
                i--
            }
            val start = i + 1 + k
            if (end - start <= minLen) continue
            events += intArrayOf(start, end, f + MIDI_OFFSET)
            var sum = 0f
            for (t in start until end) sum += frames[t * P + f]
            amps += sum / (end - start)
        }
        val raw = events.indices.map { q ->
            val e = events[q]
            Note(e[2], time(e[0]), time(e[1]), (amps[q] * 127f).toInt().coerceIn(30, 127))
        }
        return NoteCleanup.apply(raw, p)
    }

    /** get_infered_onsets (n_diff = 2): añade onsets deducidos de subidas bruscas de la energía de los fotogramas. */
    private fun inferOnsets(onsets: FloatArray, frames: FloatArray, n: Int): FloatArray {
        val P = PITCHES
        val diff = FloatArray(n * P)
        var maxDiff = 0f
        var maxOn = 0f
        for (v in onsets) if (v > maxOn) maxOn = v
        for (t in 2 until n) for (f in 0 until P) {
            val d1 = frames[t * P + f] - frames[(t - 1) * P + f]
            val d2 = frames[t * P + f] - frames[(t - 2) * P + f]
            val d = min(d1, d2).coerceAtLeast(0f)
            diff[t * P + f] = d
            if (d > maxDiff) maxDiff = d
        }
        if (maxDiff <= 0f) return onsets
        val out = onsets.copyOf()
        for (i in out.indices) out[i] = maxOf(onsets[i], maxOn * diff[i] / maxDiff)
        return out
    }
}

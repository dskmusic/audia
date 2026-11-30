package com.dskmusic.audia.ai

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtSession
import com.dskmusic.audia.midi.Note
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.nio.FloatBuffer
import java.util.Random
import kotlin.math.exp

/**
 * Compositor: Anticipatory Music Transformer (Stanford CRFM, Apache-2.0), modelo "small" de 128 M exportado a ONNX con caché KV.
 * Cada evento son 3 tokens (tiempo en centésimas de segundo, duración, nota = instrumento*128 + tono); se muestrea token a token.
 * Modo autorregresivo (sin controles). Tope: ventana de 1024 tokens ≈ 339 notas.
 * ponytail: sin ventana deslizante ni modo "acompañar"; añadir si hace falta más de ~340 notas.
 */
object Composer {
    const val MIN_SEC = 10
    const val MAX_SEC = 60
    const val MAX_EVENTS = 339

    private const val LAYERS = 12
    private const val HEADS = 12
    private const val HEAD_DIM = 64
    private const val MAX_TIME = 10_000
    private const val MAX_DUR = 1_000
    private const val DUR_OFF = MAX_TIME
    private const val NOTE_OFF = DUR_OFF + MAX_DUR
    private const val MAX_NOTE = 128 * 129
    private const val AUTOREGRESS = 55_026      // tras eventos (27 512), REST, controles (27 512) y SEPARATOR; vocabulario total 55 028

    /** Programas General MIDI permitidos por preset (sin batería: aquí las notas no llevan instrumento). */
    val PRESETS: List<IntArray> = listOf(
        intArrayOf(0),                       // piano
        intArrayOf(0, 33),                   // piano + bajo
        intArrayOf(25, 33),                  // guitarra + bajo
        intArrayOf(40, 41, 42, 43, 48),      // cuerdas
        intArrayOf(19, 33),                  // órgano + bajo
        intArrayOf(81, 38, 88),              // sintetizadores
        IntArray(128) { it },                // cualquiera
    )

    /** Tiempo aproximado por token (s) medido en PC con 4 hilos; el móvil va más lento, solo se usa para la barra. */
    const val EST_SEC = 0.12f

    suspend fun compose(
        modelPath: String, presetIndex: Int, seconds: Int, topP: Float, seed: Long,
        onProgress: (Float) -> Unit,
    ): List<Note> {
        val allowed = BooleanArray(MAX_NOTE)
        for (prog in PRESETS[presetIndex.coerceIn(PRESETS.indices)]) for (p in 21..108) allowed[prog * 128 + p] = true
        val session = Ort.main("composer", modelPath, accel = false)
        val rnd = Random(seed)
        val end = seconds * 100
        val kNames = List(LAYERS) { "past_k$it" }
        val vNames = List(LAYERS) { "past_v$it" }
        var result: OrtSession.Result? = null
        var empty: List<OnnxTensor>? = null

        fun step(tok: Int): FloatArray {
            val ids = OnnxTensor.createTensor(Ort.env, java.nio.LongBuffer.wrap(longArrayOf(tok.toLong())), longArrayOf(1, 1))
            try {
                val feed = HashMap<String, OnnxTensor>()
                feed["ids"] = ids
                val prev = result
                for (i in 0 until LAYERS) {
                    if (prev == null) {
                        val z = empty ?: List(2 * LAYERS) {
                            OnnxTensor.createTensor(Ort.env, FloatBuffer.allocate(0), longArrayOf(1, HEADS.toLong(), 0, HEAD_DIM.toLong()))
                        }.also { empty = it }
                        feed[kNames[i]] = z[2 * i]; feed[vNames[i]] = z[2 * i + 1]
                    } else {
                        feed[kNames[i]] = prev.get(1 + 2 * i) as OnnxTensor; feed[vNames[i]] = prev.get(2 + 2 * i) as OnnxTensor
                    }
                }
                val r = Ort.run(session, feed)
                prev?.close()               // la caché anterior ya se ha consumido
                result = r
                return Ort.floatsOut(r, 0)
            } finally { ids.close() }
        }

        try {
            val out = ArrayList<Note>()
            var lg = step(AUTOREGRESS)
            var cur = 0
            var events = 0
            while (events < MAX_EVENTS) {
                currentCoroutineContext().ensureActive()
                val t = pick(lg, 0, cur, MAX_TIME, null, topP, rnd)
                lg = step(t)
                val d = pick(lg, DUR_OFF, 0, MAX_DUR, null, topP, rnd)
                lg = step(DUR_OFF + d)
                val n = pick(lg, NOTE_OFF, 0, MAX_NOTE, allowed, topP, rnd)
                if (t >= end) break
                val start = t / 100f
                out += Note(n % 128, start, start + maxOf(d, 5) / 100f, 90)
                events++; cur = t
                onProgress(maxOf(events.toFloat() / MAX_EVENTS, t.toFloat() / end).coerceAtMost(1f))
                if (events < MAX_EVENTS) lg = step(NOTE_OFF + n)
            }
            return out
        } finally {
            result?.close(); empty?.forEach { it.close() }
        }
    }

    /** Muestrea el índice (relativo a [off]) entre [lo, hi) con top-p; [ok] filtra candidatos. */
    private fun pick(lg: FloatArray, off: Int, lo: Int, hi: Int, ok: BooleanArray?, topP: Float, rnd: Random): Int {
        var mx = Float.NEGATIVE_INFINITY
        for (i in lo until hi) if ((ok == null || ok[i]) && lg[off + i] > mx) mx = lg[off + i]
        val idx = ArrayList<Int>(hi - lo)
        val p = ArrayList<Float>(hi - lo)
        var sum = 0.0
        for (i in lo until hi) if (ok == null || ok[i]) { val e = exp((lg[off + i] - mx).toDouble()); idx += i; p += e.toFloat(); sum += e }
        if (idx.isEmpty()) return lo
        val order = idx.indices.sortedByDescending { p[it] }
        var acc = 0.0
        var keep = 0
        for (k in order) { acc += p[k] / sum; keep++; if (acc >= topP) break }
        var tot = 0.0
        for (j in 0 until keep) tot += p[order[j]]
        var r = rnd.nextDouble() * tot
        for (j in 0 until keep) { r -= p[order[j]]; if (r <= 0) return idx[order[j]] }
        return idx[order[keep - 1]]
    }
}

package com.dskmusic.audia.audio

import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Convierte un audio generado en un loop perfecto a un tempo concreto (los modelos generativos no obedecen el BPM al 100 %):
 * detecta el tempo real, lo estira en el tiempo sin cambiar el tono (WSOLA) al BPM pedido, recorta a compases exactos (4/4) y
 * cierra el empalme con un crossfade de potencia constante usando la cola que sobra, para que el final enlace con el principio.
 */
object LoopFit {
    const val RATE = 44100
    private const val XFADE_SEC = 0.25

    class Result(val pcm: Pcm, val detectedBpm: Double, val stretched: Boolean, val bars: Int)

    /** Duración en segundos de [bars] compases (4/4) a [bpm]. */
    fun barsSeconds(bars: Int, bpm: Int): Double = bars * 4 * 60.0 / bpm

    /** Compases entre los que se puede elegir para un tempo: el loop (más el margen para estirar y el crossfade) debe caber en los 30 s que se generan como máximo. */
    fun validBars(bpm: Int): List<Int> = listOf(1, 2, 4, 8).filter { barsSeconds(it, bpm) <= 22.0 }

    /** [src] estéreo a 44,1 kHz. */
    suspend fun fit(src: Pcm, targetBpm: Int, bars: Int): Result {
        val st = Resample.convert(src, RATE, 2)
        var pcm = st
        var stretched = false
        val mono = Resample.monoFloat(st, 22050)
        var detected = Analyzer.tempoOf(mono, 22050)
        if (detected > 0.0) {
            // El detector puede dar la mitad o el doble del tempo real: se toma el más cercano al pedido.
            val cand = listOf(detected / 2, detected, detected * 2).minByOrNull { abs(ln(it / targetBpm)) } ?: detected
            val ratio = cand / targetBpm            // longitud de salida / longitud de entrada
            if (abs(ratio - 1.0) > 0.005 && ratio in 0.7..1.4) { pcm = stretch(st, ratio); stretched = true }
            detected = cand
        }
        val barLen = barsSeconds(1, targetBpm) * RATE
        val avail = pcm.frames
        var b = bars
        var loopLen = (barLen * b).roundToInt()
        if (loopLen > avail) { b = maxOf(1, (avail / barLen).toInt()); loopLen = minOf(avail, (barLen * b).roundToInt()) }
        val out = closeLoop(pcm, loopLen)
        return Result(out, detected, stretched, b)
    }

    /** Loop sin tempo (efectos continuos: máquinas, lluvia, viento…): [seconds] de [src] con el final empalmado al principio. */
    suspend fun fitFree(src: Pcm, seconds: Double): Pcm {
        val st = Resample.convert(src, RATE, 2)
        val xf = (XFADE_SEC * RATE).toInt()
        // ponytail: sin buscar el mejor punto de corte; si un efecto no empalma bien, probar otra semilla.
        val len = minOf((seconds * RATE).toInt(), st.frames - xf).coerceAtLeast(RATE / 2)
        return closeLoop(st, minOf(len, st.frames))
    }

    /** Primeros [loopLen] fotogramas de [pcm] (estéreo 44,1 kHz) con crossfade de potencia constante usando la cola que sobra. */
    private fun closeLoop(pcm: Pcm, loopLen: Int): Pcm {
        val xf = (XFADE_SEC * RATE).toInt()
        val out = ShortArray(loopLen * 2)
        System.arraycopy(pcm.data, 0, out, 0, out.size)
        if (pcm.frames >= loopLen + xf) {
            // Los primeros xf fotogramas pasan de "lo que seguiría tras el final" a lo propio del principio.
            for (i in 0 until xf) {
                val g = i.toDouble() / xf
                val fin = sin(g * PI / 2)
                val fout = cos(g * PI / 2)
                for (c in 0 until 2) {
                    val v = pcm.data[i * 2 + c] * fin + pcm.data[(loopLen + i) * 2 + c] * fout
                    out[i * 2 + c] = Math.round(v).toInt().coerceIn(-32768, 32767).toShort()
                }
            }
        }
        return Pcm(RATE, 2, out)
    }

    /** Estira [p] (estéreo) a [ratio] × su duración, sin cambiar el tono. WSOLA con desfase común a los dos canales. */
    suspend fun stretch(p: Pcm, ratio: Double): Pcm {
        val n = p.frames
        val outLen = (n * ratio).toInt()
        val n2 = 2048
        val hs = n2 / 2
        val tol = 512
        val l = FloatArray(n) { p.data[it * 2] / 32768f }
        val r = FloatArray(n) { p.data[it * 2 + 1] / 32768f }
        val mono = FloatArray(n) { (l[it] + r[it]) * 0.5f }
        val win = FloatArray(n2) { (0.5 - 0.5 * cos(2.0 * PI * it / n2)).toFloat() }
        val oL = FloatArray(outLen + n2)
        val oR = FloatArray(outLen + n2)
        for (i in 0 until n2) { oL[i] += l[i] * win[i]; oR[i] += r[i] * win[i] }
        var prev = 0
        val frames = (outLen + hs - 1) / hs
        val ha = hs / ratio
        for (k in 1 until frames) {
            if (k and 15 == 0) coroutineContext.ensureActive()
            val nominal = (k * ha).roundToInt()
            val ref = min(prev + hs, n - hs)
            var lo = maxOf(0, nominal - tol)
            var hi = min(n - n2, nominal + tol)
            if (lo > hi) { lo = maxOf(0, n - n2); hi = lo }
            var best = lo
            var bs = -Double.MAX_VALUE
            var s = lo
            while (s <= hi) {
                var dot = 0.0
                var e = 1e-9
                var i = 0
                while (i < hs) { val c = mono[s + i]; dot += mono[ref + i] * c; e += c * c; i += 2 }
                val sc = dot / sqrt(e)
                if (sc > bs) { bs = sc; best = s }
                s += 2
            }
            prev = best
            val o = k * hs
            if (o + n2 > oL.size) break
            for (i in 0 until n2) { oL[o + i] += l[best + i] * win[i]; oR[o + i] += r[best + i] * win[i] }
        }
        val out = ShortArray(outLen * 2)
        for (i in 0 until outLen) {
            out[i * 2] = Math.round(oL[i] * 32767f).coerceIn(-32768, 32767).toShort()
            out[i * 2 + 1] = Math.round(oR[i] * 32767f).coerceIn(-32768, 32767).toShort()
        }
        return Pcm(RATE, 2, out)
    }
}

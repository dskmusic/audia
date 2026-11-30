package com.dskmusic.audia.audio

import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sin

/** Audio PCM de 16 bits intercalado (1 o 2 canales). */
class Pcm(val rate: Int, val channels: Int, val data: ShortArray) {
    val frames: Int get() = data.size / channels
    val seconds: Double get() = frames.toDouble() / rate
}

/** Origen de audio PCM por fotogramas (para reproducir y exportar sin tener todo en memoria). */
interface PcmSource {
    val rate: Int
    val channels: Int
    val frames: Int

    /** Lee hasta [n] fotogramas desde [start] en [out] (intercalado). Devuelve los leídos (0 = fin). */
    fun read(start: Int, out: ShortArray, n: Int): Int
}

class MemSource(private val pcm: Pcm) : PcmSource {
    override val rate get() = pcm.rate
    override val channels get() = pcm.channels
    override val frames get() = pcm.frames
    override fun read(start: Int, out: ShortArray, n: Int): Int {
        val c = min(n, frames - start)
        if (c <= 0 || start < 0) return 0
        System.arraycopy(pcm.data, start * channels, out, 0, c * channels)
        return c
    }
}

object Resample {
    private const val PHASES = 1024
    private const val ZERO_CROSSINGS = 12.0

    private fun clamp(v: Float): Short = Math.round(v).coerceIn(-32768, 32767).toShort()

    /** Cambia la frecuencia de muestreo (sinc con ventana de Hann) y el nº de canales (1 o 2). */
    suspend fun convert(src: Pcm, newRate: Int, outCh: Int): Pcm {
        val inCh = src.channels
        if (src.rate == newRate && inCh == outCh) return src
        val inFrames = src.frames
        val d = src.data
        if (src.rate == newRate) {
            val out = ShortArray(inFrames * outCh)
            for (i in 0 until inFrames) {
                if (outCh == 1) out[i] = ((d[i * 2].toInt() + d[i * 2 + 1].toInt()) / 2).toShort()
                else { out[i * 2] = d[i]; out[i * 2 + 1] = d[i] }
            }
            return Pcm(newRate, outCh, out)
        }
        val outFrames = (inFrames.toLong() * newRate / src.rate).toInt()
        val out = ShortArray(outFrames * outCh)
        val ratio = src.rate.toDouble() / newRate
        val fc = min(1.0, newRate.toDouble() / src.rate)
        val half = ceil(ZERO_CROSSINGS / fc).toInt()
        val taps = 2 * half
        // Tabla de pesos por fase fraccionaria (evita calcular senos por muestra).
        val tbl = FloatArray((PHASES + 1) * taps)
        for (p in 0..PHASES) {
            val frac = p.toDouble() / PHASES
            var sum = 0.0
            val tmp = DoubleArray(taps)
            for (k in 0 until taps) {
                val dd = (k - half + 1) - frac
                val x = dd * fc
                val s = if (abs(x) < 1e-9) 1.0 else sin(PI * x) / (PI * x)
                val w = 0.5 + 0.5 * cos(PI * dd / half)
                tmp[k] = s * w * fc
                sum += tmp[k]
            }
            for (k in 0 until taps) tbl[p * taps + k] = (tmp[k] / sum).toFloat()
        }
        for (i in 0 until outFrames) {
            if (i and 0xFFFF == 0) coroutineContext.ensureActive()
            val t = i * ratio
            var base = floor(t).toInt()
            var p = Math.round((t - base) * PHASES).toInt()
            if (p >= PHASES) { p = 0; base++ }
            val j0 = base - half + 1
            val o = p * taps
            var l = 0f
            var r = 0f
            for (k in 0 until taps) {
                val j = j0 + k
                if (j < 0 || j >= inFrames) continue
                val w = tbl[o + k]
                if (inCh == 1) l += w * d[j] else { l += w * d[j * 2]; r += w * d[j * 2 + 1] }
            }
            if (inCh == 1) r = l
            if (outCh == 1) out[i] = clamp((l + r) * 0.5f)
            else { out[i * 2] = clamp(l); out[i * 2 + 1] = clamp(r) }
        }
        return Pcm(newRate, outCh, out)
    }

    /** Mono en coma flotante (-1..1) a la frecuencia pedida. */
    suspend fun monoFloat(src: Pcm, rate: Int): FloatArray {
        val p = convert(src, rate, 1)
        return FloatArray(p.data.size) { p.data[it] / 32768f }
    }
}

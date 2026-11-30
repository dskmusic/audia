package com.dskmusic.audia.audio

import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/** FFT radix-2 en el sitio (re/im de tamaño n, potencia de 2). */
class Fft(private val n: Int) {
    private val cosT = FloatArray(n / 2) { cos(2.0 * PI * it / n).toFloat() }
    private val sinT = FloatArray(n / 2) { (-sin(2.0 * PI * it / n)).toFloat() }
    private val rev = IntArray(n).also { r ->
        val bits = Integer.numberOfTrailingZeros(n)
        for (i in 0 until n) r[i] = Integer.reverse(i) ushr (32 - bits)
    }

    fun transform(re: FloatArray, im: FloatArray) {
        for (i in 0 until n) {
            val j = rev[i]
            if (j > i) { val a = re[i]; re[i] = re[j]; re[j] = a; val b = im[i]; im[i] = im[j]; im[j] = b }
        }
        var size = 2
        while (size <= n) {
            val half = size / 2
            val step = n / size
            var start = 0
            while (start < n) {
                var k = 0
                for (j in start until start + half) {
                    val wr = cosT[k]; val wi = sinT[k]
                    val xr = re[j + half] * wr - im[j + half] * wi
                    val xi = re[j + half] * wi + im[j + half] * wr
                    re[j + half] = re[j] - xr; im[j + half] = im[j] - xi
                    re[j] += xr; im[j] += xi
                    k += step
                }
                start += size
            }
            size *= 2
        }
    }
}

data class Analysis(val bpm: Double, val key: String, val keyScore: Float)

/** BPM (flujo espectral + autocorrelación) y tonalidad (cromagrama + perfiles de Krumhansl). Sin modelos. */
object Analyzer {
    private val NAMES = listOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")
    private val MAJOR = floatArrayOf(6.35f, 2.23f, 3.48f, 2.33f, 4.38f, 4.09f, 2.52f, 5.19f, 2.39f, 3.66f, 2.29f, 2.88f)
    private val MINOR = floatArrayOf(6.33f, 2.68f, 3.52f, 5.38f, 2.60f, 3.53f, 2.54f, 4.75f, 3.98f, 2.69f, 3.34f, 3.17f)

    /** [x] mono a [sr] Hz (22 050 recomendado). [minorLabel] es el texto de "menor"/"minor". */
    suspend fun analyze(x: FloatArray, sr: Int, majorLabel: String, minorLabel: String): Analysis {
        val bpm = tempo(x, sr)
        val (key, score) = key(x, sr, majorLabel, minorLabel)
        return Analysis(bpm, key, score)
    }

    /** Solo el tempo (BPM; 0 si el audio es demasiado corto). */
    suspend fun tempoOf(x: FloatArray, sr: Int): Double = tempo(x, sr)

    private suspend fun tempo(x: FloatArray, sr: Int): Double {
        val n = 1024
        val hop = 512
        val frames = (x.size - n) / hop
        if (frames < 64) return 0.0
        val fft = Fft(n)
        val win = FloatArray(n) { (0.5 - 0.5 * cos(2.0 * PI * it / n)).toFloat() }
        val re = FloatArray(n)
        val im = FloatArray(n)
        val prev = FloatArray(257)
        val cur = FloatArray(257)
        val env = FloatArray(frames)
        for (f in 0 until frames) {
            if (f and 255 == 0) coroutineContext.ensureActive()
            for (i in 0 until n) { re[i] = x[f * hop + i] * win[i]; im[i] = 0f }
            fft.transform(re, im)
            var flux = 0f
            for (b in 1..256) {
                cur[b] = ln(1f + 100f * sqrt(re[b] * re[b] + im[b] * im[b]) / n)
                val d = cur[b] - prev[b]
                if (d > 0) flux += d
            }
            env[f] = flux
            System.arraycopy(cur, 0, prev, 0, 257)
        }
        // Quita la media local para resaltar los golpes.
        val w = 43
        val e2 = FloatArray(frames)
        var acc = 0f
        for (i in 0 until frames) {
            acc += env[i]
            if (i >= w) acc -= env[i - w]
            val m = acc / minOf(i + 1, w)
            e2[i] = max(0f, env[i] - m)
        }
        val fps = sr.toDouble() / hop
        var best = 0.0
        var bestScore = -1.0
        var bpm = 55.0
        while (bpm <= 210.0) {
            val lag = 60.0 * fps / bpm
            val li = lag.toInt()
            val fr = (lag - li).toFloat()
            var s = 0.0
            var i = 0
            while (i + li + 1 < frames) { s += e2[i] * (e2[i + li] * (1 - fr) + e2[i + li + 1] * fr); i++ }
            s /= (frames - li)
            val prior = exp(-0.5 * (log2(bpm / 120.0) / 0.9).let { it * it })  // preferencia suave por tempos cercanos a 120
            val score = s * prior
            if (score > bestScore) { bestScore = score; best = bpm }
            bpm += 0.25
        }
        return Math.round(best * 10.0) / 10.0
    }

    private suspend fun key(x: FloatArray, sr: Int, majorLabel: String, minorLabel: String): Pair<String, Float> {
        val n = 4096
        val frames = x.size / n
        if (frames < 2) return "—" to 0f
        val fft = Fft(n)
        val win = FloatArray(n) { (0.5 - 0.5 * cos(2.0 * PI * it / n)).toFloat() }
        val re = FloatArray(n)
        val im = FloatArray(n)
        val chroma = DoubleArray(12)
        val binPc = IntArray(n / 2) { b ->
            val f = b * sr.toDouble() / n
            if (f < 55.0 || f > 2000.0) -1 else (Math.round(12 * log2(f / 440.0) + 69).toInt() % 12 + 12) % 12
        }
        for (f in 0 until frames) {
            if (f and 63 == 0) coroutineContext.ensureActive()
            for (i in 0 until n) { re[i] = x[f * n + i] * win[i]; im[i] = 0f }
            fft.transform(re, im)
            for (b in 1 until n / 2) {
                val pc = binPc[b]
                if (pc >= 0) chroma[pc] += sqrt((re[b] * re[b] + im[b] * im[b]).toDouble())
            }
        }
        var bestCorr = -2.0
        var label = "—"
        var second = -2.0
        for (t in 0 until 12) {
            for (minor in 0..1) {
                val prof = if (minor == 0) MAJOR else MINOR
                val c = pearson(chroma, prof, t)
                if (c > bestCorr) { second = bestCorr; bestCorr = c; label = NAMES[t] + " " + (if (minor == 0) majorLabel else minorLabel) }
                else if (c > second) second = c
            }
        }
        return label to bestCorr.toFloat().coerceIn(0f, 1f)
    }

    private fun pearson(chroma: DoubleArray, prof: FloatArray, tonic: Int): Double {
        // perfil rotado: el grado 0 del perfil cae sobre la tónica
        var mx = 0.0; var my = 0.0
        for (i in 0 until 12) { mx += chroma[i]; my += prof[i] }
        mx /= 12; my /= 12
        var sxy = 0.0; var sxx = 0.0; var syy = 0.0
        for (i in 0 until 12) {
            val a = chroma[(i + tonic) % 12] - mx
            val b = prof[i] - my
            sxy += a * b; sxx += a * a; syy += b * b
        }
        return if (sxx <= 0.0 || syy <= 0.0) 0.0 else sxy / sqrt(sxx * syy)
    }
}

/**
 * FFT de cualquier tamaño n (Bluestein / chirp-z) apoyada en [Fft] de potencia de 2. Para n = 6144 (MDX-Net) usa 16384 puntos.
 * No es segura entre hilos (usa búferes internos).
 */
class BluesteinFft(private val n: Int) {
    private val m: Int = Integer.highestOneBit(2 * n - 1).let { if (it < 2 * n - 1) it shl 1 else it }
    private val fft = Fft(m)
    private val wr = FloatArray(n)
    private val wi = FloatArray(n)
    private val br = FloatArray(m)
    private val bi = FloatArray(m)
    private val ar = FloatArray(m)
    private val ai = FloatArray(m)

    init {
        for (k in 0 until n) {
            val ang = PI * ((k.toLong() * k) % (2L * n)).toDouble() / n   // k² mod 2n: evita perder precisión
            wr[k] = cos(ang).toFloat(); wi[k] = (-sin(ang)).toFloat()      // w[k] = exp(-iπk²/n)
        }
        br[0] = wr[0]; bi[0] = -wi[0]                                      // b = conj(w), simétrica
        for (k in 1 until n) { br[k] = wr[k]; bi[k] = -wi[k]; br[m - k] = wr[k]; bi[m - k] = -wi[k] }
        fft.transform(br, bi)
    }

    /** DFT directa en el sitio de (re, im), tamaño n. */
    fun forward(re: FloatArray, im: FloatArray) {
        for (k in 0 until n) { ar[k] = re[k] * wr[k] - im[k] * wi[k]; ai[k] = re[k] * wi[k] + im[k] * wr[k] }
        java.util.Arrays.fill(ar, n, m, 0f); java.util.Arrays.fill(ai, n, m, 0f)
        fft.transform(ar, ai)
        for (k in 0 until m) { val r = ar[k] * br[k] - ai[k] * bi[k]; val i = ar[k] * bi[k] + ai[k] * br[k]; ar[k] = r; ai[k] = i }
        for (k in 0 until m) ai[k] = -ai[k]            // IFFT = conj(FFT(conj(x))) / m
        fft.transform(ar, ai)
        val s = 1f / m
        for (k in 0 until n) {
            val cr = ar[k] * s; val ci = -ai[k] * s
            re[k] = cr * wr[k] - ci * wi[k]; im[k] = cr * wi[k] + ci * wr[k]
        }
    }

    /** DFT inversa en el sitio (con el factor 1/n). */
    fun inverse(re: FloatArray, im: FloatArray) {
        for (k in 0 until n) im[k] = -im[k]
        forward(re, im)
        val s = 1f / n
        for (k in 0 until n) { re[k] *= s; im[k] = -im[k] * s }
    }
}

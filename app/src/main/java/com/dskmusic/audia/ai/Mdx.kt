package com.dskmusic.audia.ai

import ai.onnxruntime.OrtException
import android.util.Log
import com.dskmusic.audia.audio.BluesteinFft
import com.dskmusic.audia.audio.Pcm
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import java.io.BufferedOutputStream
import java.io.File
import kotlin.coroutines.coroutineContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min

/**
 * Modo karaoke: separación voz / instrumental con modelos MDX-Net (UVR) en ONNX Runtime.
 * Pipeline (como el de KaraOK, verificado con audio real): STFT Hann periódica (n_fft 6144, hop 1024) sin normalizar,
 * entrada [1,4,dimF,256] = (L re, L im, R re, R im), salida igual; iSTFT con solape normalizado y ganancia "compensate".
 * Cada trozo de 256 fotogramas (262 144 muestras) se mezcla con el siguiente con solape del 25 % y ventana triangular.
 * El modelo devuelve la voz (9482, KARA) o el instrumental (Inst_*), según [MdxParams.output]; la otra pista es el residuo.
 */
object Mdx {
    const val RATE = 44100

    /** Archivos de salida: 0 = voz, 1 = instrumental (PCM de 16 bits estéreo 44,1 kHz). */
    fun files(dir: File) = listOf(File(dir, "mdx_vocals.pcm"), File(dir, "mdx_inst.pcm"))

    fun segments(frames: Int, p: MdxParams): Int {
        val chunk = p.hop * p.dimT
        val stride = chunk * 3 / 4
        return (frames + stride - 1) / stride
    }

    suspend fun separate(
        input: Pcm, def: ModelDef, modelPath: String, accel: Boolean, dir: File, onProgress: (done: Int, total: Int) -> Unit,
    ): Int {
        val p = def.mdx ?: error("not an MDX model")
        require(input.rate == RATE && input.channels == 2)
        dir.mkdirs()
        val outs = files(dir)
        outs.forEach { it.delete() }
        val n = input.frames
        val d = input.data
        val nFft = p.nFft
        val hop = p.hop
        val dimF = p.dimF
        val dimT = p.dimT
        val chunk = hop * dimT
        val stride = chunk * 3 / 4
        val nSeg = segments(n, p)
        val tSes = System.nanoTime()
        val session = Ort.main(def.id, modelPath, accel)
        Log.i("Audia", "mdx ${def.id} session ready in ${(System.nanoTime() - tSes) / 1_000_000} ms (accel=$accel)")
        val inName = session.inputNames.first()

        val fft = BluesteinFft(nFft)
        val win = FloatArray(nFft) { (0.5 - 0.5 * cos(2.0 * PI * it / nFft)).toFloat() }
        val tri = FloatArray(chunk) { if (it < chunk / 2) (it + 1).toFloat() else (chunk - it).toFloat() }
        val triMax = tri.max()
        for (i in tri.indices) tri[i] /= triMax

        val acc = arrayOf(FloatArray(chunk), FloatArray(chunk))   // salida del modelo mezclada (L, R)
        val wsum = FloatArray(chunk)
        val re = FloatArray(nFft)
        val im = FloatArray(nFft)
        val yl = FloatArray(chunk)                                 // iSTFT de este trozo
        val yr = FloatArray(chunk)
        val den = FloatArray(chunk)
        val writers = outs.map { BufferedOutputStream(it.outputStream(), 1 shl 16) }
        val half = nFft / 2
        try {
            for (seg in 0 until nSeg) {
                coroutineContext.ensureActive()
                val off = seg * stride
                val tSeg = System.nanoTime()
                // ---- STFT: dos canales reales por FFT compleja (L en la parte real, R en la imaginaria) ----
                val spec = FloatArray(4 * dimF * dimT)
                for (t in 0 until dimT) {
                    val start = off + t * hop - half
                    for (k in 0 until nFft) {
                        val idx = start + k
                        if (idx in 0 until n) { re[k] = d[idx * 2] / 32768f * win[k]; im[k] = d[idx * 2 + 1] / 32768f * win[k] }
                        else { re[k] = 0f; im[k] = 0f }
                    }
                    fft.forward(re, im)
                    for (f in 0 until dimF) {
                        val nk = if (f == 0) 0 else nFft - f
                        val zr = re[f]; val zi = im[f]; val wr = re[nk]; val wi = im[nk]
                        // X_L = (Z[k] + conj(Z[n-k])) / 2 ; X_R = (Z[k] - conj(Z[n-k])) / (2i)
                        spec[(0 * dimF + f) * dimT + t] = (zr + wr) * 0.5f
                        spec[(1 * dimF + f) * dimT + t] = (zi - wi) * 0.5f
                        spec[(2 * dimF + f) * dimT + t] = (zi + wi) * 0.5f
                        spec[(3 * dimF + f) * dimT + t] = (wr - zr) * 0.5f
                    }
                }
                coroutineContext.ensureActive()
                val tInf = System.nanoTime()
                val tensor = Ort.floats(spec, 1L, 4L, dimF.toLong(), dimT.toLong())
                val y = try {
                    val r = try { Ort.run(session, mapOf(inName to tensor)) } catch (e: OrtException) {
                        if (!coroutineContext.isActive) throw CancellationException("cancelled") else throw e
                    }
                    r.use { Ort.floatsOut(it, 0) }
                } finally { tensor.close() }
                val msInf = (System.nanoTime() - tInf) / 1_000_000
                // ---- iSTFT con solape normalizado dentro del trozo ----
                java.util.Arrays.fill(yl, 0f); java.util.Arrays.fill(yr, 0f); java.util.Arrays.fill(den, 0f)
                for (t in 0 until dimT) {
                    java.util.Arrays.fill(re, 0f); java.util.Arrays.fill(im, 0f)
                    // Z = Y_L + i Y_R con simetría hermítica (el bin 0 sin parte imaginaria)
                    re[0] = y[(0 * dimF + 0) * dimT + t]; im[0] = y[(2 * dimF + 0) * dimT + t]
                    for (f in 1 until dimF) {
                        val lr = y[(0 * dimF + f) * dimT + t]; val li = y[(1 * dimF + f) * dimT + t]
                        val rr = y[(2 * dimF + f) * dimT + t]; val ri = y[(3 * dimF + f) * dimT + t]
                        re[f] = lr - ri; im[f] = li + rr
                        re[nFft - f] = lr + ri; im[nFft - f] = -li + rr
                    }
                    fft.inverse(re, im)
                    val start = t * hop - half            // relativo al inicio del trozo
                    for (k in 0 until nFft) {
                        val i = start + k
                        if (i < 0 || i >= chunk) continue
                        if (off + i >= n) break
                        yl[i] += re[k] * win[k]; yr[i] += im[k] * win[k]
                        den[i] += win[k] * win[k]
                    }
                }
                val len = min(chunk, n - off)
                for (i in 0 until len) {
                    val dd = den[i]
                    if (dd > 1e-8f) {
                        val g = p.compensate / dd * tri[i]
                        acc[0][i] += yl[i] * g; acc[1][i] += yr[i] * g
                    }
                    wsum[i] += tri[i]
                }
                // ---- salida definitiva de los primeros "stride" fotogramas ----
                val last = seg == nSeg - 1
                val fin = if (last) len else min(stride, len)
                val vox = ByteArray(fin * 4)
                val inst = ByteArray(fin * 4)
                val voc = p.output == "vocals"
                for (i in 0 until fin) {
                    val w = wsum[i]
                    val ol = if (w > 0f) acc[0][i] / w else 0f
                    val orr = if (w > 0f) acc[1][i] / w else 0f
                    val dl = d[(off + i) * 2] / 32768f - ol       // el residuo es la otra pista
                    val dr = d[(off + i) * 2 + 1] / 32768f - orr
                    put(vox, i * 4, if (voc) ol else dl); put(vox, i * 4 + 2, if (voc) orr else dr)
                    put(inst, i * 4, if (voc) dl else ol); put(inst, i * 4 + 2, if (voc) dr else orr)
                }
                writers[0].write(vox, 0, fin * 4)
                writers[1].write(inst, 0, fin * 4)
                if (!last) {
                    for (a in acc) { System.arraycopy(a, stride, a, 0, chunk - stride); java.util.Arrays.fill(a, chunk - stride, chunk, 0f) }
                    System.arraycopy(wsum, stride, wsum, 0, chunk - stride); java.util.Arrays.fill(wsum, chunk - stride, chunk, 0f)
                }
                Log.i("Audia", "mdx ${def.id} segment ${seg + 1}/$nSeg: model $msInf ms, total ${(System.nanoTime() - tSeg) / 1_000_000} ms (audio ${n / RATE} s)")
                onProgress(seg + 1, nSeg)
            }
        } catch (e: Throwable) {
            writers.forEach { try { it.close() } catch (_: Exception) {} }
            outs.forEach { it.delete() }
            throw e
        }
        writers.forEach { it.close() }
        return n
    }

    private fun put(b: ByteArray, at: Int, v: Float) {
        val s = Math.round(v * 32767f).coerceIn(-32768, 32767)
        b[at] = s.toByte(); b[at + 1] = (s shr 8).toByte()
    }
}

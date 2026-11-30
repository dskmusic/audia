package com.dskmusic.audia.ai

import ai.onnxruntime.OrtException
import android.util.Log
import com.dskmusic.audia.audio.Pcm
import com.dskmusic.audia.audio.PcmSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import java.io.BufferedOutputStream
import java.io.File
import java.io.RandomAccessFile
import kotlin.coroutines.coroutineContext
import kotlin.math.min

/**
 * Separación de pistas con HTDemucs (ONNX de smank: STFT/iSTFT dentro del grafo).
 * Entrada [1,2,343980] (7,8 s a 44,1 kHz estéreo), salida [1,4,2,343980] = drums, bass, other, vocals.
 * Se trocea con solape del 25 % y ventana triangular (igual que demucs/apply.py) y cada pista se va escribiendo en un
 * archivo PCM de 16 bits en la caché, así no hay cuatro copias de la canción en RAM.
 */
object Stems {
    const val RATE = 44100
    const val SEG = 343980
    private const val STRIDE = (SEG * 3) / 4
    val NAMES = listOf("drums", "bass", "other", "vocals")

    fun files(dir: File) = NAMES.indices.map { File(dir, "stem_${NAMES[it]}.pcm") }

    /** Nº de trozos que se procesarán para [frames] fotogramas. */
    fun segments(frames: Int) = (frames + STRIDE - 1) / STRIDE

    /** [input] debe ser estéreo a 44,1 kHz. Escribe los cuatro archivos y devuelve los fotogramas. */
    suspend fun separate(input: Pcm, modelPath: String, accel: Boolean, dir: File, onProgress: (done: Int, total: Int) -> Unit): Int {
        require(input.rate == RATE && input.channels == 2)
        dir.mkdirs()
        val outs = files(dir)
        outs.forEach { it.delete() }
        val total = input.frames
        val nSeg = segments(total)
        val tSes = System.nanoTime()
        val session = Ort.main("htdemucs", modelPath, accel)
        Log.i("Audia", "htdemucs session ready in ${(System.nanoTime() - tSes) / 1_000_000} ms (accel=$accel)")
        val inName = session.inputNames.first()
        val weight = FloatArray(SEG) { if (it < SEG / 2) (it + 1).toFloat() else (SEG - it).toFloat() }
        val wMax = weight.max()
        for (i in weight.indices) weight[i] /= wMax
        val acc = Array(4 * 2) { FloatArray(SEG) }
        val wsum = FloatArray(SEG)
        val writers = outs.map { BufferedOutputStream(it.outputStream(), 1 shl 16) }
        val d = input.data
        try {
            for (n in 0 until nSeg) {
                coroutineContext.ensureActive()
                val off = n * STRIDE
                val len = min(SEG, total - off)
                val inp = FloatArray(2 * SEG)
                for (i in 0 until len) {
                    inp[i] = d[(off + i) * 2] / 32768f
                    inp[SEG + i] = d[(off + i) * 2 + 1] / 32768f
                }
                val tSeg = System.nanoTime()
                val t = Ort.floats(inp, 1L, 2L, SEG.toLong())
                val out = try {
                    val r = try { Ort.run(session, mapOf(inName to t)) } catch (e: OrtException) {
                        if (!coroutineContext.isActive) throw CancellationException("cancelled") else throw e
                    }
                    r.use { Ort.floatsOut(it, 0) }
                } finally { t.close() }
                for (s in 0 until 8) {
                    val a = acc[s]
                    val base = s * SEG
                    for (k in 0 until len) a[k] += weight[k] * out[base + k]
                }
                for (k in 0 until len) wsum[k] += weight[k]
                val last = n == nSeg - 1
                val fin = if (last) len else min(STRIDE, len)
                val buf = ByteArray(fin * 4)
                for (s in 0 until 4) {
                    val l = acc[s * 2]
                    val r = acc[s * 2 + 1]
                    for (k in 0 until fin) {
                        val w = wsum[k]
                        val vl = toShort(l[k] / w)
                        val vr = toShort(r[k] / w)
                        buf[k * 4] = vl.toByte(); buf[k * 4 + 1] = (vl.toInt() shr 8).toByte()
                        buf[k * 4 + 2] = vr.toByte(); buf[k * 4 + 3] = (vr.toInt() shr 8).toByte()
                    }
                    writers[s].write(buf, 0, fin * 4)
                }
                if (!last) { // desplaza la parte que aún espera al siguiente trozo
                    for (a in acc) { System.arraycopy(a, STRIDE, a, 0, SEG - STRIDE); java.util.Arrays.fill(a, SEG - STRIDE, SEG, 0f) }
                    System.arraycopy(wsum, STRIDE, wsum, 0, SEG - STRIDE); java.util.Arrays.fill(wsum, SEG - STRIDE, SEG, 0f)
                }
                Log.i("Audia", "htdemucs segment ${n + 1}/$nSeg: ${(System.nanoTime() - tSeg) / 1_000_000} ms (audio ${total / RATE} s)")
                onProgress(n + 1, nSeg)
            }
        } catch (e: Throwable) {
            writers.forEach { try { it.close() } catch (_: Exception) {} }
            outs.forEach { it.delete() }
            throw e
        }
        writers.forEach { it.close() }
        return total
    }

    private fun toShort(v: Float): Short = Math.round(v * 32767f).coerceIn(-32768, 32767).toShort()

    /** Picos (0..1) por pista para dibujar la forma de onda de cada una; se normalizan con el máximo de todas. */
    fun peaks(files: List<File>, frames: Int, bins: Int): List<FloatArray> {
        val all = files.map { f ->
            val pk = FloatArray(bins)
            RandomAccessFile(f, "r").use { raf ->
                val buf = ByteArray(16384 * 4)
                var frame = 0
                while (frame < frames) {
                    val m = min(16384, frames - frame)
                    raf.readFully(buf, 0, m * 4)
                    for (i in 0 until m) {
                        val l = Math.abs((buf[i * 4].toInt() and 0xFF) or (buf[i * 4 + 1].toInt() shl 8))
                        val r = Math.abs((buf[i * 4 + 2].toInt() and 0xFF) or (buf[i * 4 + 3].toInt() shl 8))
                        val b = ((frame + i).toLong() * bins / frames).toInt()
                        val v = (if (l > r) l else r).toFloat()
                        if (v > pk[b]) pk[b] = v
                    }
                    frame += m
                }
            }
            pk
        }
        var mx = 0f
        for (a in all) for (v in a) if (v > mx) mx = v
        val k = if (mx > 0f) 1f / mx else 1f
        return all.map { a -> FloatArray(a.size) { a[it] * k } }
    }
}

/** Mezcla en directo de las cuatro pistas desde sus archivos, con volumen, silencio y solo por pista. */
class StemMixSource(private val files: List<File>, override val frames: Int) : PcmSource {
    override val rate get() = Stems.RATE
    override val channels get() = 2
    /** Nº de pistas (4 en la separación completa, 2 en karaoke). */
    val count = files.size
    val gain = FloatArray(count) { 1f }
    val mute = BooleanArray(count)
    val solo = BooleanArray(count)
    private val raf = files.map { RandomAccessFile(it, "r") }
    private val tmp = ByteArray(8192 * 4)

    private fun eff(i: Int): Float {
        val anySolo = solo.any { it }
        return if (anySolo) (if (solo[i]) gain[i] else 0f) else if (mute[i]) 0f else gain[i]
    }

    @Synchronized override fun read(start: Int, out: ShortArray, n: Int): Int {
        val c = min(n, frames - start)
        if (c <= 0 || start < 0) return 0
        val acc = FloatArray(c * 2)
        for (s in 0 until count) {
            val g = eff(s)
            if (g <= 0f) continue
            val f = raf[s]
            f.seek(start.toLong() * 4)
            var done = 0
            while (done < c) {
                val m = min(c - done, tmp.size / 4)
                f.readFully(tmp, 0, m * 4)
                for (k in 0 until m * 2) {
                    val v = (tmp[k * 2].toInt() and 0xFF) or (tmp[k * 2 + 1].toInt() shl 8)
                    acc[done * 2 + k] += v.toShort() * g
                }
                done += m
            }
        }
        for (k in 0 until c * 2) out[k] = Math.round(acc[k]).coerceIn(-32768, 32767).toShort()
        return c
    }

    fun copySettingsFrom(o: StemMixSource) {
        for (i in 0 until count) { gain[i] = o.gain[i]; mute[i] = o.mute[i]; solo[i] = o.solo[i] }
    }

    fun close() { raf.forEach { try { it.close() } catch (_: Exception) {} } }
}

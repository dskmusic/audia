package com.dskmusic.audia.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log

/** Grabación mono 44,1 kHz de 16 bits con el micrófono (hay que tener RECORD_AUDIO concedido). */
class Recorder {
    private val rate = 44100
    private val maxFrames = rate * AudioDecoder.MAX_SECONDS
    @Volatile private var run = false
    private var thread: Thread? = null
    private var rec: AudioRecord? = null
    private var buf = ShortArray(rate * 30)
    @Volatile private var len = 0
    // Historial de niveles (pico de cada ~23 ms) para dibujar el medidor en vivo.
    private val hist = FloatArray(96)
    @Volatile private var histCount = 0

    /** Últimos 96 niveles (0..1), el más reciente al final. */
    fun levels(): FloatArray {
        val c = histCount
        return FloatArray(96) { i -> val idx = c - 96 + i; if (idx < 0) 0f else hist[idx % 96] }
    }

    val seconds: Float get() = len.toFloat() / rate

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (min <= 0) return false
        val r = try {
            AudioRecord(MediaRecorder.AudioSource.MIC, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, min * 4)
        } catch (e: Exception) { Log.e("Audia", "AudioRecord", e); return false }
        if (r.state != AudioRecord.STATE_INITIALIZED) { r.release(); return false }
        rec = r
        len = 0
        histCount = 0
        run = true
        r.startRecording()
        thread = Thread({
            val tmp = ShortArray(4096)
            while (run) {
                val n = r.read(tmp, 0, tmp.size)
                if (n <= 0) continue
                if (len + n > buf.size) buf = buf.copyOf(buf.size * 2)
                System.arraycopy(tmp, 0, buf, len, n)
                len += n
                var o = 0
                while (o < n) {
                    var m = 0
                    for (i in o until minOf(n, o + 1024)) m = maxOf(m, Math.abs(tmp[i].toInt()))
                    hist[histCount % 96] = m / 32768f
                    histCount++
                    o += 1024
                }
                if (len >= maxFrames) run = false
            }
        }, "audia-rec").also { it.start() }
        return true
    }

    /** Para la grabación y devuelve el audio (o null si no hay nada). */
    fun stop(): Pcm? {
        run = false
        try { thread?.join(1000) } catch (_: InterruptedException) {}
        rec?.let { try { it.stop() } catch (_: Exception) {}; it.release() }
        rec = null
        return if (len > rate / 4) Pcm(rate, 1, buf.copyOf(len)) else null
    }
}

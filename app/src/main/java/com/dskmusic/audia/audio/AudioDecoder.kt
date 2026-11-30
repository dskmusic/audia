package com.dskmusic.audia.audio

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import kotlinx.coroutines.ensureActive
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext

class AudioTooLongException : Exception()

/** Decodifica cualquier audio que entienda MediaCodec a PCM de 16 bits (nativo, 1 o 2 canales). */
object AudioDecoder {
    /** Límite de duración (la RAM manda: 10 min estéreo 44,1 kHz ≈ 106 MB). */
    const val MAX_SECONDS = 600

    suspend fun decode(ctx: Context, uri: Uri, onProgress: (Float) -> Unit = {}): Pcm {
        val ex = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            ex.setDataSource(ctx, uri, null)
            var track = -1
            var fmt: MediaFormat? = null
            for (i in 0 until ex.trackCount) {
                val f = ex.getTrackFormat(i)
                if (f.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) { track = i; fmt = f; break }
            }
            if (track < 0 || fmt == null) error("no audio track")
            ex.selectTrack(track)
            val mime = fmt.getString(MediaFormat.KEY_MIME)!!
            val durUs = if (fmt.containsKey(MediaFormat.KEY_DURATION)) fmt.getLong(MediaFormat.KEY_DURATION) else 0L
            var rate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var ch = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            if (durUs > MAX_SECONDS * 1_000_000L) throw AudioTooLongException()
            val c = MediaCodec.createDecoderByType(mime)
            codec = c
            c.configure(fmt, null, null, 0)
            c.start()

            var buf = ShortArray(if (durUs > 0) ((durUs / 1_000_000.0 * rate * ch).toInt() + 65536) else (1 shl 20))
            var len = 0
            var floatOut = false
            val info = MediaCodec.BufferInfo()
            var inDone = false
            var outDone = false
            while (!outDone) {
                coroutineContext.ensureActive()
                if (!inDone) {
                    val ii = c.dequeueInputBuffer(10_000)
                    if (ii >= 0) {
                        val ib = c.getInputBuffer(ii)!!
                        val n = ex.readSampleData(ib, 0)
                        if (n < 0) { c.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true }
                        else { c.queueInputBuffer(ii, 0, n, ex.sampleTime, 0); ex.advance() }
                    }
                }
                val oi = c.dequeueOutputBuffer(info, 10_000)
                when {
                    oi >= 0 -> {
                        val ob = c.getOutputBuffer(oi)!!
                        ob.position(info.offset); ob.limit(info.offset + info.size)
                        ob.order(ByteOrder.nativeOrder())
                        val n = if (floatOut) info.size / 4 else info.size / 2
                        if (len + n > buf.size) buf = buf.copyOf(maxOf(buf.size + buf.size / 2, len + n))
                        if (floatOut) {
                            val fb = ob.asFloatBuffer()
                            for (k in 0 until n) buf[len + k] = (fb.get().coerceIn(-1f, 1f) * 32767f).toInt().toShort()
                        } else ob.asShortBuffer().get(buf, len, n)
                        len += n
                        c.releaseOutputBuffer(oi, false)
                        if (len / ch > MAX_SECONDS.toLong() * rate) throw AudioTooLongException()
                        if (durUs > 0) onProgress((info.presentationTimeUs.toFloat() / durUs).coerceIn(0f, 1f))
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outDone = true
                    }
                    oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val nf = c.outputFormat
                        rate = nf.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        ch = nf.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        floatOut = nf.containsKey(MediaFormat.KEY_PCM_ENCODING) && nf.getInteger(MediaFormat.KEY_PCM_ENCODING) == 4 // ENCODING_PCM_FLOAT
                    }
                }
            }
            if (ch > 2) { // más de 2 canales: nos quedamos con los dos primeros
                val frames = len / ch
                val st = ShortArray(frames * 2)
                for (i in 0 until frames) { st[i * 2] = buf[i * ch]; st[i * 2 + 1] = buf[i * ch + 1] }
                return Pcm(rate, 2, st)
            }
            len -= len % ch
            if (len <= 0) error("empty")
            return Pcm(rate, ch, buf.copyOf(len))
        } finally {
            try { codec?.stop() } catch (_: Exception) {}
            codec?.release()
            ex.release()
        }
    }
}

package com.dskmusic.audia.audio

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import kotlinx.coroutines.ensureActive
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileDescriptor
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.coroutineContext
import kotlin.math.min

object Exporter {
    const val WAV = 0
    const val M4A = 1

    fun ext(fmt: Int) = if (fmt == M4A) "m4a" else "wav"
    fun mime(fmt: Int) = if (fmt == M4A) "audio/mp4" else "audio/wav"

    suspend fun write(src: PcmSource, fmt: Int, kbps: Int, fd: FileDescriptor, progress: (Float) -> Unit = {}) {
        if (fmt == M4A) m4a(src, kbps, fd, progress) else wav(src, fd, progress)
    }

    private fun le32(v: Int) = byteArrayOf(v.toByte(), (v shr 8).toByte(), (v shr 16).toByte(), (v shr 24).toByte())
    private fun le16(v: Int) = byteArrayOf(v.toByte(), (v shr 8).toByte())

    private suspend fun wav(src: PcmSource, fd: FileDescriptor, progress: (Float) -> Unit) {
        val ch = src.channels
        val dataBytes = src.frames.toLong() * ch * 2
        require(dataBytes < Int.MAX_VALUE - 64) { "too long for wav" }
        val out = BufferedOutputStream(FileOutputStream(fd), 1 shl 16)
        out.write("RIFF".toByteArray()); out.write(le32((36 + dataBytes).toInt())); out.write("WAVEfmt ".toByteArray())
        out.write(le32(16)); out.write(le16(1)); out.write(le16(ch)); out.write(le32(src.rate))
        out.write(le32(src.rate * ch * 2)); out.write(le16(ch * 2)); out.write(le16(16))
        out.write("data".toByteArray()); out.write(le32(dataBytes.toInt()))
        val chunk = 8192
        val pcm = ShortArray(chunk * ch)
        val bytes = ByteArray(chunk * ch * 2)
        var pos = 0
        while (pos < src.frames) {
            coroutineContext.ensureActive()
            val n = src.read(pos, pcm, min(chunk, src.frames - pos))
            if (n <= 0) break
            ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(pcm, 0, n * ch)
            out.write(bytes, 0, n * ch * 2)
            pos += n
            progress(pos.toFloat() / src.frames)
        }
        out.flush()
    }

    private suspend fun m4a(src: PcmSource, kbps: Int, fd: FileDescriptor, progress: (Float) -> Unit) {
        val mimeAac = MediaFormat.MIMETYPE_AUDIO_AAC
        val fmt = MediaFormat.createAudioFormat(mimeAac, src.rate, src.channels)
        fmt.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
        fmt.setInteger(MediaFormat.KEY_BIT_RATE, kbps * 1000)
        fmt.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 64 * 1024)
        val codec = MediaCodec.createEncoderByType(mimeAac)
        codec.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
        val muxer = MediaMuxer(fd, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var track = -1
        var started = false
        try {
            val info = MediaCodec.BufferInfo()
            val chunk = 2048
            val pcm = ShortArray(chunk * src.channels)
            var pos = 0
            var inDone = false
            var outDone = false
            while (!outDone) {
                coroutineContext.ensureActive()
                if (!inDone) {
                    val ii = codec.dequeueInputBuffer(10_000)
                    if (ii >= 0) {
                        val ib = codec.getInputBuffer(ii)!!
                        ib.clear()
                        val maxFrames = ib.capacity() / (2 * src.channels)
                        val n = if (pos < src.frames) src.read(pos, pcm, min(chunk, maxFrames)) else 0
                        val pts = pos.toLong() * 1_000_000L / src.rate
                        if (n <= 0) { codec.queueInputBuffer(ii, 0, 0, pts, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true }
                        else {
                            ib.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(pcm, 0, n * src.channels)
                            codec.queueInputBuffer(ii, 0, n * src.channels * 2, pts, 0)
                            pos += n
                            progress(pos.toFloat() / src.frames)
                        }
                    }
                }
                var oi = codec.dequeueOutputBuffer(info, 10_000)
                while (oi != MediaCodec.INFO_TRY_AGAIN_LATER) {
                    if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        track = muxer.addTrack(codec.outputFormat); muxer.start(); started = true
                    } else if (oi >= 0) {
                        val ob = codec.getOutputBuffer(oi)!!
                        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                        if (info.size > 0 && started) {
                            ob.position(info.offset); ob.limit(info.offset + info.size)
                            muxer.writeSampleData(track, ob, info)
                        }
                        codec.releaseOutputBuffer(oi, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) { outDone = true; break }
                    }
                    oi = codec.dequeueOutputBuffer(info, 0)
                }
            }
        } finally {
            try { codec.stop() } catch (_: Exception) {}
            codec.release()
            try { if (started) muxer.stop() } catch (_: Exception) {}
            muxer.release()
        }
    }
}

/** Guardado en Music/Audia por MediaStore (sin permisos desde Android 10) y compartir con FileProvider. */
object Saver {
    private const val DIR = "Audia"

    /** Nombre por defecto: prefijo, [tag] opcional (p. ej. la descripción usada al generar, limpia y corta) y fecha y hora. */
    fun defaultName(prefix: String, tag: String = ""): String {
        val t = tag.replace(Regex("[^\\p{L}\\p{N}]+"), "_").trim('_').take(40).trim('_')
        return prefix + (if (t.isEmpty()) "" else "_$t") + "_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
    }

    fun cleanName(n: String, fallback: String): String {
        val c = n.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().trim('.')
        return c.ifEmpty { fallback }.take(80)
    }

    /** Crea el archivo y deja que [write] lo rellene. Devuelve el nombre final o lanza si falla (borrando lo escrito). */
    suspend fun save(ctx: Context, name: String, ext: String, mime: String, write: suspend (FileDescriptor) -> Unit): String {
        val display = "$name.$ext"
        if (Build.VERSION.SDK_INT >= 29) {
            val cv = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, display)
                put(MediaStore.Audio.Media.MIME_TYPE, mime)
                put(MediaStore.Audio.Media.RELATIVE_PATH, Environment.DIRECTORY_MUSIC + "/" + DIR)
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            }
            val uri = ctx.contentResolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, cv) ?: error("insert")
            try {
                (ctx.contentResolver.openFileDescriptor(uri, "rw") ?: error("fd")).use { write(it.fileDescriptor) }
                ctx.contentResolver.update(uri, ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }, null, null)
            } catch (e: Exception) { ctx.contentResolver.delete(uri, null, null); throw e }
            return display
        }
        @Suppress("DEPRECATION")
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC), DIR).apply { mkdirs() }
        var f = File(dir, display)
        var k = 1
        while (f.exists()) { f = File(dir, "$name ($k).$ext"); k++ }
        try { RandomAccessFile(f, "rw").use { write(it.fd) } } catch (e: Exception) { f.delete(); throw e }
        MediaScannerConnection.scanFile(ctx, arrayOf(f.path), arrayOf(mime), null)
        return f.name
    }

    /** Escribe en la caché y devuelve el intent de compartir. */
    suspend fun shareIntent(ctx: Context, name: String, ext: String, mime: String, write: suspend (FileDescriptor) -> Unit): Intent {
        val dir = File(ctx.cacheDir, "shared").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
        val f = File(dir, "$name.$ext")
        try { RandomAccessFile(f, "rw").use { write(it.fd) } } catch (e: Exception) { f.delete(); throw e }
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", f)
        return Intent.createChooser(
            Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null,
        )
    }
}

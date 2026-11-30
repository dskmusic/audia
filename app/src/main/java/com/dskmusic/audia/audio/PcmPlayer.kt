package com.dskmusic.audia.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.PlaybackParams
import android.util.Log
import kotlin.math.max
import kotlin.math.min

/** Reproductor por AudioTrack en streaming: reproduce cualquier [PcmSource] (con bucle de región y velocidad sin cambiar el tono). */
class PcmPlayer(private val src: PcmSource) {
    @Volatile private var loop = false
    @Volatile private var loopStart = 0
    @Volatile private var loopEnd = 0
    @Volatile var speed = 1f
        private set
    @Volatile private var run = false
    @Volatile private var track: AudioTrack? = null
    private var thread: Thread? = null
    @Volatile private var cursor = 0
    @Volatile private var written = 0L
    @Volatile private var startFrame = 0
    @Volatile private var stoppedPos = 0

    val isPlaying: Boolean get() = run
    val frames: Int get() = src.frames
    val rate: Int get() = src.rate

    /** Posición actual en fotogramas. */
    fun position(): Int {
        if (!run) return stoppedPos
        val t = track ?: return stoppedPos
        val head = try { t.playbackHeadPosition.toLong() and 0xFFFFFFFFL } catch (_: Exception) { 0L }
        var lin = startFrame + head
        if (loop && loopEnd > loopStart && lin >= loopEnd) lin = loopStart + (lin - loopEnd) % (loopEnd - loopStart)
        return min(lin, (src.frames - 1).toLong()).toInt().coerceAtLeast(0)
    }

    @Synchronized fun play(from: Int) {
        stopInternal()
        startFrame = if (from in 0 until src.frames) from else 0
        cursor = startFrame
        written = 0
        val chMask = if (src.channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
        val minBuf = AudioTrack.getMinBufferSize(src.rate, chMask, AudioFormat.ENCODING_PCM_16BIT)
        val size = max(minBuf, src.rate * src.channels * 2 / 5)
        val t = try {
            AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(src.rate).setChannelMask(chMask).build())
                .setBufferSizeInBytes(size)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        } catch (e: Exception) { Log.e("Audia", "AudioTrack", e); return }
        track = t
        applySpeed(t)
        run = true
        t.play()
        thread = Thread({ pump(t) }, "audia-player").also { it.start() }
    }

    private fun applySpeed(t: AudioTrack) {
        try { t.playbackParams = PlaybackParams().setSpeed(speed).setPitch(1f) } catch (e: Exception) { Log.e("Audia", "playbackParams", e) }
    }

    private fun pump(t: AudioTrack) {
        val chunk = 4096
        val buf = ShortArray(chunk * src.channels)
        var ended = false
        try {
            while (run) {
                val looping = loop && loopEnd > loopStart
                val end = if (looping) min(loopEnd, src.frames) else src.frames
                if (looping && cursor >= end) cursor = loopStart
                val want = min(chunk, end - cursor)
                if (want <= 0) { ended = true; break }
                val n = src.read(cursor, buf, want)
                if (n <= 0) { ended = true; break }
                var off = 0
                val total = n * src.channels
                while (off < total && run) {
                    val w = t.write(buf, off, total - off)
                    if (w < 0) { run = false; break }
                    off += w
                }
                cursor += n
                written += n
            }
            if (ended && run) { // esperar a que suene lo ya escrito
                while (run && (t.playbackHeadPosition.toLong() and 0xFFFFFFFFL) < written) Thread.sleep(20)
                if (run) { run = false; stoppedPos = 0 }
            }
        } catch (e: Exception) { Log.e("Audia", "player", e); run = false }
    }

    private fun stopInternal() {
        run = false
        thread?.let { try { it.join(800) } catch (_: InterruptedException) {} }
        thread = null
        track?.let { try { it.pause(); it.flush() } catch (_: Exception) {}; try { it.release() } catch (_: Exception) {} }
        track = null
    }

    @Synchronized fun pause() {
        if (!run) return
        stoppedPos = position()
        stopInternal()
    }

    @Synchronized fun seek(frame: Int) {
        val f = frame.coerceIn(0, max(0, src.frames - 1))
        if (run) play(f) else stoppedPos = f
    }

    @Synchronized fun configureLoop(on: Boolean, start: Int, end: Int) {
        val was = run
        val p = position()
        loop = on; loopStart = start.coerceAtLeast(0); loopEnd = end
        if (was) play(p)
    }

    fun changeSpeed(v: Float) {
        speed = v
        track?.let { applySpeed(it) }
    }

    @Synchronized fun release() { stoppedPos = if (run) position() else stoppedPos; stopInternal() }
}

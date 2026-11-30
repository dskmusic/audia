package com.dskmusic.audia.midi

import com.dskmusic.audia.audio.Pcm
import java.io.ByteArrayOutputStream
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin

/** Nota: tono MIDI (21..108), inicio/fin en segundos y velocidad (1..127). */
data class Note(val pitch: Int, val start: Float, val end: Float, val vel: Int)

object Midi {
    private const val TPQ = 480
    private const val BPM = 120
    private const val TICKS_PER_SEC = TPQ * BPM / 60.0   // 960

    /** Archivo MIDI estándar (formato 0, un track, 120 BPM fijos; el tiempo en segundos se conserva). */
    fun toBytes(notes: List<Note>): ByteArray {
        class Ev(val tick: Long, val order: Int, val bytes: ByteArray)
        val evs = ArrayList<Ev>()
        for (n in notes) {
            val a = Math.round(n.start * TICKS_PER_SEC)
            val b = maxOf(a + 1, Math.round(n.end * TICKS_PER_SEC))
            evs += Ev(a, 1, byteArrayOf(0x90.toByte(), n.pitch.toByte(), n.vel.coerceIn(1, 127).toByte()))
            evs += Ev(b, 0, byteArrayOf(0x80.toByte(), n.pitch.toByte(), 0))
        }
        evs.sortWith(compareBy<Ev>({ it.tick }, { it.order }))
        val tr = ByteArrayOutputStream()
        tr.write(byteArrayOf(0, 0xFF.toByte(), 0x51, 3, 0x07, 0xA1.toByte(), 0x20))   // tempo 500000 µs = 120 BPM
        tr.write(byteArrayOf(0, 0xC0.toByte(), 0))                                    // piano
        var last = 0L
        for (e in evs) { writeVlq(tr, e.tick - last); tr.write(e.bytes); last = e.tick }
        tr.write(byteArrayOf(0, 0xFF.toByte(), 0x2F, 0))
        val t = tr.toByteArray()
        val out = ByteArrayOutputStream()
        out.write("MThd".toByteArray()); out.write(byteArrayOf(0, 0, 0, 6, 0, 0, 0, 1, (TPQ shr 8).toByte(), TPQ.toByte()))
        out.write("MTrk".toByteArray())
        out.write(byteArrayOf((t.size shr 24).toByte(), (t.size shr 16).toByte(), (t.size shr 8).toByte(), t.size.toByte()))
        out.write(t)
        return out.toByteArray()
    }

    private fun writeVlq(o: ByteArrayOutputStream, v: Long) {
        var x = v
        val stack = ArrayList<Int>()
        stack += (x and 0x7F).toInt()
        x = x shr 7
        while (x > 0) { stack += ((x and 0x7F) or 0x80).toInt(); x = x shr 7 }
        for (i in stack.indices.reversed()) o.write(stack[i])
    }

    const val SYNTH_RATE = 22050

    /** Sintetizador sencillo (3 armónicos con envolvente) para escuchar las notas. Mono 22 050 Hz. */
    fun render(notes: List<Note>): Pcm {
        val total = (((notes.maxOfOrNull { it.end } ?: 0f) + 0.5f) * SYNTH_RATE).toInt().coerceAtLeast(SYNTH_RATE / 2)
        val mix = FloatArray(total)
        for (n in notes) {
            val f = 440.0 * 2.0.pow((n.pitch - 69) / 12.0)
            val s0 = (n.start * SYNTH_RATE).toInt().coerceIn(0, total - 1)
            val dur = ((n.end - n.start) * SYNTH_RATE).toInt().coerceAtLeast(SYNTH_RATE / 20)
            val rel = SYNTH_RATE / 15
            val amp = 0.25f * (n.vel / 127f)
            val w = 2.0 * PI * f / SYNTH_RATE
            for (i in 0 until dur + rel) {
                val idx = s0 + i
                if (idx >= total) break
                val att = if (i < 110) i / 110f else 1f
                val dec = exp(-i / (SYNTH_RATE * 0.9)).toFloat() * 0.7f + 0.3f
                val relv = if (i > dur) 1f - (i - dur).toFloat() / rel else 1f
                val ph = w * i
                mix[idx] += amp * att * dec * relv * (sin(ph) + 0.4f * sin(2 * ph) + 0.2f * sin(3 * ph)).toFloat()
            }
        }
        var peak = 0f
        for (v in mix) peak = maxOf(peak, kotlin.math.abs(v))
        val g = if (peak > 0.95f) 0.95f / peak else 1f
        return Pcm(SYNTH_RATE, 1, ShortArray(total) { (mix[it] * g * 32767f).toInt().coerceIn(-32768, 32767).toShort() })
    }
}

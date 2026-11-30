package com.dskmusic.audia.midi

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Ajustes de la detección de notas. [sensitivity] 0..1 gobierna los umbrales de Basic Pitch:
 * 0,5 = los valores por defecto del modelo (onset 0,5; nota 0,3); más sensibilidad = más notas (y más falsas).
 */
data class MidiParams(
    val sensitivity: Float = 0.5f,
    val minLenMs: Float = 127.7f,
    val melody: Boolean = false,
    val dropGhosts: Boolean = true,
) {
    val onset: Float get() = 0.8f - 0.6f * sensitivity
    val frame: Float get() = 0.5f - 0.4f * sensitivity
}

/** Limpieza de las notas detectadas: modo melodía (una nota a la vez), armónicos fantasma y notas cortadas. */
object NoteCleanup {
    fun apply(raw: List<Note>, p: MidiParams): List<Note> {
        var n = raw
        if (p.melody) n = monophonic(n, p.minLenMs / 1000f)
        else if (p.dropGhosts) n = dropGhosts(n)
        n = mergeSamePitch(n, 0.06f)
        return n.sortedWith(compareBy({ it.start }, { it.pitch }))
    }

    /** Solo una nota a la vez: en cada instante gana la de más energía (velocidad) y, a igualdad, la más larga. */
    fun monophonic(notes: List<Note>, minLenSec: Float): List<Note> {
        if (notes.isEmpty()) return notes
        val sorted = notes.sortedBy { it.start }
        val times = notes.flatMap { listOf(it.start, it.end) }.distinct().sorted()
        val active = ArrayList<Note>()
        val segs = ArrayList<Note>()
        var idx = 0
        for (k in 0 until times.size - 1) {
            val t0 = times[k]
            val t1 = times[k + 1]
            while (idx < sorted.size && sorted[idx].start <= t0) { active += sorted[idx]; idx++ }
            active.removeAll { it.end <= t0 }
            val best = active.maxWithOrNull(compareBy<Note>({ it.vel }, { it.end - it.start })) ?: continue
            val last = segs.lastOrNull()
            if (last != null && last.pitch == best.pitch && abs(last.end - t0) < 1e-4f) segs[segs.lastIndex] = last.copy(end = t1, vel = max(last.vel, best.vel))
            else segs += Note(best.pitch, t0, t1, best.vel)
        }
        return segs.filter { it.end - it.start >= minLenSec }
    }

    /**
     * Quita las notas "fantasma": una octava (12), octava+quinta (19) o dos octavas (24) por encima de otra nota
     * que suena a la vez, bastante más fuerte, y que casi coincide con ella en el tiempo (son armónicos, no notas).
     */
    fun dropGhosts(notes: List<Note>): List<Note> {
        val s = notes.sortedBy { it.start }
        val keep = BooleanArray(s.size) { true }
        for (i in s.indices) {
            val a = s[i]
            val dur = a.end - a.start
            for (j in s.indices) {
                if (j == i) continue
                val b = s[j]
                if (b.start >= a.end) break
                if (b.end <= a.start) continue
                val d = a.pitch - b.pitch
                if ((d == 12 || d == 19 || d == 24) && b.vel >= a.vel * 1.25f) {
                    val overlap = min(a.end, b.end) - max(a.start, b.start)
                    if (overlap >= 0.6f * dur) { keep[i] = false; break }
                }
            }
        }
        return s.filterIndexed { i, _ -> keep[i] }
    }

    /** Une dos notas seguidas del mismo tono separadas por un hueco diminuto (la detección las corta a veces). */
    fun mergeSamePitch(notes: List<Note>, gapSec: Float): List<Note> {
        val out = ArrayList<Note>()
        for ((_, group) in notes.groupBy { it.pitch }) {
            var cur: Note? = null
            for (n in group.sortedBy { it.start }) {
                val c = cur
                if (c != null && n.start - c.end <= gapSec) cur = c.copy(end = max(c.end, n.end), vel = max(c.vel, n.vel))
                else { if (c != null) out += c; cur = n }
            }
            cur?.let { out += it }
        }
        return out
    }
}

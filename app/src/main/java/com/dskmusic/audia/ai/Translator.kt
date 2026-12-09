package com.dskmusic.audia.ai

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtSession
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.nio.FloatBuffer
import java.text.Normalizer

/**
 * Traducción es→en de la descripción antes de generar (los modelos de audio entienden mejor el inglés).
 * Opus-MT es-en (Helsinki-NLP, CC-BY-4.0; export ONNX int8 de Xenova): codificador + decodificador "merged", decodificación voraz.
 * Tokenizador SentencePiece (unigram) propio: piezas y puntuaciones de source.spm, ids de vocab.json.
 */
object Translator {
    private val ES_WORDS = setOf(
        "el", "la", "los", "las", "un", "una", "unos", "unas", "del", "de", "que", "con", "para", "por", "sobre", "se", "al", "es", "muy",
        "sin", "entre", "desde", "hacia", "y", "en", "lejos", "cerca", "pero", "sus", "mientras", "cuando",
        "fuerte", "suave", "lento", "rápido", "grande", "pequeño",
    )
    private val EN_WORDS = setOf(
        "the", "a", "an", "of", "with", "and", "on", "in", "at", "to", "for", "from", "by", "is", "are", "very", "slow", "fast", "loud",
        "soft", "big", "small", "loop", "bpm", "sound", "beat", "steady", "twice", "outdoors", "distant",
    )

    /** ¿La descripción parece español? Si no se puede saber (una palabra suelta), se decide por el idioma de la app. */
    fun isSpanish(text: String, appIsSpanish: Boolean): Boolean {
        val t = text.lowercase()
        if (t.any { it in "áéíóúñ¿¡ü" }) return true
        val words = t.split(Regex("[^\\p{L}]+")).filter { it.isNotEmpty() }
        val es = words.count { it in ES_WORDS && it != "a" }
        val en = words.count { it in EN_WORDS }
        return if (es != en) es > en else appIsSpanish
    }

    private class Spm(val scores: HashMap<String, Float>, val maxLen: Int)

    private fun readSpm(f: File): Spm {
        val b = f.readBytes()
        var p = 0
        fun varint(): Long { var r = 0L; var s = 0; while (true) { val x = b[p++].toInt() and 0xFF; r = r or ((x and 0x7F).toLong() shl s); if (x < 0x80) return r; s += 7 } }
        fun skip(wire: Int) { when (wire) { 0 -> varint(); 1 -> p += 8; 2 -> p += varint().toInt(); 5 -> p += 4 } }
        val scores = HashMap<String, Float>(40000)
        var maxLen = 1
        while (p < b.size) {
            val tag = varint().toInt()
            if (tag != 0x0A) { skip(tag and 7); continue }               // ModelProto.pieces (campo 1)
            val len = varint().toInt(); val end = p + len
            var piece: String? = null; var score = 0f; var type = 1
            while (p < end) {
                val t = varint().toInt()
                when (t) {
                    0x0A -> { val l = varint().toInt(); piece = String(b, p, l, Charsets.UTF_8); p += l }
                    0x15 -> { score = java.lang.Float.intBitsToFloat((b[p].toInt() and 0xFF) or ((b[p + 1].toInt() and 0xFF) shl 8) or ((b[p + 2].toInt() and 0xFF) shl 16) or ((b[p + 3].toInt() and 0xFF) shl 24)); p += 4 }
                    0x18 -> type = varint().toInt()
                    else -> skip(t and 7)
                }
            }
            p = end
            if (piece != null && type != 2 && type != 3) { scores[piece] = score; if (piece.length > maxLen) maxLen = piece.length }
        }
        return Spm(scores, maxLen)
    }

    /** Viterbi sobre el unigram: devuelve las piezas de mayor puntuación (igual que SentencePiece). */
    private fun tokenize(spm: Spm, text: String): List<String> {
        val norm = Normalizer.normalize(text, Normalizer.Form.NFKC).trim().replace(Regex("\\s+"), " ")
        if (norm.isEmpty()) return emptyList()
        val s = "▁" + norm.replace(' ', '▁')
        val n = s.length
        val best = FloatArray(n + 1) { -1e18f }; best[0] = 0f
        val from = IntArray(n + 1); val piece = arrayOfNulls<String>(n + 1)
        for (i in 0 until n) {
            if (best[i] < -1e17f) continue
            var found = false
            for (j in i + 1..minOf(n, i + spm.maxLen)) {
                val sc = spm.scores[s.substring(i, j)] ?: continue
                if (best[i] + sc > best[j]) { best[j] = best[i] + sc; from[j] = i; piece[j] = s.substring(i, j); found = true }
            }
            if (!found && best[i] - 10f > best[i + 1]) { best[i + 1] = best[i] - 10f; from[i + 1] = i; piece[i + 1] = "<unk>" }
        }
        val out = ArrayList<String>()
        var k = n
        while (k > 0) { out += piece[k]!!; k = from[k] }
        out.reverse()
        return out
    }

    private fun bool1(v: Boolean) = OnnxTensor.createTensor(Ort.env, booleanArrayOf(v))
    private fun longs(a: LongArray) = OnnxTensor.createTensor(Ort.env, arrayOf(a))

    /**
     * Traduce [text] (es→en). [enc], [dec], [spmFile] y [vocabFile] son los ficheros del modelo.
     * Sin caché de atención: se vuelve a ejecutar el decodificador con toda la secuencia (≤ ~40 pasos); en los pasados se pasan ceros de
     * longitud 1 (el grafo los ignora con use_cache_branch=false) para no depender de tensores vacíos.
     */
    fun translate(enc: File, dec: File, spmFile: File, vocabFile: File, text: String): String {
        val spm = readSpm(spmFile)
        val vocabJson: JsonObject = Json.parseToJsonElement(vocabFile.readText()).jsonObject
        val ids = HashMap<String, Int>(vocabJson.size * 2)
        val inv = arrayOfNulls<String>(vocabJson.size + 8)
        for ((k, v) in vocabJson) { val id = v.jsonPrimitive.int; ids[k] = id; if (id < inv.size) inv[id] = k }
        val src = tokenize(spm, text).map { (ids[it] ?: 1).toLong() }.toLongArray() + longArrayOf(EOS)
        if (src.size <= 1) return text
        OrtSession.SessionOptions().use { opts ->
        opts.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        opts.setIntraOpNumThreads(Runtime.getRuntime().availableProcessors().coerceIn(2, 4))
        Ort.env.createSession(enc.absolutePath, opts).use { se ->
            Ort.env.createSession(dec.absolutePath, opts).use { sd ->
                val mask = LongArray(src.size) { 1L }
                val inIds = longs(src); val inMask = longs(mask)
                val hidden = try { se.run(mapOf("input_ids" to inIds, "attention_mask" to inMask)) } finally { inIds.close(); inMask.close() }
                try {
                    val h = hidden.get(0) as OnnxTensor
                    val dummy = FloatArray(8 * 64)
                    val out = ArrayList<Long>().apply { add(PAD) }
                    val maxNew = minOf(64, src.size * 2 + 10)
                    repeat(maxNew) {
                        val feed = HashMap<String, OnnxTensor>()
                        val temp = ArrayList<OnnxTensor>()
                        fun t(x: OnnxTensor) = x.also { temp += it }
                        feed["encoder_attention_mask"] = t(longs(mask))
                        feed["input_ids"] = t(longs(out.toLongArray()))
                        feed["encoder_hidden_states"] = h
                        feed["use_cache_branch"] = t(bool1(false))
                        for (l in 0 until 6) for (w in arrayOf("decoder", "encoder")) for (kv in arrayOf("key", "value"))
                            feed["past_key_values.$l.$w.$kv"] = t(OnnxTensor.createTensor(Ort.env, FloatBuffer.wrap(dummy), longArrayOf(1, 8, 1, 64)))
                        var next = 0
                        try {
                            sd.run(feed).use { r ->
                                val lg = (r.get(0) as OnnxTensor).floatBuffer
                                val base = (out.size - 1) * VOCAB
                                var bi = 0; var bv = -Float.MAX_VALUE
                                for (i in 0 until VOCAB) { if (i == PAD.toInt()) continue; val v = lg.get(base + i); if (v > bv) { bv = v; bi = i } }
                                next = bi
                            }
                        } finally { temp.forEach { it.close() } }
                        if (next == EOS.toInt()) return detok(out, inv)
                        out += next.toLong()
                    }
                    return detok(out, inv)
                } finally { hidden.close() }
            }
        }
        }
    }

    private fun detok(out: List<Long>, inv: Array<String?>): String =
        out.drop(1).joinToString("") { inv.getOrNull(it.toInt()) ?: "" }.replace('▁', ' ').trim()

    private const val EOS = 0L
    private const val PAD = 65000L
    private const val VOCAB = 65001
}

package com.dskmusic.audia.ai

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class ModelFile(val name: String, val size: Long, val sha256: String, val url: String)

/** Parámetros de un modelo MDX-Net (STFT) y qué devuelve: "vocals" (la voz) o "instrumental". */
@Serializable
data class MdxParams(
    val dimF: Int,
    val nFft: Int = 6144,
    val dimT: Int = 256,
    val hop: Int = 1024,
    val compensate: Float = 1.035f,
    val output: String = "vocals",
)

@Serializable
data class ModelDef(
    val id: String,
    val group: String,
    val tier: String,
    val name: String,
    val license: String,
    val files: List<ModelFile>,
    val mdx: MdxParams? = null,
) {
    val totalSize: Long get() = files.sumOf { it.size }
}

@Serializable
private data class CatalogFile(val models: List<ModelDef>)

/** Catálogo de modelos: datos en assets/models.json (añadir o cambiar un modelo no toca la lógica). */
object Catalog {
    const val MIDI = "midi"
    const val STEMS = "stems"
    const val KARAOKE = "karaoke"
    const val GENERATE = "generate"
    const val SFX = "sfx"
    const val TRANSLATE = "translate"
    val groups = listOf(MIDI, STEMS, KARAOKE, GENERATE, SFX, TRANSLATE)

    /** Modelo por defecto de cada función. */
    private val defaults = mapOf(MIDI to "basicpitch", STEMS to "htdemucs", KARAOKE to "mdx9482", GENERATE to "sa3small", SFX to "sa3sfx", TRANSLATE to "opusmt_es_en")

    fun load(ctx: Context): List<ModelDef> =
        Json { ignoreUnknownKeys = true }
            .decodeFromString<CatalogFile>(ctx.assets.open("models.json").bufferedReader().use { it.readText() }).models

    fun defaultId(group: String) = defaults[group] ?: ""
}

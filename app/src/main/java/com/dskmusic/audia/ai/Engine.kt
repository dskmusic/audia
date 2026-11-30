package com.dskmusic.audia.ai

import android.content.Context
import android.util.Log
import com.dskmusic.audia.audio.Exporter
import com.dskmusic.audia.audio.MemSource
import com.dskmusic.audia.audio.Pcm
import com.dskmusic.audia.midi.Note
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.io.RandomAccessFile
import kotlin.coroutines.coroutineContext

/**
 * Motor nativo de audio.cpp (Apache-2.0, ggml) para los modelos GGUF: Dettato (MIDI) y Stable Audio 3 (generar).
 * El ejecutable va en jniLibs como libaudiocpp_cli.so y se lanza como proceso aparte: así su memoria (1–3 GB) no es la
 * de la app y cancelar es matar el proceso. Solo CPU, solo arm64-v8a.
 */
object Engine {
    fun exe(ctx: Context) = File(ctx.applicationInfo.nativeLibraryDir, "libaudiocpp_cli.so")
    fun available(ctx: Context) = exe(ctx).let { it.isFile && it.canExecute() }

    fun workDir(ctx: Context) = File(ctx.cacheDir, "engine").apply { mkdirs() }

    /** Registro del último trabajo (--log-file): se puede leer con `adb shell run-as <app> cat cache/engine/engine.log`. */
    fun logFile(ctx: Context) = File(workDir(ctx), "engine.log")

    /**
     * Hilos del motor. 4 y no 8: con 8 los hilos caen en núcleos pequeños u ocupados y los puntos de sincronización de ggml
     * esperan al más lento (en un móvil con la RAM llena tardó 4 veces más que con 4 hilos, medido).
     */
    val threads: Int get() = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)

    /** Ejecuta el CLI con [args]. [onLine] recibe cada línea de salida. Devuelve el código de salida; al cancelar mata el proceso. */
    suspend fun run(ctx: Context, args: List<String>, onLine: (String) -> Unit = {}): Int = withContext(Dispatchers.IO) {
        val pb = ProcessBuilder(listOf(exe(ctx).path) + args).redirectErrorStream(true)
        pb.directory(workDir(ctx))
        val env = pb.environment()
        env["LD_LIBRARY_PATH"] = ctx.applicationInfo.nativeLibraryDir
        // El motor crea archivos temporales (caché del modelo): en una app /data/local/tmp no es escribible, hay que darle una carpeta propia.
        env["TMPDIR"] = workDir(ctx).path
        env["HOME"] = workDir(ctx).path
        val p = pb.start()
        // Cancelar = matar el proceso. readLine() no responde a la cancelación de la corrutina: sin esto la app seguía "ocupada"
        // hasta que el motor terminaba solo.
        val killer = launch { try { awaitCancellation() } finally { if (p.isAlive) p.destroyForcibly() } }
        try {
            p.inputStream.bufferedReader().use { r ->
                while (true) { val l = r.readLine() ?: break; onLine(l) }
            }
            p.waitFor()
        } finally {
            killer.cancel()
            if (p.isAlive) p.destroyForcibly()
        }
    }

    /** Escribe [pcm] como WAV de 16 bits en la carpeta de trabajo (entrada del CLI). */
    suspend fun writeWav(ctx: Context, pcm: Pcm, name: String): File = withContext(Dispatchers.IO) {
        val f = File(workDir(ctx), name)
        RandomAccessFile(f, "rw").use { raf -> raf.setLength(0); Exporter.write(MemSource(pcm), Exporter.WAV, 0, raf.fd) }
        f
    }
}

/** Dettato (KobiMusic, Apache-2.0 código y pesos): audio a MIDI multi-instrumento. Lento en el móvil (~7× la duración del audio). */
object Dettato {
    /** Duración de proceso aproximada por segundo de audio (medido en un Dimensity 9300: 7,1× con ventana de 4 s y 8 hilos). */
    const val RTF = 7.5f

    /** Notas melódicas (la batería no se incluye: el editor tiene una sola pista). */
    suspend fun transcribe(ctx: Context, modelPath: String, wav: File): List<Note> {
        var json: String? = null
        val out = File(Engine.workDir(ctx), "dettato_out").apply { deleteRecursively(); mkdirs() }
        val code = Engine.run(
            ctx,
            listOf(
                "--family", "dettato", "--model", modelPath, "--task", "midi", "--backend", "cpu", "--threads", Engine.threads.toString(),
                "--session-option", "dettato.window_hop_sec=4", "--audio", wav.path, "--out-dir", out.path, "--log-file", Engine.logFile(ctx).path,
            ),
        ) { if (it.startsWith("text_output=")) json = it.removePrefix("text_output=") }
        out.deleteRecursively()
        if (code != 0) { Log.e("Audia", "dettato exit code $code"); throw IllegalStateException("engine exit $code") }
        val text = json ?: throw IllegalStateException("dettato: no output")
        return parse(text)
    }

    fun parse(text: String): List<Note> {
        val root = Json.parseToJsonElement(text).jsonObject
        val notes = ArrayList<Note>()
        for (tr in (root["tracks"] as? JsonArray) ?: JsonArray(emptyList())) {
            val t = tr as? JsonObject ?: continue
            if (t["is_drum"]?.jsonPrimitive?.booleanOrNull == true) continue
            for (n in (t["notes"] as? JsonArray) ?: JsonArray(emptyList())) {
                val o = n.jsonObject
                val on = o["onset"]?.jsonPrimitive?.double ?: continue
                val off = o["offset"]?.jsonPrimitive?.double ?: continue
                val pitch = o["pitch"]?.jsonPrimitive?.int ?: continue
                val vel = o["velocity"]?.jsonPrimitive?.int ?: 90
                if (pitch in 21..108 && off > on) notes += Note(pitch, on.toFloat(), off.toFloat(), vel.coerceIn(1, 127))
            }
        }
        return notes.sortedWith(compareBy({ it.start }, { it.pitch }))
    }
}

/** Stable Audio 3 Small (Stability AI Community License): texto a audio, loops y samples cortos. */
object Generate {
    const val MIN_SEC = 5      // por debajo el modelo saca ruido (medido por DSK)
    const val MAX_SEC = 15
    /** Tiempo de proceso aproximado por segundo generado (medido: 3,1×) más la carga del modelo. */
    const val RTF = 3.2f
    const val LOAD_SEC = 6f

    suspend fun run(ctx: Context, modelPath: String, prompt: String, seconds: Int, steps: Int, seed: Long?, out: File): Int {
        out.delete()
        val args = ArrayList(
            listOf(
                "--task", "gen", "--family", "stable_audio", "--model", modelPath, "--backend", "cpu", "--threads", Engine.threads.toString(),
                "--text", prompt, "--duration-seconds", seconds.toString(), "--num-inference-steps", steps.toString(), "--out", out.path,
                "--log-file", Engine.logFile(ctx).path,
            ),
        )
        if (seed != null) { args += "--seed"; args += seed.toString() }
        return Engine.run(ctx, args)
    }
}

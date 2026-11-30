package com.dskmusic.audia.models

import android.content.Context
import android.net.ConnectivityManager
import androidx.compose.runtime.mutableStateMapOf
import com.dskmusic.audia.ai.ModelDef
import com.dskmusic.audia.settings.Prefs
import com.dskmusic.audia.ai.Catalog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

enum class Status { NONE, DOWNLOADING, READY, ERROR }
enum class Err { NETWORK, NO_NET, SPACE, CORRUPT }

/** Estado de un modelo: [progress] 0..1 (en NONE con progress > 0 hay una descarga a medias que se puede reanudar). */
data class ModelState(val status: Status = Status.NONE, val progress: Float = 0f, val err: Err? = null)

/**
 * Descarga y almacenamiento de modelos en filesDir/models/<id>/.
 * Descarga a fichero .part (con reanudación por Range), verifica SHA-256 y renombra de forma atómica.
 */
class ModelManager(private val ctx: Context, val defs: List<ModelDef>, private val prefs: Prefs) {
    private val dir = File(ctx.filesDir, "models")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = HashMap<String, Job>()
    val states = mutableStateMapOf<String, ModelState>()

    init { defs.forEach { refresh(it) } }

    fun def(id: String): ModelDef? = defs.firstOrNull { it.id == id }
    fun variants(group: String) = defs.filter { it.group == group }

    /** Modelo elegido (o el de por defecto) para una función. */
    fun selected(group: String): ModelDef? {
        val id = prefs.model(group)
        return def(id)?.takeIf { it.group == group } ?: def(Catalog.defaultId(group)) ?: variants(group).firstOrNull()
    }

    fun file(def: ModelDef, index: Int = 0) = File(dir, "${def.id}/${def.files[index].name}")
    fun path(def: ModelDef, index: Int = 0): String = file(def, index).absolutePath
    fun state(id: String): ModelState = states[id] ?: ModelState()
    fun isReady(id: String) = state(id).status == Status.READY

    private fun complete(def: ModelDef) = def.files.indices.all { file(def, it).let { f -> f.isFile && f.length() == def.files[it].size } }

    private fun refresh(def: ModelDef) {
        if (complete(def)) { states[def.id] = ModelState(Status.READY, 1f); return }
        val have = def.files.indices.sumOf { i ->
            val f = file(def, i)
            if (f.isFile) f.length() else File(f.path + ".part").takeIf { it.isFile }?.length() ?: 0L
        }
        states[def.id] = ModelState(Status.NONE, (have.toFloat() / def.totalSize).coerceIn(0f, 0.99f))
    }

    fun isOnline(): Boolean {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        return cm.activeNetwork != null
    }

    /** true si la conexión actual es de datos móviles (o de pago por uso). */
    fun isMetered(): Boolean = ctx.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered

    fun download(id: String) {
        val def = def(id) ?: return
        if (jobs[id]?.isActive == true || isReady(id)) return
        val from = state(id).progress
        states[id] = ModelState(Status.DOWNLOADING, from)
        jobs[id] = scope.launch {
            try {
                if (!isOnline()) { states[id] = ModelState(Status.NONE, from, Err.NO_NET); return@launch }
                dir.mkdirs()
                var attempt = 0
                while (true) {
                    try { fetch(def); break } catch (e: IOException) {
                        if (e is SpaceException || e is CorruptException || ++attempt >= 3) throw e
                        kotlinx.coroutines.delay(1500L * attempt)
                    }
                }
                states[id] = ModelState(Status.READY, 1f)
            } catch (e: CancellationException) {
                refresh(def)
            } catch (e: SpaceException) {
                refresh(def); states[id] = state(id).copy(status = Status.ERROR, err = Err.SPACE)
            } catch (e: CorruptException) {
                refresh(def); states[id] = state(id).copy(status = Status.ERROR, err = Err.CORRUPT)
            } catch (e: Exception) {
                refresh(def); states[id] = state(id).copy(status = Status.ERROR, err = Err.NETWORK)
            }
        }
    }

    fun cancel(id: String) { jobs[id]?.cancel() }

    fun delete(id: String) {
        val def = def(id) ?: return
        jobs[id]?.cancel()
        File(dir, id).deleteRecursively()
        refresh(def)
    }

    private class SpaceException : IOException()
    private class CorruptException : IOException()

    private suspend fun fetch(def: ModelDef) {
        val total = def.totalSize
        var done = 0L
        // Espacio libre: lo que falta + margen.
        val missing = def.files.indices.sumOf { i ->
            val f = file(def, i)
            if (f.isFile) 0L else def.files[i].size - (File(f.path + ".part").takeIf { it.isFile }?.length() ?: 0L)
        }
        if (dir.usableSpace < missing + (32L shl 20)) throw SpaceException()
        def.files.forEachIndexed { i, mf ->
            val target = file(def, i)
            target.parentFile?.mkdirs()
            if (target.isFile && target.length() == mf.size) { done += mf.size; return@forEachIndexed }
            val part = File(target.path + ".part")
            if (part.length() > mf.size) part.delete()
            var have = part.length()
            val c = URL(mf.url).openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 15000; c.readTimeout = 30000
                c.setRequestProperty("User-Agent", "Audia")
                if (have > 0) c.setRequestProperty("Range", "bytes=$have-")
                val code = c.responseCode
                val append = when (code) {
                    206 -> true
                    200 -> { have = 0; false }          // el servidor ignoró Range: se empieza de cero
                    416 -> { part.delete(); throw IOException("range") }
                    else -> throw IOException("HTTP $code")
                }
                var lastTick = 0L
                c.inputStream.use { inp ->
                    java.io.FileOutputStream(part, append).use { out ->
                        val buf = ByteArray(64 * 1024)
                        var got = have
                        while (true) {
                            val n = inp.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            got += n
                            val now = System.nanoTime()
                            if (now - lastTick > 100_000_000L) {
                                lastTick = now
                                                coroutineContext.ensureActive()
                                states[def.id] = ModelState(Status.DOWNLOADING, ((done + got).toFloat() / total).coerceIn(0f, 0.99f))
                            }
                        }
                    }
                }
            } finally { c.disconnect() }
            coroutineContext.ensureActive()
            if (part.length() != mf.size || sha256(part) != mf.sha256) { part.delete(); throw CorruptException() }
            if (!part.renameTo(target)) throw IOException("rename")
            done += mf.size
        }
    }

    private fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { i ->
            val buf = ByteArray(256 * 1024)
            while (true) { val n = i.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}

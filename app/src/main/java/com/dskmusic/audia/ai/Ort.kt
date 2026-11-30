package com.dskmusic.audia.ai

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Envoltorio mínimo de ONNX Runtime: una sesión "principal" (modelos grandes; solo una a la vez) y una "auxiliar"
 * (decoder de SAM, pequeño). Intenta XNNPACK y, si falla, cae a CPU.
 */
object Ort {
    val env: OrtEnvironment by lazy { OrtEnvironment.getEnvironment() }

    private var mainKey: String? = null
    private var main: OrtSession? = null
    private var auxKey: String? = null
    private var aux: OrtSession? = null
    @Volatile private var activeRun: OrtSession.RunOptions? = null
    /** true mientras hay un trabajo de IA en marcha: onTrimMemory no debe cerrar la sesión en uso. */
    @Volatile var keepAlive = false

    private fun open(path: String, accel: Boolean): OrtSession {
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 6)
        fun options(xnn: Boolean) = OrtSession.SessionOptions().also { o ->
            o.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            o.setIntraOpNumThreads(threads)
            if (xnn) o.addXnnpack(mapOf("intra_op_num_threads" to threads.toString()))
        }
        if (accel) {
            try {
                return options(true).use { env.createSession(path, it) }
            } catch (_: Throwable) { /* sin XNNPACK: CPU */ }
        }
        return options(false).use { env.createSession(path, it) }
    }

    /** Sesión principal; si había otra distinta se cierra antes (no hay dos modelos grandes a la vez). */
    @Synchronized fun main(key: String, path: String, accel: Boolean): OrtSession {
        if (mainKey == key && main != null) return main!!
        releaseMain()
        main = open(path, accel); mainKey = key
        return main!!
    }

    @Synchronized fun aux(key: String, path: String, accel: Boolean): OrtSession {
        if (auxKey == key && aux != null) return aux!!
        releaseAux()
        aux = open(path, accel); auxKey = key
        return aux!!
    }

    @Synchronized fun releaseMain() { try { main?.close() } catch (_: Throwable) {}; main = null; mainKey = null }
    @Synchronized fun releaseAux() { try { aux?.close() } catch (_: Throwable) {}; aux = null; auxKey = null }
    fun releaseAll() { releaseMain(); releaseAux() }

    /** Ejecuta la sesión; [cancelActive] puede abortar la ejecución en curso. */
    fun run(s: OrtSession, inputs: Map<String, OnnxTensor>): OrtSession.Result {
        val ro = OrtSession.RunOptions()
        activeRun = ro
        try { return s.run(inputs, ro) } finally { activeRun = null; ro.close() }
    }

    fun cancelActive() { try { activeRun?.setTerminate(true) } catch (_: Throwable) {} }

    fun floats(data: FloatArray, vararg shape: Long): OnnxTensor {
        val fb = ByteBuffer.allocateDirect(data.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        fb.put(data); fb.rewind()
        return OnnxTensor.createTensor(env, fb, shape)
    }

    fun bytes(data: ByteArray, vararg shape: Long): OnnxTensor {
        val bb = ByteBuffer.allocateDirect(data.size).order(ByteOrder.nativeOrder())
        bb.put(data); bb.rewind()
        return OnnxTensor.createTensor(env, bb, shape, OnnxJavaType.UINT8)
    }

    fun floatsOut(r: OrtSession.Result, index: Int): FloatArray {
        val fb = (r.get(index) as OnnxTensor).floatBuffer
        return FloatArray(fb.remaining()).also { fb.get(it) }
    }

    fun bytesOut(r: OrtSession.Result, index: Int): ByteArray {
        val bb = (r.get(index) as OnnxTensor).byteBuffer
        return ByteArray(bb.remaining()).also { bb.get(it) }
    }
}

package com.example.pianobot

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import java.nio.FloatBuffer

/** Chạy mô hình Basic Pitch (nmp.onnx trong assets) bằng ONNX Runtime. */
class OrtRunner(ctx: Context) : AutoCloseable {
    private val env = OrtEnvironment.getEnvironment()
    private val session: OrtSession
    private val inName: String

    init {
        val model = ctx.assets.open("nmp.onnx").use { it.readBytes() }
        session = env.createSession(model, OrtSession.SessionOptions())
        inName = session.inputNames.first()
    }

    @Suppress("UNCHECKED_CAST")
    fun infer(window: FloatArray): Pair<Array<FloatArray>, Array<FloatArray>> {
        var note: Array<FloatArray>? = null
        var onset: Array<FloatArray>? = null
        OnnxTensor.createTensor(env, FloatBuffer.wrap(window), longArrayOf(1, window.size.toLong(), 1)).use { t ->
            session.run(mapOf(inName to t)).use { res ->
                for (e in res) {
                    when (e.key) {
                        "StatefulPartitionedCall:1" -> note = ((e.value as OnnxTensor).value as Array<Array<FloatArray>>)[0]
                        "StatefulPartitionedCall:2" -> onset = ((e.value as OnnxTensor).value as Array<Array<FloatArray>>)[0]
                    }
                }
            }
        }
        return (note ?: throw IllegalStateException("Mô hình không trả về 'note'")) to
            (onset ?: throw IllegalStateException("Mô hình không trả về 'onset'"))
    }

    override fun close() { session.close() }
}

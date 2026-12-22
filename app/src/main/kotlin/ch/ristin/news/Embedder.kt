package ch.ristin.news

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.nio.LongBuffer
import kotlin.math.sqrt

/** Turns short English texts into vectors whose dot product says how similar the texts are. */
class Embedder(model: ByteArray, vocabulary: List<String>) : AutoCloseable {
    private val tokenizer = WordPieceTokenizer(vocabulary)
    private val environment = OrtEnvironment.getEnvironment()
    private val session: OrtSession = OrtSession.SessionOptions().use { options ->
        options.setIntraOpNumThreads(2)
        environment.createSession(model, options)
    }

    /** One text at a time: this quantized model gives slightly different results for batches. */
    fun embed(text: String): FloatArray {
        val ids = tokenizer.encode(text)
        val shape = longArrayOf(1, ids.size.toLong())
        fun tensor(values: LongArray) = OnnxTensor.createTensor(environment, LongBuffer.wrap(values), shape)
        tensor(ids).use { inputIds ->
            tensor(LongArray(ids.size) { 1 }).use { mask ->
                tensor(LongArray(ids.size)).use { types ->
                    val inputs = mapOf("input_ids" to inputIds, "attention_mask" to mask, "token_type_ids" to types)
                    session.run(inputs).use { result ->
                        @Suppress("UNCHECKED_CAST")
                        val tokens = (result[0].value as Array<Array<FloatArray>>)[0]
                        return normalizedMean(tokens)
                    }
                }
            }
        }
    }

    private fun normalizedMean(tokens: Array<FloatArray>): FloatArray {
        val sum = FloatArray(tokens[0].size) { i -> tokens.fold(0f) { total, token -> total + token[i] } }
        val length = sqrt(sum.fold(0f) { total, x -> total + x * x })
        return FloatArray(sum.size) { sum[it] / length }
    }

    override fun close() = session.close()
}

package ch.ristin.news

import java.io.File
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class EmbedderTest {
    @Serializable
    private class Reference(val text: String, val ids: List<Long>, val embedding: List<Float>)

    /** Produced with the same model in transformers.js. */
    private val references = Json.decodeFromString<List<Reference>>(
        javaClass.getResource("/embeddings.json")!!.readText()
    )
    private val vocabulary = File("src/main/assets/vocab.txt").readLines()
    private fun embedder() = Embedder(File("src/main/assets/all-MiniLM-L6-v2-quantized.onnx").readBytes(), vocabulary)

    @Test
    fun tokenizerMatchesReference() {
        val tokenizer = WordPieceTokenizer(vocabulary)
        for (r in references) assertEquals(r.text, r.ids, tokenizer.encode(r.text).toList())
    }

    @Test
    fun embeddingsMatchReference() = embedder().use { embedder ->
        for (r in references) {
            assertArrayEquals(r.text, r.embedding.toFloatArray(), embedder.embed(r.text).copyOf(16), 0.01f)
        }
    }
}

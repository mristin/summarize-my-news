package ch.ristin.news

import java.io.File
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test

class DigestTest {
    @Serializable
    private class Reference(val text: String, val ids: List<Long>, val embedding: List<Float>)

    /** Produced with the same model in transformers.js. */
    private val references = Json.decodeFromString<List<Reference>>(
        javaClass.getResource("/embeddings.json")!!.readText()
    )
    private val vocabulary = File("src/main/assets/vocab.txt").readLines()
    private fun embedder() = Embedder(File("src/main/assets/all-MiniLM-L6-v2-quantized.onnx").readBytes(), vocabulary)

    private fun post(id: Long, points: Int, title: String = "Post $id") =
        NewsItem(title, url = "https://example.com/$id", hn = HnInfo(id, points, 0))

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

    @Test
    fun groupsSimilarPostsAndRanksTopicsByTotalPoints() {
        val vectors = listOf(floatArrayOf(1f, 0f), floatArrayOf(0f, 1f), floatArrayOf(0.8f, 0.6f), floatArrayOf(0.96f, 0.28f))
        val posts = listOf(post(1, 10), post(2, 25), post(3, 10), post(4, 10))
        val digest = makeDigest(posts, vectors)
        assertEquals("Post 4", digest.first().title)
        assertEquals(setOf(1L, 3L, 4L), digest.first().postIds.toSet())
        assertEquals(DigestBullet("Post 2", listOf(2)), digest.last())
    }

    @Test
    fun simpleDigestHasTheTop15Posts() {
        val digest = makeSimpleDigest((1L..20L).map { post(it, it.toInt()) })
        assertEquals((20L downTo 6L).map { listOf(it) }, digest.map { it.postIds })
    }

    /** Prints groups for a JSON list of titles; runs only with TITLES=file. */
    @Test
    fun tryRealTitles() {
        val file = System.getenv("TITLES")
        assumeTrue(file != null)
        val titles = Json.decodeFromString<List<String>>(File(file!!).readText())
        val posts = titles.mapIndexed { i, title -> post(i.toLong(), 100 - i, title) }
        val begin = System.nanoTime()
        val vectors = embedder().use { e -> titles.map { e.embed(titleForEmbedding(it)) } }
        println("DIGEST ${(System.nanoTime() - begin) / 1_000_000} ms")
        for (limit in listOf(0.45f, 0.5f)) for (bullet in makeDigest(posts, vectors, limit)) {
            println("DIGEST $limit * ${bullet.title}")
            bullet.postIds.drop(1).forEach { println("DIGEST     + ${titles[it.toInt()]}") }
        }
    }
}

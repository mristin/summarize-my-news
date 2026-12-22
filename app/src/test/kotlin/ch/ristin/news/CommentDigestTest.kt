package ch.ristin.news

import java.io.File
import java.io.IOException
import java.time.LocalDate
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CommentDigestTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun keepsOnlyReadableSentences() {
        val good = "Compilers are faster when they reuse earlier work."
        val html = "$good Too short. &gt; no" +
            "<p>&gt; A quoted sentence that is long enough to be taken by mistake here." +
            "<p>See https:&#x2F;&#x2F;example.com for a sentence with a link that is long enough." +
            "<p><pre><code>Code that looks like a sentence and is long enough to be taken.</code></pre>" +
            "<p>It isn&#x27;t true that <i>every</i> build has to start again from nothing."
        assertEquals(
            listOf(good, "It isn't true that every build has to start again from nothing."),
            sentences(listOf(Comment(1, html))).map { it.text },
        )
    }

    @Test
    fun commonPointComesFirstAndIsNotRepeated() {
        val a = floatArrayOf(1f, 0f)
        val b = floatArrayOf(0f, 1f)
        val sentences = listOf(
            Sentence("Lonely point.", 1), Sentence("Common point.", 2), Sentence("Same point.", 3), Sentence("Again.", 4),
        )
        assertEquals(
            listOf(CommentBullet("Common point.", 2, 2), CommentBullet("Lonely point.", 1, 0)),
            makeCommentDigest(sentences, listOf(b, a, a, a)),
        )
        assertEquals(emptyList<CommentBullet>(), makeCommentDigest(emptyList(), emptyList()))
    }

    @Test
    fun summaryIsSavedForOneDayAndFailuresAreRetried() {
        val file = File(folder.root, "comments.json")
        var today = LocalDate.parse("2026-12-22")
        var calls = 0
        var offline = true
        fun open(): CommentView? = runBlocking {
            lateinit var repository: CommentRepository
            coroutineScope {
                repository = CommentRepository(file, this, { today }) {
                    calls++
                    if (offline) throw IOException("offline")
                    listOf(CommentBullet("Point $calls", 1, 0))
                }
                repository.load(7)
                repository.load(7)
            }
            repository.views.value[7]
        }
        assertEquals(CommentView.Failed("offline"), open())
        offline = false
        val ready = CommentView.Ready(listOf(CommentBullet("Point 2", 1, 0)))
        assertEquals(ready, open())
        assertEquals(ready, open())
        assertEquals(2, calls)
        today = today.plusDays(1)
        open()
        assertEquals(3, calls)
    }

    /** Summarizes a real discussion; runs only with POST=id. */
    @Test
    fun live() = runBlocking {
        val id = System.getenv("POST")?.toLong()
        assumeTrue(id != null)
        val comments = NewsFetcher().comments(id!!)
        val sentences = sentences(comments)
        val begin = System.nanoTime()
        val model = File("src/main/assets/all-MiniLM-L6-v2-quantized.onnx").readBytes()
        val vectors = Embedder(model, File("src/main/assets/vocab.txt").readLines()).use { e -> sentences.map { e.embed(it.text) } }
        val digest = makeCommentDigest(sentences, vectors)
        println("DIGEST ${comments.size} comments, ${sentences.size} sentences, ${(System.nanoTime() - begin) / 1_000_000} ms")
        digest.forEach { println("DIGEST - ${it.text} (${it.similar})") }
        assertTrue(digest.isNotEmpty())
    }
}

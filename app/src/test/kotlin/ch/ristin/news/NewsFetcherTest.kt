package ch.ristin.news

import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

class NewsFetcherTest {
    private val server = MockWebServer()
    private val answers = ConcurrentHashMap<String, MockResponse>()

    @Before
    fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) =
                answers[request.path] ?: MockResponse().setResponseCode(404)
        }
        server.start()
    }

    @After
    fun stop() = server.shutdown()

    private fun answer(path: String, body: String) {
        answers[path] = MockResponse().setBody(body)
    }

    private fun fetcher() = NewsFetcher(
        server.url("/guardian").toString(), server.url("/ta").toString(), server.url("/hn").toString(),
        server.url("/comments").toString(), server.url("/danas").toString(), server.url("/columns").toString(),
    )

    @Test
    fun hackerNewsKeepsRankingAndSkipsRemovedPosts() = runBlocking {
        answer("/hn/topstories.json", "[3,1,2,4]")
        answer("/hn/item/3.json", """{"id":3,"title":"Third","url":"https://example.com/3","score":7,"descendants":2,"time":10,"type":"story"}""")
        answer("/hn/item/1.json", """{"id":1,"title":"Ask HN: Why?","text":"a &amp; b<p>${"word ".repeat(100)}"}""")
        answer("/hn/item/2.json", "null")
        answer("/hn/item/4.json", """{"id":4,"title":"Dead","dead":true}""")

        val items = fetcher().hackerNews()

        assertEquals(listOf("Third", "Ask HN: Why?"), items.map { it.title })
        assertEquals(HnInfo(3, 7, 2), items[0].hn)
        assertEquals(10_000L, items[0].publishedAtMillis)
        assertEquals("https://news.ycombinator.com/item?id=1", items[1].url)
        assertTrue(items[1].abstract!!.startsWith("a & b word"))
        assertTrue(items[1].abstract!!.length <= 301 && items[1].abstract!!.endsWith("…"))
    }

    @Test
    fun hackerNewsAsksForAtMost100Posts() = runBlocking {
        answer("/hn/topstories.json", (1..500).toList().toString())
        for (i in 1..500) answer("/hn/item/$i.json", """{"id":$i,"title":"Post $i"}""")
        assertEquals((1..100).map { "Post $it" }, fetcher().hackerNews().map { it.title })
        assertEquals(101, server.requestCount)
    }

    @Test
    fun columnsHaveOnlyTheirOwnText() = runBlocking {
        fun item(n: Int) = "<item><title>Kolumna $n</title><link>${server.url("/k$n")}</link></item>"
        answer("/columns/aleksej-kisjuhas/feed/", "<rss><channel>${(1..6).joinToString("") { item(it) }}</channel></rss>")
        answer("/columns/marko-vidojkovic/feed/", "<rss><channel>${item(7)}</channel></rss>")
        answer("/columns/marko-selic-marcelo/feed/", "<rss><channel>${item(8)}</channel></rss>")
        for (n in 2..8) answer("/k$n", "<html><body>A new layout</body></html>")
        answer("/k1", """<div class="post-content content"><div>
            <div class="font-medium post-intro-content content"><p>Uvod: šljiva.</p></div>
            <div class="code-block"><p>Oglas</p></div>
            <p>Prvi <a href="/x">pasus</a>.</p><p><iframe></iframe></p>
            <div class="embed-container"><blockquote><p>Druga kolumna</p></blockquote></div>
            <h3>Međunaslov</h3><p>Drugi pasus.</p>
            <p><em>Stavovi autora u rubrici Dijalog ne odražavaju nužno politiku.</em></p>
            <div class="post-disclaimer"><p>Pratite nas</p></div>
            <div class="comment-thread"><p>Komentar</p></div></div></div>""")
        val columns = fetcher().danasColumns()
        assertEquals("Uvod: šljiva.\n\nPrvi pasus.\n\nMeđunaslov\n\nDrugi pasus.", columns[0].fullText)
        assertEquals(listOf(1, 2, 3, 4, 7, 8).map { "Kolumna $it" }, columns.map { it.title })
        assertEquals(1, columns.count { it.fullText != null })
        assertEquals("Marko Vidojković", columns[4].author)
    }

    @Test
    fun topCommentIsTheFirstOneThatStillExists() = runBlocking {
        answer("/hn/topstories.json", "[1,2,3]")
        answer("/hn/item/1.json", """{"id":1,"title":"A","kids":[10,11,12]}""")
        answer("/hn/item/10.json", """{"id":10,"deleted":true}""")
        answer("/hn/item/11.json", """{"id":11,"text":"Best &amp; first<p>more"}""")
        answer("/hn/item/2.json", """{"id":2,"title":"B"}""")
        // Comment 20 cannot be fetched.
        answer("/hn/item/3.json", """{"id":3,"title":"C","kids":[20]}""")
        assertEquals(
            listOf(TopComment(11, "Best & first more"), null, null),
            fetcher().hackerNews().map { it.hn!!.topComment },
        )
    }

    @Test
    fun commentsAreRankedTopLevelFirst() = runBlocking {
        answer("/hn/item/9.json", """{"id":9,"title":"Post","kids":[3,1]}""")
        answer("/comments/9", """{"id":9,"children":[
            {"id":1,"text":"one","children":[{"id":4,"text":"reply to one","children":[]}]},
            {"id":2,"text":"unranked","children":[]},
            {"id":3,"text":null,"children":[{"id":5,"text":"reply to three","children":[]}]}]}""")
        assertEquals(listOf(1L, 2L, 5L, 4L), fetcher().comments(9).map { it.id })
    }

    @Test
    fun errorsAreReported() {
        answer("/ta", "<html>maintenance</html>")
        answer("/hn/topstories.json", "[1]")
        assertThrows(IOException::class.java) { runBlocking { fetcher().guardian() } }
        assertThrows(IOException::class.java) { runBlocking { fetcher().tagesAnzeiger() } }
        assertThrows(IOException::class.java) { runBlocking { fetcher().hackerNews() } }
    }

    /** Contacts the real sites; runs only with LIVE=1. */
    @Test
    fun live() = runBlocking {
        assumeTrue(System.getenv("LIVE") == "1")
        val fetcher = NewsFetcher()
        for ((name, items) in listOf(
            "Guardian" to fetcher.guardian(),
            "Tages-Anzeiger" to fetcher.tagesAnzeiger(),
            "Danas" to fetcher.danas(),
            "Hacker News" to fetcher.hackerNews(),
        )) {
            println("$name: ${items.size} items, ${items.count { it.abstract != null }} abstracts, " +
                "${items.count { it.publishedAtMillis != null }} dates, " +
                "${items.count { it.hn?.topComment != null }} top comments of ${items.count { (it.hn?.comments ?: 0) > 0 }}")
            items.take(3).forEach { println("  ${it.title} | ${it.abstract?.take(150)} | ${it.hn?.topComment?.text}") }
            assertTrue(items.size > 20)
        }
        for (column in fetcher.danasColumns()) {
            val text = column.fullText!!
            println("Column items, ${column.author}, ${column.title}: ${text.length} characters, ${text.split("\n\n").size} paragraphs")
            println("      ${text.take(80)} … ${text.takeLast(120).replace("\n", " ")}")
        }
    }
}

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
        server.url("/vlast").toString(), desconciertoUrl = server.url("/sitemap").toString(),
        diplomatiqueUrl = server.url("/diplomatique").toString(),
        sigloUrl = server.url("/siglo").toString(), ciudadanoUrl = server.url("/ciudadano").toString(),
    )

    @Test
    fun hackerNewsKeepsRankingAndSkipsRemovedPosts() = runBlocking {
        answer("/hn/topstories.json", "[3,1,2,4]")
        answer("/hn/item/3.json", """{"id":3,"title":"Third","url":"https://example.com/3","score":7,"descendants":2,"time":10,"type":"story"}""")
        answer("/hn/item/1.json", """{"id":1,"title":"Ask HN: Why?","text":"a &amp; b<p>${"word ".repeat(500)}"}""")
        answer("/hn/item/2.json", "null")
        answer("/hn/item/4.json", """{"id":4,"title":"Dead","dead":true}""")

        val items = fetcher().hackerNews()

        assertEquals(listOf("Third", "Ask HN: Why?"), items.map { it.title })
        assertEquals(HnInfo(3, 7, 2), items[0].hn)
        assertEquals(10_000L, items[0].publishedAtMillis)
        assertEquals("https://news.ycombinator.com/item?id=1", items[1].url)
        assertTrue(items[1].abstract!!.startsWith("a & b\n\nword word"))
        assertTrue(items[1].abstract!!.length in 2040..2048 && items[1].abstract!!.endsWith("…"))
    }

    @Test
    fun hackerNewsAsksForAtMost60Posts() = runBlocking {
        answer("/hn/topstories.json", (1..500).toList().toString())
        for (i in 1..500) answer("/hn/item/$i.json", """{"id":$i,"title":"Post $i"}""")
        assertEquals((1..60).map { "Post $it" }, fetcher().hackerNews().map { it.title })
        assertEquals(61, server.requestCount)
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
    fun desconciertoTakesAbstractsFromThePages() = runBlocking {
        fun entry(path: String, day: Int) = "<url><loc>${server.url(path)}</loc><news:news>" +
            "<news:publication_date>2026-12-${day}T10:00:00Z</news:publication_date>" +
            "<news:title>Título $day</news:title></news:news></url>"
        answer("/sitemap", "<urlset>${entry("/a/1", 20)}${entry("/tendencias/2", 21)}${entry("/a/3", 22)}</urlset>")
        answer("/a/3", "<html><head><meta property='og:description' content='Resumen &amp; más'></head>" +
            "<article class='article-body first'><p>${"texto ".repeat(20)}</p></article><p>${"pie ".repeat(30)}</p></html>")
        val items = fetcher().elDesconcierto()
        assertEquals(listOf("Título 22", "Título 20"), items.map { it.title })
        assertEquals(listOf("Resumen & más", null), items.map { it.abstract })
        assertEquals(listOf("texto ".repeat(20).trim(), null), items.map { it.fullText })
    }

    @Test
    fun chileWorksWithoutSomeSitesAndDropsTranslations() = runBlocking {
        fun item(title: String, text: String) = "<item><title>$title</title><link>https://example.com/$title</link>" +
            "<description><![CDATA[<p>El Ciudadano</p><p>$text</p>]]></description></item>"
        assertThrows(IOException::class.java) { runBlocking { fetcher().chile() } }
        answer("/ciudadano", "<rss><channel>${item("uno", "Hola")}${item("one", "Original article: uno Hello")}</channel></rss>")
        answer("/ciudadano?paged=2", "<rss><channel>${item("dos", "Chao")}</channel></rss>")
        val news = fetcher().chile()
        assertEquals(listOf("Hola", "Chao"), news.items.map { it.abstract })
        assertEquals(setOf("El Ciudadano"), news.items.map { it.author }.toSet())
        assertEquals(emptyList<NewsItem>(), news.columns)
    }

    @Test
    fun tagesAnzeigerAsksThePagesWhatIsSportsAndSendsCookiesBack() = runBlocking {
        fun item(name: String) = "<item><title>$name</title><link>${server.url("/$name")}</link></item>"
        answer("/ta", "<rss><channel>${listOf("ski", "politik", "missing").joinToString("") { item(it) }}</channel></rss>")
        val pages = mapOf("/ski" to "sport", "/politik" to "schweiz")
        val others = server.dispatcher
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val section = pages[request.path] ?: return others.dispatch(request)
                return if (request.getHeader("Cookie") == "id=1") {
                    MockResponse().setBody("""<a href="/sport">Sport</a><script>{"articleSection":"$section"}</script>""")
                } else {
                    MockResponse().setResponseCode(302).setHeader("Location", request.path!!).setHeader("Set-Cookie", "id=1; Path=/")
                }
            }
        }
        assertEquals(listOf("politik", "missing"), fetcher().tagesAnzeiger().map { it.title })
    }

    @Test
    fun linksAreRemovedFromHackerNewsTexts() {
        assertEquals(null, withoutLinks("https://example.com/a https://example.com/b... Launch - https://example.com (13 comments)"))
        assertEquals("Why?", withoutLinks("Why?"))
        val text = "This text is long enough to be useful even when its link"
        assertEquals("$text is gone.", withoutLinks("$text https://example.com/x is gone."))
    }

    @Test
    fun excerptHasThreeParagraphsAndAtMost2048Characters() {
        val long = "palabra ".repeat(20).trim()
        val html = "<h3>Título</h3><p>Por Alguien</p>" + (1..5).joinToString("") { "<p>$it $long</p>" }
        assertEquals("1 $long\n\n2 $long\n\n3 $long", excerpt(html))
        val cut = excerpt("<p>${"palabra ".repeat(400)}</p>")!!
        assertTrue(cut.length in 2030..2048 && cut.endsWith("palabra…"))
        assertEquals(null, excerpt("<p>Corto</p><p>La entrada ${"x ".repeat(60)}</p>"))
    }

    @Test
    fun vlastHasTheLatestEnglishArticlesFirst() = runBlocking {
        fun feed(name: String) = "<rss><channel>" + (1..12).joinToString("") {
            "<item><title>$name $it</title><link>https://example.com/$name/$it</link></item>"
        } + "</channel></rss>"
        answer("/vlast?category=english", feed("english"))
        answer("/vlast?category=novosti", feed("novosti"))
        val titles = fetcher().vlast().map { it.title }
        assertEquals(22, titles.size)
        assertEquals(listOf("english 10", "novosti 1"), titles.subList(9, 11))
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
            listOf(TopComment(11, "Best & first\n\nmore"), null, null),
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
            "Vlast" to fetcher.vlast(),
            "Eurasianet" to fetcher.eurasianet(),
            "El Desconcierto" to fetcher.elDesconcierto(),
            "El Siglo" to fetcher.elSiglo(),
            "El Ciudadano" to fetcher.elCiudadano(),
            "Le Monde diplomatique + 5" to fetcher.leMondeDiplomatique(),
            "Hacker News" to fetcher.hackerNews(),
        )) {
            println("$name: ${items.size} items, ${items.count { it.abstract != null }} abstracts, " +
                "${items.count { it.publishedAtMillis != null }} dates, " +
                "${items.count { it.fullText != null }} texts up to ${items.maxOf { it.fullText?.length ?: 0 }}, " +
                "${items.count { it.hn?.topComment != null }} top comments of ${items.count { (it.hn?.comments ?: 0) > 0 }}")
            items.take(3).forEach { println("  ${it.title} | ${it.abstract?.take(150)} | ${it.hn?.topComment?.text}") }
            assertTrue(items.size >= 5)
        }
        for (column in fetcher.danasColumns()) {
            val text = column.fullText!!
            println("Column items, ${column.author}, ${column.title}: ${text.length} characters, ${text.split("\n\n").size} paragraphs")
            println("      ${text.take(80)} … ${text.takeLast(120).replace("\n", " ")}")
        }
    }
}

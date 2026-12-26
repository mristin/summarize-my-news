package ch.ristin.news

import java.io.File
import java.io.IOException
import java.time.ZonedDateTime
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class NewsRepositoryTest {
    @get:Rule val folder = TemporaryFolder()
    private lateinit var file: File
    private var now = ZonedDateTime.parse("2026-12-22T08:00:00+01:00[Europe/Zurich]")
    private val fetched = mutableListOf<Source>()
    private val broken = mutableSetOf<Source>()

    @Before
    fun setUp() {
        file = File(folder.root, "news.json")
    }

    /** Starts the app anew, refreshes [times] times and waits until everything is done. */
    private fun open(times: Int = 1): Map<Source, SourceView> = runBlocking {
        fetched.clear()
        lateinit var repository: NewsRepository
        coroutineScope {
            repository = NewsRepository(file, this, { now }) { source ->
                fetched += source
                if (source in broken) throw IOException("offline")
                News(listOf(NewsItem("$source on ${now.toLocalDate()}", url = "https://example.com/${now.toLocalDate()}")))
            }
            repeat(times) { repository.refresh() }
        }
        repository.views.value
    }

    private fun Map<Source, SourceView>.title(source: Source) = getValue(source).saved?.news?.items?.single()?.title

    @Test
    fun fetchesOnlyOncePerDay() {
        open(times = 3)
        assertEquals(Source.entries, fetched)
        now = now.withHour(23)
        val views = open()
        assertEquals(emptyList<Source>(), fetched)
        assertEquals("GUARDIAN on 2026-12-22", views.title(Source.GUARDIAN))
    }

    @Test
    fun fetchesAgainOnTheNextDayEvenBefore24Hours() {
        now = now.withHour(23)
        open()
        now = now.plusHours(2)
        assertEquals("GUARDIAN on 2026-12-23", open().title(Source.GUARDIAN))
        assertEquals(Source.entries, fetched)
    }

    @Test
    fun failedSourceKeepsOldNewsAndIsRetriedAlone() {
        open()
        now = now.plusDays(1)
        broken += Source.GUARDIAN
        val failed = open()
        assertEquals("GUARDIAN on 2026-12-22", failed.title(Source.GUARDIAN))
        assertEquals("offline", failed.getValue(Source.GUARDIAN).error)
        assertEquals("HACKER_NEWS on 2026-12-23", failed.title(Source.HACKER_NEWS))

        broken.clear()
        val recovered = open()
        assertEquals(listOf(Source.GUARDIAN), fetched)
        assertEquals("GUARDIAN on 2026-12-23", recovered.title(Source.GUARDIAN))
        assertNull(recovered.getValue(Source.GUARDIAN).error)
    }

    @Test
    fun newsFromAnOlderVersionIsShownButFetchedAgain() {
        open()
        file.writeText(file.readText().replace(",\"version\":3", ""))
        broken += Source.GUARDIAN
        assertEquals("GUARDIAN on 2026-12-22", open().title(Source.GUARDIAN))
        assertEquals(Source.entries, fetched)
        broken.clear()
        open()
        assertEquals(listOf(Source.GUARDIAN), fetched)
    }

    private fun item(name: String) = NewsItem(name, url = "https://example.com/$name")

    private fun news(vararg names: String) = News(names.map(::item))

    private fun SavedNews.titles() = news.items.map { it.title }

    @Test
    fun onlyNewArticlesAreShownAndEarlierDaysAreKept() {
        val first = addNews(null, news("a", "b"), now, false)
        val second = addNews(first, news("c", "b", "a"), now.plusDays(1), false)
        assertEquals(listOf("c"), second.titles())
        assertEquals(listOf(news("a", "b")), second.earlier.map { it.news })
        // Fetching again on the same day hides nothing.
        val again = addNews(second, news("d", "c", "b"), now.plusDays(1), false)
        assertEquals(listOf("d", "c"), again.titles())
        assertEquals(second.earlier, again.earlier)
        // "a" was missing for a day, and nothing is new.
        val third = addNews(again, news("a", "d"), now.plusDays(2), false)
        assertEquals(emptyList<String>(), third.titles())
        assertEquals(listOf(news("d", "c"), news("a", "b")), third.earlier.map { it.news })
    }

    @Test
    fun twentyDaysAreKeptButOldArticlesNeverBecomeNewAgain() {
        var saved: SavedNews? = null
        for (day in 0L..30L) saved = addNews(saved, news("always", "day$day"), now.plusDays(day), false)
        assertEquals(listOf("day30"), saved!!.titles())
        assertEquals((29 downTo 11).map { "day$it" }, saved.earlier.map { it.news.items.single().title })
        assertEquals(21, saved.seen.size)
    }

    @Test
    fun columnsOfDanasStay() {
        val news = News(listOf(item("a")), columns = listOf(item("column")))
        val danas = addNews(addNews(null, news, now, true), news, now.plusDays(1), true)
        assertEquals(News(emptyList(), news.columns), danas.news)
        assertEquals(listOf(news("a")), danas.earlier.map { it.news })
        val other = addNews(addNews(null, news, now, false), news, now.plusDays(1), false)
        assertEquals(News(emptyList()), other.news)
        assertEquals(listOf(news), other.earlier.map { it.news })
        assertEquals(listOf(Source.DANAS), Source.entries.filter { it.alwaysShowsColumns })
    }

    @Test
    fun newsFromVersionsWithoutHistoryCountAsSeen() {
        val old = SavedNews(now.toInstant().toEpochMilli(), news("a"), version = 2)
        assertEquals(listOf("b"), addNews(old, news("a", "b"), now.plusDays(1), false).titles())
        assertEquals(listOf("a", "b"), addNews(old, news("a", "b"), now, false).titles())
    }

    @Test
    fun articlesAreRecognizedByTheirNumber() {
        fun key(url: String) = NewsItem("", url = url).key
        assertEquals(key("https://example.com/ticker-40-514789244253"), key("https://example.com/ticker-new-41-514789244253"))
        assertEquals("https://example.com/review-2026", key("https://example.com/review-2026"))
    }

    @Test
    fun damagedFileIsReplaced() {
        file.writeText("{\"GUARDIAN\": oops")
        assertNotNull(open().getValue(Source.GUARDIAN).saved)
        open()
        assertEquals(emptyList<Source>(), fetched)
    }
}

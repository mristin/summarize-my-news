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
                News(listOf(NewsItem("$source on ${now.toLocalDate()}", url = "https://example.com")))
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
        file.writeText(file.readText().replace(",\"version\":2", ""))
        broken += Source.GUARDIAN
        assertEquals("GUARDIAN on 2026-12-22", open().title(Source.GUARDIAN))
        assertEquals(Source.entries, fetched)
        broken.clear()
        open()
        assertEquals(listOf(Source.GUARDIAN), fetched)
    }

    @Test
    fun damagedFileIsReplaced() {
        file.writeText("{\"GUARDIAN\": oops")
        assertNotNull(open().getValue(Source.GUARDIAN).saved)
        open()
        assertEquals(emptyList<Source>(), fetched)
    }
}

package ch.ristin.news

import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.MapSerializer

@Serializable
enum class Source(
    val label: String,
    /** The latest columns are shown every day, also if they are not new. */
    val alwaysShowsColumns: Boolean = false,
) {
    HACKER_NEWS("HN"),
    GUARDIAN("Guardian"),
    TAGES_ANZEIGER("Tagi"),
    DANAS("Danas", alwaysShowsColumns = true),
    VLAST("Kazakhstan"),
    EURASIANET("Eurasia"),
    CHILE("Chile"),
}

@Serializable
data class News(
    val items: List<NewsItem>,
    /** Opinion pieces with author and full text, grouped by author, newest first. */
    val columns: List<NewsItem> = emptyList(),
)

/** How many calendar days of news to keep, including today. */
private const val DAYS = 20

/** Increase this when the app keeps more of the news, so that today's news is fetched again after an update. */
private const val NEWS_VERSION = 3

/** What was new on an earlier day. */
@Serializable
data class NewsDay(val fetchedAtMillis: Long, val news: News)

/** The first and the last day on which an item was fetched, as days since 1970. */
@Serializable
data class Seen(val first: Long, val last: Long)

/** Files from before there were versions count as version 1. */
@Serializable
data class SavedNews(
    val fetchedAtMillis: Long,
    /** Only what was not there on an earlier day, except for [Source.alwaysShowsColumns]. */
    val news: News,
    val version: Int = 1,
    /** Newest first. */
    val earlier: List<NewsDay> = emptyList(),
    /**
     * By [NewsItem.key]. Kept apart from the news, because some sites offer an article for longer
     * than [DAYS], and it must not become new again when its day is deleted.
     */
    val seen: Map<String, Seen> = emptyMap(),
)

/** Adds what was [fetched] at [now] to the news [saved] before. Fetching again on the same day replaces that day. */
internal fun addNews(saved: SavedNews?, fetched: News, now: ZonedDateTime, keepColumns: Boolean): SavedNews {
    val today = now.toLocalDate().toEpochDay()
    fun day(millis: Long) = epochDay(millis, now.zone)

    val seenBefore = saved?.seen.orEmpty().ifEmpty {
        // Older versions of the app did not save this.
        saved?.run { (news.items + news.columns).associate { it.key to Seen(day(fetchedAtMillis), day(fetchedAtMillis)) } }
            .orEmpty()
    }
    fun isNew(item: NewsItem) = (seenBefore[item.key]?.first ?: today) >= today
    val seenToday = (fetched.items + fetched.columns).associate { it.key to Seen(seenBefore[it.key]?.first ?: today, today) }

    val previous = saved?.run { NewsDay(fetchedAtMillis, if (keepColumns) news.copy(columns = emptyList()) else news) }
    return SavedNews(
        fetchedAtMillis = now.toInstant().toEpochMilli(),
        news = News(fetched.items.filter(::isNew), fetched.columns.filter { keepColumns || isNew(it) }),
        version = NEWS_VERSION,
        earlier = (listOfNotNull(previous) + saved?.earlier.orEmpty()).filter {
            day(it.fetchedAtMillis) in today - DAYS + 1..<today && (it.news.items.isNotEmpty() || it.news.columns.isNotEmpty())
        },
        seen = (seenBefore + seenToday).filterValues { it.last > today - DAYS },
    )
}

private fun epochDay(millis: Long, zone: ZoneId) = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate().toEpochDay()

data class SourceView(
    val saved: SavedNews? = null,
    val loading: Boolean = false,
    val error: String? = null,
)

/**
 * Fetches each source at most once per calendar day.
 *
 * Call [refresh] from the thread of [scope]; all state changes happen there.
 */
class NewsRepository(
    file: File,
    private val scope: CoroutineScope,
    private val now: () -> ZonedDateTime = ZonedDateTime::now,
    private val fetch: suspend (Source) -> News,
) {
    private val store = JsonFile(file, MapSerializer(Source.serializer(), SavedNews.serializer()))
    private val mutableViews = store.load().orEmpty().let { saved ->
        MutableStateFlow(Source.entries.associateWith { SourceView(saved[it]) })
    }
    val views: StateFlow<Map<Source, SourceView>> = mutableViews.asStateFlow()

    /** Fetches every source that has no news from today and this version of the app yet and is not being fetched already. */
    fun refresh() = Source.entries.forEach(::refresh)

    fun refresh(source: Source) {
        val view = views.value.getValue(source)
        if (view.loading || view.saved?.isCurrent() == true) return
        change(source) { it.copy(loading = true, error = null) }
        scope.launch {
            try {
                val news = addNews(view.saved, fetch(source), now(), source.alwaysShowsColumns)
                change(source) { SourceView(news) }
            } catch (e: IOException) {
                fail(source, e)
            } catch (e: SerializationException) {
                fail(source, e)
            }
            withContext(Dispatchers.IO) {
                store.save { views.value.mapNotNull { (key, view) -> view.saved?.let { key to it } }.toMap() }
            }
        }
    }

    private fun SavedNews.isCurrent(): Boolean {
        if (version != NEWS_VERSION) return false
        val now = now()
        return epochDay(fetchedAtMillis, now.zone) == now.toLocalDate().toEpochDay()
    }

    private fun fail(source: Source, e: Exception) =
        change(source) { it.copy(loading = false, error = e.message ?: e.javaClass.simpleName) }

    private fun change(source: Source, block: (SourceView) -> SourceView) =
        mutableViews.update { it + (source to block(it.getValue(source))) }
}

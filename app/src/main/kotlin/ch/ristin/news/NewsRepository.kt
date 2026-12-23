package ch.ristin.news

import java.io.File
import java.io.IOException
import java.time.Instant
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
enum class Source(val label: String) {
    HACKER_NEWS("HN"),
    GUARDIAN("Guardian"),
    TAGES_ANZEIGER("Tagi"),
    DANAS("Danas"),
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

/** Increase this when the app keeps more of the news, so that today's news is fetched again after an update. */
private const val NEWS_VERSION = 2

/** Files from before there were versions count as version 1. */
@Serializable
data class SavedNews(val fetchedAtMillis: Long, val news: News, val version: Int = 1)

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
                val news = SavedNews(now().toInstant().toEpochMilli(), fetch(source), NEWS_VERSION)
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
        return Instant.ofEpochMilli(fetchedAtMillis).atZone(now.zone).toLocalDate() == now.toLocalDate()
    }

    private fun fail(source: Source, e: Exception) =
        change(source) { it.copy(loading = false, error = e.message ?: e.javaClass.simpleName) }

    private fun change(source: Source, block: (SourceView) -> SourceView) =
        mutableViews.update { it + (source to block(it.getValue(source))) }
}

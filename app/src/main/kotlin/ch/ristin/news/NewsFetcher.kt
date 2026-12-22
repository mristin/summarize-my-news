package ch.ristin.news

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request

private const val HN_POSTS = 100
private const val HN_PARALLEL_REQUESTS = 8
private const val HN_TEXT_LENGTH = 300
private const val HN_COMMENTS = 300

/** How many comments to try, because the first ones may have been removed. */
private const val HN_TOP_COMMENT_ATTEMPTS = 3

class NewsFetcher(
    private val guardianUrl: String = "https://www.theguardian.com/international/rss",
    private val tagesAnzeigerUrl: String =
        "https://partner-feeds.publishing.tamedia.ch/rss/tagesanzeiger/front",
    private val hackerNewsUrl: String = "https://hacker-news.firebaseio.com/v0",
    private val commentsUrl: String = "https://hn.algolia.com/api/v1/items",
    private val danasUrl: String = "https://www.danas.rs/feed/",
    private val columnistUrl: String = "https://www.danas.rs/kolumnista",
) {
    private val client = OkHttpClient.Builder().callTimeout(30, TimeUnit.SECONDS).build()
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun guardian(): List<NewsItem> = rss(guardianUrl)

    suspend fun tagesAnzeiger(): List<NewsItem> = rss(tagesAnzeigerUrl)

    suspend fun danas(): List<NewsItem> = rss(danasUrl)

    /** The latest columns of every [Columnist]. The feeds have only abstracts, so each page is fetched. */
    suspend fun danasColumns(): List<NewsItem> = coroutineScope {
        Columnist.entries.map { columnist ->
            async {
                rss("$columnistUrl/${columnist.slug}/feed/").take(columnist.columns).map {
                    it.copy(author = columnist.fullName, fullText = parseDanasColumn(get(it.url)))
                }
            }
        }.awaitAll().flatten()
    }

    /** The top posts in front page order. Fails if any request fails, so no post is lost silently. */
    suspend fun hackerNews(): List<NewsItem> = coroutineScope {
        val ids = json.decodeFromString<List<Long>>(get("$hackerNewsUrl/topstories.json"))
        val permits = Semaphore(HN_PARALLEL_REQUESTS)
        ids.take(HN_POSTS)
            .map { id ->
                async { permits.withPermit { hnItem(id)?.let { it.toNewsItem(topComment(it)) } } }
            }
            .awaitAll()
            .filterNotNull()
            .ifEmpty { throw IOException("Hacker News returned no posts") }
    }

    /** The API answers "null" for some removed posts and comments. */
    private suspend fun hnItem(id: Long): HnItem? = json.decodeFromString(get("$hackerNewsUrl/item/$id.json"))

    /** Not essential, so a failure here does not lose the post. */
    private suspend fun topComment(post: HnItem): TopComment? = try {
        post.kids.take(HN_TOP_COMMENT_ATTEMPTS).firstNotNullOfOrNull { hnItem(it)?.toTopComment() }
    } catch (_: IOException) {
        null
    }

    /**
     * Up to 300 comments of a post, best first. Hacker News does not publish comment scores, only
     * the order of the top-level comments. So those come first, then their replies level by level.
     */
    suspend fun comments(postId: Long): List<Comment> = coroutineScope {
        val ranking = async { hnItem(postId)?.kids.orEmpty() }
        // This service returns the whole discussion at once, but sorted by date.
        val tree = json.decodeFromString<CommentTree>(get("$commentsUrl/$postId"))
        val rank = ranking.await().withIndex().associate { it.value to it.index }
        var level = tree.children.sortedBy { rank[it.id] ?: Int.MAX_VALUE }
        buildList {
            while (level.isNotEmpty() && size < HN_COMMENTS) {
                level.forEach { if (!it.text.isNullOrBlank()) add(Comment(it.id, it.text)) }
                level = level.flatMap { it.children }
            }
        }.take(HN_COMMENTS)
    }

    private suspend fun rss(url: String): List<NewsItem> =
        parseRss(get(url)).ifEmpty { throw IOException("No news items in $url") }

    private suspend fun get(url: String): String = runInterruptible(Dispatchers.IO) {
        client.newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code} from $url")
            response.body!!.string()
        }
    }
}

@Serializable
private data class HnItem(
    val id: Long,
    val title: String? = null,
    val url: String? = null,
    val text: String? = null,
    val time: Long? = null,
    val score: Int = 0,
    val descendants: Int = 0,
    val kids: List<Long> = emptyList(),
    val dead: Boolean = false,
    val deleted: Boolean = false,
) {
    private val shortText get() = text?.let(::htmlToText)?.ifEmpty { null }?.let(::shorten)

    fun toTopComment(): TopComment? = if (dead || deleted) null else shortText?.let { TopComment(id, it) }

    fun toNewsItem(topComment: TopComment?): NewsItem? {
        if (dead || deleted || title.isNullOrBlank()) return null
        val info = HnInfo(id, score, descendants, topComment)
        return NewsItem(
            title = title,
            abstract = shortText,
            url = url?.takeIf(::isWebUrl) ?: info.discussionUrl,
            publishedAtMillis = time?.times(1000),
            hn = info,
        )
    }
}

@Serializable
private data class CommentTree(
    val id: Long, val text: String? = null, val children: List<CommentTree> = emptyList(),
)

private fun shorten(text: String) =
    if (text.length <= HN_TEXT_LENGTH) text
    else text.take(HN_TEXT_LENGTH).substringBeforeLast(' ') + "…"

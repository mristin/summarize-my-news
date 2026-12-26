package ch.ristin.news

import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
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
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/** The first two pages of Hacker News. */
private const val HN_POSTS = 60
private const val HN_PARALLEL_REQUESTS = 8
private const val HN_TEXT_LENGTH = 2048
private const val HN_COMMENTS = 300
private const val MIN_TEXT_BESIDE_LINKS = 50
private const val VLAST_ENGLISH_ARTICLES = 10
private const val DIPLOMATIQUE_ARTICLES = 5
private const val DESCONCIERTO_ARTICLES = 25
private const val TAGES_ANZEIGER_PARALLEL_REQUESTS = 8
private const val DESCONCIERTO_PARALLEL_REQUESTS = 4

/** El Ciudadano starts its translations with these words. */
private val TRANSLATION_NOTES = listOf("Original article:", "Originalbeitrag:", "原文:")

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
    private val vlastUrl: String = "https://vlast.kz/feed/",
    private val eurasianetUrl: String = "https://eurasianet.org/rss",
    private val desconciertoUrl: String = "https://eldesconcierto.cl/sitemap-news.xml",
    private val diplomatiqueUrl: String = "https://www.lemondediplomatique.cl/rss/",
    private val sigloUrl: String = "https://elsiglo.cl/feed/",
    private val ciudadanoUrl: String = "https://www.elciudadano.com/feed/",
) {
    private val client = OkHttpClient.Builder()
        // Some sites need more than ten seconds to answer.
        .readTimeout(40, TimeUnit.SECONDS)
        .callTimeout(60, TimeUnit.SECONDS)
        .build()

    /** The article pages of Tages-Anzeiger redirect forever unless their cookies are sent back. */
    private val clientWithCookies = client.newBuilder().cookieJar(MemoryCookieJar()).build()
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun guardian(): List<NewsItem> = rss(guardianUrl)

    /** The feed does not tell what is sports, so each page is asked. */
    suspend fun tagesAnzeiger(): List<NewsItem> = coroutineScope {
        val permits = Semaphore(TAGES_ANZEIGER_PARALLEL_REQUESTS)
        rss(tagesAnzeigerUrl)
            .map { item -> async { permits.withPermit { item.takeUnless { hasSportPage(it) } } } }
            .awaitAll()
            .filterNotNull()
    }

    /** If the page cannot be fetched, the article is kept. */
    private suspend fun hasSportPage(item: NewsItem): Boolean = try {
        isSportPage(get(item.url, clientWithCookies))
    } catch (_: IOException) {
        false
    }

    suspend fun danas(): List<NewsItem> = rss(danasUrl)

    /** The latest articles in English, then the news in Russian. */
    suspend fun vlast(): List<NewsItem> =
        rss("$vlastUrl?category=english").take(VLAST_ENGLISH_ARTICLES) + rss("$vlastUrl?category=novosti")

    suspend fun eurasianet(): List<NewsItem> = rss(eurasianetUrl)

    /** One site that does not work must not hide the others, so this fails only if all of them do. */
    suspend fun chile(): News = coroutineScope {
        val columns = async { runCatching { leMondeDiplomatique() } }
        val news = listOf<Pair<String, suspend () -> List<NewsItem>>>(
            "El Desconcierto" to ::elDesconcierto, "El Siglo" to ::elSiglo, "El Ciudadano" to ::elCiudadano,
        ).map { (name, fetch) -> async { runCatching { fetch().map { it.copy(author = name) } } } }.awaitAll()
        val results = news + columns.await()
        results.forEach { result -> result.exceptionOrNull()?.let { if (it !is IOException) throw it } }
        if (results.all { it.isFailure }) throw results.first().exceptionOrNull()!!
        News(news.flatMap { it.getOrDefault(emptyList()) }, columns = columns.await().getOrDefault(emptyList()))
    }

    suspend fun elSiglo(): List<NewsItem> = rss(sigloUrl, withExcerpt = true)

    /** Two pages, because about half of the articles are translations of the others. */
    suspend fun elCiudadano(): List<NewsItem> =
        (rss(ciudadanoUrl, withExcerpt = true) + rss("$ciudadanoUrl?paged=2", withExcerpt = true)).distinctBy { it.url }
            .filterNot { item -> TRANSLATION_NOTES.any { item.abstract.orEmpty().startsWith(it) } }

    /** The Chilean edition. */
    suspend fun leMondeDiplomatique(): List<NewsItem> =
        rss(diplomatiqueUrl, withExcerpt = true).take(DIPLOMATIQUE_ARTICLES)
            .map { it.copy(author = "Le Monde diplomatique") }

    /** There is no feed, but a list of recent articles for search engines. The texts are on the pages. */
    suspend fun elDesconcierto(): List<NewsItem> = coroutineScope {
        val permits = Semaphore(DESCONCIERTO_PARALLEL_REQUESTS)
        parseNewsSitemap(get(desconciertoUrl))
            .filterNot { "/tendencias/" in it.url }
            .take(DESCONCIERTO_ARTICLES)
            .ifEmpty { throw IOException("No news items in $desconciertoUrl") }
            .map { async { permits.withPermit { withTextFromPage(it) } } }
            .awaitAll()
    }

    /** Not essential, so a failure here does not lose the article. */
    private suspend fun withTextFromPage(item: NewsItem): NewsItem = try {
        val html = get(item.url)
        item.copy(abstract = parsePageDescription(html), fullText = excerpt(html, "article.article-body p"))
    } catch (_: IOException) {
        item
    }

    /** The latest columns of every [Columnist]. The feeds have only abstracts, so each page is fetched. */
    suspend fun danasColumns(): List<NewsItem> = coroutineScope {
        Columnist.entries.map { columnist ->
            async {
                rss("$columnistUrl/${columnist.slug}/feed/", withSport = true).take(columnist.columns).map {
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

    private suspend fun rss(url: String, withExcerpt: Boolean = false, withSport: Boolean = false): List<NewsItem> =
        parseRss(get(url), withExcerpt, withSport).ifEmpty { throw IOException("No news items in $url") }

    private suspend fun get(url: String, client: OkHttpClient = this.client): String = runInterruptible(Dispatchers.IO) {
        client.newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code} from $url")
            response.body!!.string()
        }
    }
}

/** Keeps cookies until the app is closed. */
private class MemoryCookieJar : CookieJar {
    private val cookies = ConcurrentHashMap<String, Cookie>()

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) =
        cookies.forEach { this.cookies["${it.domain}${it.path} ${it.name}"] = it }

    override fun loadForRequest(url: HttpUrl): List<Cookie> =
        cookies.values.filter { it.matches(url) && it.expiresAt > System.currentTimeMillis() }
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
    private val shortText get() = text?.let(::hnParagraphs)?.let { shorten(it, HN_TEXT_LENGTH) }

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

private val LINK = Regex("https?://\\S+")

/** Removes web addresses. If little else is left, the text was only a list of links. */
internal fun withoutLinks(text: String): String? {
    val rest = text.replace(LINK, "").replace(Regex("\\s+"), " ").trim()
    val minLength = if (LINK in text) MIN_TEXT_BESIDE_LINKS else 1
    return rest.takeIf { it.length >= minLength }
}

/** Hacker News separates paragraphs with "<p>". Those that are only links are left out. */
private fun hnParagraphs(html: String): String? =
    html.split("<p>").mapNotNull { withoutLinks(htmlToText(it)) }.joinToString("\n\n").ifEmpty { null }

/** At most [length] characters, cut between words. */
internal fun shorten(text: String, length: Int) =
    if (text.length <= length) text else text.take(length - 1).substringBeforeLast(' ').trimEnd() + "…"

package ch.ristin.news

import kotlinx.serialization.Serializable

@Serializable
data class NewsItem(
    val title: String,
    val abstract: String? = null,
    val url: String,
    val publishedAtMillis: Long? = null,
    val hn: HnInfo? = null,
    /** The text to read in the app: a complete column, or the beginning of an article. */
    val fullText: String? = null,
    val author: String? = null,
) {
    /** Recognizes the item on another day. Tages-Anzeiger can change the words in an address, but not the number. */
    val key: String get() = hn?.id?.toString() ?: ARTICLE_NUMBER.find(url)?.value ?: url
}

private val ARTICLE_NUMBER = Regex("(?<=-)\\d{9,}$")

@Serializable
data class HnInfo(val id: Long, val points: Int, val comments: Int, val topComment: TopComment? = null) {
    val discussionUrl: String get() = hnUrl(id)
}

/** The first comment in Hacker News order, shortened. */
@Serializable
data class TopComment(val id: Long, val text: String)

/** The page of a post or a comment. */
fun hnUrl(id: Long) = "https://news.ycombinator.com/item?id=$id"

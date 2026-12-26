package ch.ristin.news

import java.time.Instant
import java.time.format.DateTimeFormatter
import org.jsoup.Jsoup
import org.jsoup.parser.Parser

/** Vlast.kz: "Read this article in Russian". */
private const val OTHER_LANGUAGE = "Читайте этот материал"

/** El Ciudadano starts every abstract with its own name. */
private const val SITE_NAME = "El Ciudadano"

/** Shorter paragraphs at the start of an article are headings or notes. */
private const val MIN_ARTICLE_PARAGRAPH = 60

private const val EXCERPT_PARAGRAPHS = 3
private const val EXCERPT_LENGTH = 2048

/** WordPress ends articles in feeds with "La entrada … se publicó primero en …". */
private const val WORDPRESS_FOOTER = "La entrada "

/** Parses an RSS feed, keeping feed order and skipping sports and items without a title or a web link. */
fun parseRss(xml: String, withExcerpt: Boolean = false, withSport: Boolean = false): List<NewsItem> =
    Jsoup.parse(xml, "", Parser.xmlParser()).select("channel > item").mapNotNull { item ->
        fun text(tag: String) =
            item.children().firstOrNull { it.tagName() == tag }?.wholeText()?.trim().orEmpty()

        val title = htmlToText(text("title"))
        val url = text("link")
        if (title.isEmpty() || !isWebUrl(url)) return@mapNotNull null
        val categories = item.children().filter { it.tagName() == "category" }.map { it.wholeText() }
        if (!withSport && isSport(url, categories)) return@mapNotNull null
        NewsItem(
            title = title,
            // Some feeds have only the whole article.
            abstract = firstParagraph(text("description")) ?: firstParagraph(text("content:encoded"), MIN_ARTICLE_PARAGRAPH),
            url = url,
            publishedAtMillis = parseDate(text("pubDate").ifEmpty { text("dc:date") }),
            fullText = if (withExcerpt) excerpt(text("content:encoded")) else null,
        )
    }

/** The Guardian puts its abstract in the first paragraph; Tages-Anzeiger has plain text only. */
internal fun firstParagraph(html: String, minLength: Int = 1): String? {
    val body = Jsoup.parse(html).body()
    val paragraphs = body.select("p").ifEmpty { listOf(body) }
    return paragraphs.map { clean(it.text()) }.firstOrNull { it.length >= minLength && it != SITE_NAME && !it.startsWith(OTHER_LANGUAGE) }
}

/**
 * The beginning of an article: up to three paragraphs and 2048 characters, which takes at most
 * about three minutes to read. Headings, author lines and other short notes are left out.
 */
internal fun excerpt(html: String, selector: String = "p"): String? {
    val paragraphs = Jsoup.parse(html).select(selector).map { clean(it.text()) }
        .filter { it.length >= MIN_ARTICLE_PARAGRAPH && !it.startsWith(WORDPRESS_FOOTER) }
        .take(EXCERPT_PARAGRAPHS)
    val text = paragraphs.joinToString("\n\n")
    return when {
        text.isEmpty() -> null
        text.length <= EXCERPT_LENGTH -> text
        else -> text.take(EXCERPT_LENGTH - 1).substringBeforeLast(' ').trimEnd() + "…"
    }
}

/** Parses the list of articles that news sites publish for search engines, newest first. */
fun parseNewsSitemap(xml: String): List<NewsItem> =
    Jsoup.parse(xml, "", Parser.xmlParser()).select("url").mapNotNull { entry ->
        fun text(tag: String) =
            entry.allElements.firstOrNull { it.tagName() == tag }?.wholeText()?.trim().orEmpty()

        val title = htmlToText(text("news:title"))
        val url = text("loc")
        if (title.isEmpty() || !isWebUrl(url) || isSport(url)) null
        else NewsItem(title, url = url, publishedAtMillis = parseDate(text("news:publication_date")))
    }.sortedByDescending { it.publishedAtMillis ?: 0 }

/** The abstract that a page offers to other sites. */
fun parsePageDescription(html: String): String? =
    Jsoup.parse(html).selectFirst("meta[property=og:description]")?.attr("content")?.let(::clean)?.ifEmpty { null }

internal fun htmlToText(html: String): String = clean(Jsoup.parse(html).text())

/** Removes soft hyphens, which some titles and abstracts contain. */
private fun clean(text: String) = text.replace("\u00AD", "").trim()

internal fun isWebUrl(url: String) =
    url.startsWith("https://", ignoreCase = true) || url.startsWith("http://", ignoreCase = true)

/** The Guardian uses RFC 1123 dates, Tages-Anzeiger ISO 8601. */
private fun parseDate(text: String): Long? =
    runCatching { Instant.parse(text) }
        .recoverCatching { Instant.from(DateTimeFormatter.RFC_1123_DATE_TIME.parse(text)) }
        .getOrNull()?.toEpochMilli()

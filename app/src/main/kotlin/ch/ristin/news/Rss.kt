package ch.ristin.news

import java.time.Instant
import java.time.format.DateTimeFormatter
import org.jsoup.Jsoup
import org.jsoup.parser.Parser

/** Parses an RSS feed, keeping feed order and skipping items without a title or a web link. */
fun parseRss(xml: String): List<NewsItem> =
    Jsoup.parse(xml, "", Parser.xmlParser()).select("channel > item").mapNotNull { item ->
        fun text(tag: String) =
            item.children().firstOrNull { it.tagName() == tag }?.wholeText()?.trim().orEmpty()

        val title = htmlToText(text("title"))
        val url = text("link")
        if (title.isEmpty() || !isWebUrl(url)) return@mapNotNull null
        NewsItem(
            title = title,
            abstract = firstParagraph(text("description")),
            url = url,
            publishedAtMillis = parseDate(text("pubDate")),
        )
    }

/** The Guardian puts its abstract in the first paragraph; Tages-Anzeiger has plain text only. */
internal fun firstParagraph(html: String): String? {
    val body = Jsoup.parse(html).body()
    val paragraph = body.select("p").firstOrNull { it.text().isNotBlank() } ?: body
    return clean(paragraph.text()).ifEmpty { null }
}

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

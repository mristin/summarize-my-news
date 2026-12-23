package ch.ristin.news

import org.jsoup.Jsoup

/** Danas adds this notice to every opinion piece. */
private const val NOTICE = "Stavovi autora u rubrici"

/** [columns] is how many of the latest columns to keep; it depends on how often the author writes. */
enum class Columnist(val fullName: String, val slug: String, val columns: Int) {
    KISJUHAS("Aleksej Kišjuhas", "aleksej-kisjuhas", 4),
    VIDOJKOVIC("Marko Vidojković", "marko-vidojkovic", 5),
    MARCELO("Marko Šelić Marčelo", "marko-selic-marcelo", 4),
}

/**
 * The text of a column from its page on danas.rs, with a blank line between paragraphs.
 *
 * Takes only the introduction and the paragraphs next to it, which leaves out advertisements,
 * links to other columns and reader comments. Returns null if the page looks different.
 */
fun parseDanasColumn(html: String): String? {
    val intro = Jsoup.parse(html).selectFirst(".post-intro-content") ?: return null
    return intro.parent()!!.children()
        .flatMap { if (it === intro) it.select("p") else listOf(it) }
        .filter { it.tagName() in setOf("p", "h2", "h3", "h4") }
        .map { it.text().replace("\u00AD", "").trim() }
        .filter { it.isNotEmpty() && !it.startsWith(NOTICE) }
        .joinToString("\n\n")
        .ifEmpty { null }
}

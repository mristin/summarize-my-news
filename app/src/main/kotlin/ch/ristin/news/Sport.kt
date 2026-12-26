package ch.ristin.news

private val SPORT_SECTIONS = setOf("sport", "football", "deportes")

/** Tages-Anzeiger names the section of an article only in the data for search engines on its page. */
private val SPORT_PAGE = Regex("\"articleSection\"\\s*:\\s*\"sport\\b", RegexOption.IGNORE_CASE)

/** Whether the publisher itself files an article under sports, by a folder in the address or a category. */
internal fun isSport(url: String, categories: List<String> = emptyList()): Boolean {
    val folders = url.substringAfter("://").split('/').drop(1).dropLast(1)
    return (folders + categories).any { it.trim().lowercase() in SPORT_SECTIONS }
}

internal fun isSportPage(html: String) = SPORT_PAGE.containsMatchIn(html)

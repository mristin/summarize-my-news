package ch.ristin.news

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RssTest {
    private fun feed(items: String) =
        """<?xml version="1.0" encoding="utf-8"?><rss version="2.0"><channel>
        <title>Feed</title><link>https://example.com</link>$items</channel></rss>"""

    @Test
    fun guardianStyleKeepsOnlyTheFirstParagraph() {
        val item = parseRss(
            feed(
                """<item><title>Tea &amp;amp; ‘cake’</title><link>https://example.com/a</link>
                <description>&lt;p&gt;Short &lt;b&gt;summary&lt;/b&gt;&lt;/p&gt;&lt;p&gt;Body&lt;/p&gt;</description>
                <pubDate>Tue, 22 Dec 2026 18:11:03 GMT</pubDate></item>"""
            )
        ).single()
        assertEquals("Tea & ‘cake’", item.title)
        assertEquals("Short summary", item.abstract)
        assertEquals("https://example.com/a", item.url)
        assertEquals(Instant.parse("2026-12-22T18:11:03Z").toEpochMilli(), item.publishedAtMillis)
    }

    @Test
    fun tagesAnzeigerStyleReadsCdataAndDropsSoftHyphens() {
        val item = parseRss(
            feed(
                """<item><title>Zürich: «Hallo»</title><link>https://example.com/b</link>
                <description><![CDATA[Der Hitze${'\u00AD'}sommer & mehr]]></description>
                <pubDate>2026-12-22T18:11:03.000Z</pubDate></item>"""
            )
        ).single()
        assertEquals("Zürich: «Hallo»", item.title)
        assertEquals("Der Hitzesommer & mehr", item.abstract)
        assertEquals(Instant.parse("2026-12-22T18:11:03Z").toEpochMilli(), item.publishedAtMillis)
    }

    @Test
    fun articleReplacesAMissingAbstract() {
        val first = "The first real paragraph of an article is a good replacement for its abstract."
        val item = parseRss(
            feed(
                """<item><title>A</title><link>https://example.com/a</link>
                <description><![CDATA[<p>Читайте этот материал на русском.</p>]]></description>
                <content:encoded><![CDATA[<p></p><p>Heading</p><p>$first</p><p>Second.</p>]]></content:encoded></item>"""
            )
        ).single()
        assertEquals(first, item.abstract)
    }

    @Test
    fun skipsUnsafeLinksAndItemsWithoutTitle() {
        val items = parseRss(
            feed(
                """<item><title>Bad</title><link>javascript:alert(1)</link></item>
                <item><link>https://example.com/no-title</link></item>
                <item><title>Good</title><link>https://example.com/c</link></item>"""
            )
        )
        assertEquals(listOf("Good"), items.map { it.title })
        assertNull(items.single().abstract)
        assertNull(items.single().publishedAtMillis)
    }

    @Test
    fun skipsSportsByAddressOrCategory() {
        val xml = feed(
            """<item><title>Address</title><link>https://example.com/football/2026/a</link></item>
            <item><title>Category</title><link>https://example.com/b</link><category><![CDATA[ Sport]]></category></item>
            <item><title>Not sports</title><link>https://example.com/world/sport</link><category>Transport</category></item>"""
        )
        assertEquals(listOf("Not sports"), parseRss(xml).map { it.title })
        assertEquals(3, parseRss(xml, withSport = true).size)
    }

    @Test
    fun somethingThatIsNotAFeedGivesNoItems() {
        assertEquals(emptyList<NewsItem>(), parseRss("<html><body>Forbidden</body></html>"))
    }
}

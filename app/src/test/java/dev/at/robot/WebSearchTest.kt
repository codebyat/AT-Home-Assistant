package dev.at.robot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebSearchTest {
    @Test fun parsesGoogleNewsRssAndCleansHtml() {
        val rss = """
            <rss><channel>
              <item>
                <title><![CDATA[India wins match &amp; series - ESPNcricinfo]]></title>
                <pubDate>Mon, 21 Dec 2026 01:00:00 GMT</pubDate>
              </item>
              <item>
                <title>Parliament session highlights &#39;26 - The Hindu</title>
                <pubDate>Sun, 20 Dec 2026 18:30:00 GMT</pubDate>
              </item>
            </channel></rss>
        """.trimIndent()
        val items = WebSearch.parseGoogleNewsRss(rss, 5)
        assertEquals(2, items.size)
        assertEquals("India wins match & series - ESPNcricinfo (Mon, 21 Dec 2026)", items[0])
        assertEquals("Parliament session highlights '26 - The Hindu (Sun, 20 Dec 2026)", items[1])
    }

    @Test fun parsesDuckDuckGoLiteAndInstantAnswer() {
        val html = """
            <table>
              <tr><td><a class="result-link" href="#">Gold Rate Today</a></td></tr>
              <tr><td class="result-snippet">24K gold price is <b>Rs 78,500</b> per 10g.</td></tr>
            </table>
        """.trimIndent()
        val lite = WebSearch.parseDuckDuckGoLite(html, 4)
        assertEquals(1, lite.size)
        assertEquals("Gold Rate Today: 24K gold price is Rs 78,500 per 10g.", lite[0])

        val instant = WebSearch.parseDuckDuckGoInstant("""{"Heading":"Delhi","AbstractText":"Capital of India."}""")
        assertEquals("Delhi: Capital of India.", instant)
        assertTrue(WebSearch.looksLikeNews("latest India election news"))
        assertFalse(WebSearch.looksLikeNews("recipe for paneer tikka"))
    }
}

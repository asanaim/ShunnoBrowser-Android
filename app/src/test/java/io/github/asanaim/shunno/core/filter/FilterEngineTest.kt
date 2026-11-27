package io.github.asanaim.shunno.core.filter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File

class FilterEngineTest {
    private fun engine(text: String, stats: FilterStats = FilterStats()): FilterEngine {
        val b = FilterEngine.Builder()
        FilterParser.parse(text, b, stats)
        return b.build()
    }

    private val rules = """
        ! comment
        [Adblock Plus 2.0]
        ||ads.example.net^
        ||tracker.com^${'$'}third-party
        ||cdn.site.org/ads/*
        /banner/*/img^
        -ad-unit-
        @@||ads.example.net/allowed^
        ||forced.com^${'$'}important
        @@||forced.com^
        ||only-on.com^${'$'}domain=news.com|~sports.news.com
        0.0.0.0 hosts-file.com
        news.com##.ad-box
        ##.generic-ad
        example.com#?#div:has-text(Ad)
        ||popup.com^${'$'}popup
        /^regex$/
    """.trimIndent()

    @Test fun networkMatching() {
        val stats = FilterStats()
        val e = engine(rules, stats)
        assertTrue(e.shouldBlock("https://ads.example.net/x.js", "site.com"))
        assertTrue(e.shouldBlock("https://sub.ads.example.net/x.js", "site.com"))
        assertFalse(e.shouldBlock("https://notads.example.net/x.js", "site.com"))
        assertFalse(e.shouldBlock("https://ads.example.net/allowed/x", "site.com"))
        assertTrue(e.shouldBlock("https://tracker.com/p", "site.com"))
        assertFalse(e.shouldBlock("https://tracker.com/p", "www.tracker.com"))
        assertFalse(e.shouldBlock("https://tracker.com/p", null))
        assertTrue(e.shouldBlock("https://cdn.site.org/ads/1.png", "x.com"))
        assertFalse(e.shouldBlock("https://cdn.site.org/img/1.png", "x.com"))
        assertTrue(e.shouldBlock("https://any.com/banner/300/img?a=1", "x.com"))
        assertFalse(e.shouldBlock("https://any.com/banner/300/img.gif", "x.com")) // ^ does not match '.'
        assertTrue(e.shouldBlock("https://any.com/x-ad-unit-1.js", "x.com"))
        assertTrue(e.shouldBlock("https://forced.com/a", "x.com"))
        assertTrue(e.shouldBlock("https://only-on.com/a", "www.news.com"))
        assertFalse(e.shouldBlock("https://only-on.com/a", "sports.news.com"))
        assertFalse(e.shouldBlock("https://only-on.com/a", "other.com"))
        assertTrue(e.shouldBlock("http://hosts-file.com/", "x.com"))
        assertFalse(e.shouldBlock("https://popup.com/", "x.com"))
        assertFalse(e.shouldBlock("about:blank", "x.com"))
        assertEquals(listOf(".ad-box"), e.cosmeticSelectors("www.news.com"))
        assertTrue(e.cosmeticSelectors("other.com").isEmpty())
        assertEquals(3, stats.unsupported) // #?#, $popup, /regex/
        assertEquals(2, stats.cosmetic)
        val css = e.cosmeticCss("www.news.com", listOf("generic-ad", "other"), emptyList())
        assertEquals(".ad-box{display:none!important}\n.generic-ad{display:none!important}", css)
        assertEquals("", e.cosmeticCss("x.com", listOf("unused"), listOf("none")))
        assertEquals("c:ad-slot", FilterParser.genericKey(".ad-slot > img"))
        assertEquals("i:banner", FilterParser.genericKey("#banner"))
        assertNull(FilterParser.genericKey("div[class^=ad]"))
    }

    @Test fun regexTranslation() {
        assertEquals("^[a-z][a-z0-9+.-]*://(?:[^/?#@]*@)?(?:[^/?#:]*\\.)?a\\.com/x(?:[^a-z0-9_.%-]|$)", FilterParser.toRegexSource("||a.com/x^"))
        assertEquals("^https://a/.*b$", FilterParser.toRegexSource("|https://a/*b|"))
        assertEquals("banner", FilterParser.bestToken("/banner/*/img^"))
        assertEquals("", FilterParser.bestToken("*ad*"))
    }

    @Test fun unsafeSelectorsRejected() {
        assertFalse(FilterParser.isSafeSelector("a{color:red}"))
        assertFalse(FilterParser.isSafeSelector("div:has-text(x)"))
        assertFalse(FilterParser.isSafeSelector("</style><script>"))
        assertTrue(FilterParser.isSafeSelector("div[id^=\"ad-\"] > .x:has(img)"))
    }

    @Test fun cacheRoundTripAndCorruption() {
        val e = engine(rules)
        val out = ByteArrayOutputStream()
        e.write(out, "k1")
        val bytes = out.toByteArray()
        val back = FilterEngine.read(bytes.inputStream(), "k1")!!
        assertTrue(back.shouldBlock("https://cdn.site.org/ads/1.png", "x.com"))
        assertFalse(back.shouldBlock("https://ads.example.net/allowed/x", "site.com"))
        assertEquals(e.ruleCount, back.ruleCount)
        assertEquals(e.cosmeticCss("news.com", listOf("generic-ad"), emptyList()), back.cosmeticCss("news.com", listOf("generic-ad"), emptyList()))
        assertNull(FilterEngine.read(bytes.inputStream(), "k2"))
        val damaged = bytes.copyOf().also { it[it.size - 3] = (it[it.size - 3] + 1).toByte() }
        assertNull(FilterEngine.read(damaged.inputStream(), "k1"))
        assertNull(FilterEngine.read(ByteArray(3).inputStream(), "k1"))
    }

    /** Runs only when real lists are given: -Dshunno.lists=/path/to/dir with easylist.txt etc. */
    @Test fun realListsBenchmark() {
        val dir = System.getProperty("shunno.lists")?.let(::File)
        assumeTrue(dir != null && dir.isDirectory)
        val files = dir!!.listFiles { f -> f.name.endsWith(".txt") }!!.sortedBy { it.name }
        val text = files.joinToString("\n") { it.readText() }
        val stats = FilterStats()
        repeat(2) { engine(text) } // warm up
        val t0 = System.nanoTime()
        val e = engine(text, stats)
        val parseMs = (System.nanoTime() - t0) / 1e6
        val out = ByteArrayOutputStream()
        e.write(out, "bench")
        val t1 = System.nanoTime()
        val cached = FilterEngine.read(out.toByteArray().inputStream(), "bench")!!
        val loadMs = (System.nanoTime() - t1) / 1e6
        val urls = listOf(
            "https://www.google-analytics.com/analytics.js", "https://pagead2.googlesyndication.com/pagead/js/adsbygoogle.js",
            "https://cdn.jsdelivr.net/npm/react@18/umd/react.production.min.js", "https://www.prothomalo.com/static/app.js",
            "https://static.xx.fbcdn.net/rsrc.php/v3/y4/r/abc.js", "https://i.ytimg.com/vi/abc/hqdefault.jpg",
            "https://securepubads.g.doubleclick.net/tag/js/gpt.js", "https://example.com/assets/banner/728/img.png",
        )
        repeat(20_000) { i -> cached.shouldBlock(urls[i % urls.size], "www.prothomalo.com") }
        val n = 200_000
        val t2 = System.nanoTime()
        var blocked = 0
        for (i in 0 until n) if (cached.shouldBlock(urls[i % urls.size], "www.prothomalo.com")) blocked++
        val usPerLookup = (System.nanoTime() - t2) / 1e3 / n
        println("BENCH files=${files.map { it.name }} rules=${stats.total} network=${stats.network} cosmetic=${stats.cosmetic} unsupported=${stats.unsupported}")
        println("BENCH parseMs=%.0f cacheBytes=%d cacheLoadMs=%.0f lookupUs=%.2f blockedShare=%.2f".format(parseMs, out.size(), loadMs, usPerLookup, blocked.toDouble() / n))
        assertTrue(cached.shouldBlock("https://www.google-analytics.com/analytics.js", "www.prothomalo.com"))
        assertTrue(cached.shouldBlock("https://pagead2.googlesyndication.com/pagead/js/adsbygoogle.js", "www.prothomalo.com"))
        assertFalse(cached.shouldBlock("https://cdn.jsdelivr.net/npm/react@18/umd/react.production.min.js", "www.prothomalo.com"))
    }
}

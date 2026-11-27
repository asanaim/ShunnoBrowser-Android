package io.github.asanaim.shunno.host

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure host logic that mirrors Windows behaviour (no Android runtime needed). */
class HostLogicTest {
    private val g = GlobalSettings()

    @Test fun sanitizeUrlMatchesWindows() {
        assertEquals(Store.NEWTAB, Support.sanitizeUrl("  ", g))
        assertEquals(Store.NEWTAB, Support.sanitizeUrl("about:newtab", g))
        assertEquals("https://example.com", Support.sanitizeUrl("example.com", g))
        assertEquals("https://e.com/a?id=1", Support.sanitizeUrl("https://e.com/a?utm_source=x&id=1", g))
        assertEquals("https://duckduckgo.com/?q=hello+world", Support.sanitizeUrl("hello world", g))
        assertTrue(Support.sanitizeUrl("javascript:alert(1)", g).startsWith("https://duckduckgo.com/?q="))
        assertTrue(Support.sanitizeUrl("file:///sdcard/x", g).startsWith("https://duckduckgo.com/?q="))
        assertEquals("http://localhost:8080", Support.sanitizeUrl("localhost:8080", g))
        g.activeSearchEngine = 1
        assertEquals("https://www.google.com/search?q=kotlin", Support.sanitizeUrl("kotlin", g))
    }

    @Test fun pageMayTargetBlocksLanFromPublicPages() {
        assertTrue(Support.pageMayTarget("https://site.com/", "https://cdn.example.com/v.mp4"))
        assertFalse(Support.pageMayTarget("https://site.com/", "http://192.168.1.1/admin"))
        assertFalse(Support.pageMayTarget("https://site.com/", "http://169.254.169.254/latest"))
        assertTrue(Support.pageMayTarget("http://192.168.1.1/", "http://192.168.1.1/file.bin"))
    }

    @Test fun downloadHelpers() {
        assertEquals(listOf("a01.jpg", "a02.jpg", "a03.jpg"), DlTask.expandWildcard("a[01-03].jpg"))
        assertEquals(101, DlTask.expandWildcard("p[1-999].png")!!.size)
        assertNull(DlTask.expandWildcard("no-range.jpg"))
        assertNull(DlTask.expandWildcard("x[a-b].jpg"))
        assertEquals("Videos", DlTask.category("movie.MKV"))
        assertEquals("Lossless Audio", DlTask.category("song.flac"))
        assertEquals("Programs", DlTask.category("app.apk"))
        assertEquals("Documents", DlTask.category("report.pdf"))
        assertEquals("1.5 MB", Support.size(1_572_864))
        assertEquals("2.00 GB", Support.size(2L shl 30))
    }

    @Test fun userScriptMatching() {
        assertEquals("example.com", UserScripts.parseMatch("// @match https://*.example.com/*\nalert(1)"))
        assertEquals("a.com,b.org", UserScripts.parseMatch("// @match a.com\n// @include https://b.org:8080/x\n// @matches nope"))
        assertEquals("*", UserScripts.parseMatch("console.log(1)"))
        assertEquals("*", UserScripts.normalize("*://*/*"))
        assertEquals(64, UserScripts.sha256("x".toByteArray()).length)
    }

    @Test fun updaterVersionOrder() {
        assertTrue(Updater.newer("1.2.0", "1.1.9"))
        assertTrue(Updater.newer("2.0", "1.9.9"))
        assertFalse(Updater.newer("1.0.0", "1.0.0"))
        assertFalse(Updater.newer("1.0.0", "1.0.1"))
    }

    @Test fun passwordOrigins() {
        assertEquals("https://accounts.example.com", Passwords.originOf("https://accounts.example.com/login?x=1"))
        assertNull(Passwords.originOf("javascript:alert(1)"))
        assertTrue(Passwords.sameSite("https://www.example.com", "https://example.com"))
        assertFalse(Passwords.sameSite("https://example.com", "http://example.com"))
        assertFalse(Passwords.sameSite("https://example.com", "https://example.com.evil.org"))
    }

    @Test fun rateLimiterCapsThroughput() {
        val r = RateLimiter()
        r.setLimit(200_000)
        val t0 = System.nanoTime()
        repeat(6) { r.acquire(100_000) } // 600 KB at 200 KB/s needs about 2 s
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertTrue("took $ms ms", ms >= 1500)
        r.setLimit(0)
        val t1 = System.nanoTime()
        repeat(100) { r.acquire(1_000_000) }
        assertTrue((System.nanoTime() - t1) / 1_000_000 < 200)
    }

    @Test fun sitePolicyFlagsMatchWindowsOrder() {
        val p = SitePolicy(imagesEnabled = false, fpProtect = false)
        assertEquals(listOf(true, true, true, true, false), p.pageFlags())
        assertTrue(SitePolicy().isDefault())
        assertTrue(SitePolicy().mobileUa)
    }
}

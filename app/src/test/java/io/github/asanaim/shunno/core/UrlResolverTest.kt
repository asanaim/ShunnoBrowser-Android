package io.github.asanaim.shunno.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UrlResolverTest {
    private val ddg = SearchEngine.DEFAULT
    private fun r(s: String) = UrlResolver.resolve(s, ddg)
    private fun isSearch(s: String) = r(s)!!.startsWith("https://duckduckgo.com/?q=")

    @Test fun urls() {
        assertEquals("https://example.com", r("example.com"))
        assertEquals("https://example.com/a?b=c", r("  example.com/a?b=c "))
        assertEquals("http://example.com", r("http://example.com"))
        assertEquals("https://bangla.gov.bd", r("bangla.gov.bd"))
        assertEquals("http://localhost:3000/x", r("localhost:3000/x"))
        assertEquals("http://192.168.0.1", r("192.168.0.1"))
        assertEquals("http://[::1]:8080", r("[::1]:8080"))
        assertEquals("https://example.com:8443", r("example.com:8443"))
        assertEquals("https://xn--p1ai.xn--p1ai", r("xn--p1ai.xn--p1ai"))
        assertEquals("about:blank", r("about:blank"))
    }

    @Test fun searches() {
        assertTrue(isSearch("hello world"))
        assertTrue(isSearch("kotlin"))
        assertTrue(isSearch("example.c0m"))
        assertTrue(isSearch("javascript:alert(1)"))
        assertTrue(isSearch("file:///etc/passwd"))
        assertTrue(isSearch("intent://x#Intent;end"))
        assertTrue(isSearch("data:text/html,<b>x</b>"))
        assertTrue(isSearch("http://"))
        assertEquals("https://duckduckgo.com/?q=a+%26+b", r("a & b"))
        assertNull(r("   "))
    }

    @Test fun customEngine() {
        assertEquals("https://s.example/?q=%s", SearchEngine.validateCustomTemplate("https://s.example/?q=%s"))
        assertNull(SearchEngine.validateCustomTemplate("http://s.example/?q=%s"))
        assertNull(SearchEngine.validateCustomTemplate("https://%s.example/"))
        assertNull(SearchEngine.validateCustomTemplate("https://s.example/?q="))
        assertNull(SearchEngine.validateCustomTemplate("https://s.example/?q=%s&r=%s"))
        assertEquals(SearchEngine.DEFAULT, SearchEngine.resolve("custom", "http://bad/%s"))
    }
}

package io.github.asanaim.shunno.host

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SearchTemplateTest {
    @Test fun typedAddressesAreMadeUsable() {
        assertEquals("https://duckduckgo.com/?q=%s", SearchEngineEntry.normalizeTemplate("https://duckduckgo.com/?q=%s"))
        assertEquals("https://duckduckgo.com/?q=%s", SearchEngineEntry.normalizeTemplate("duckduckgo.com/?q=%s"))
        assertEquals("https://duckduckgo.com/?q=%s", SearchEngineEntry.normalizeTemplate("http://duckduckgo.com/?q=%s"))
        assertEquals("https://www.youtube.com/results?search_query=%s", SearchEngineEntry.normalizeTemplate(" https://www.youtube.com/results?search_query= "))
    }

    @Test fun unusableAddressesAreRefused() {
        assertNull(SearchEngineEntry.normalizeTemplate("duckduckgo.com"))
        assertNull(SearchEngineEntry.normalizeTemplate("https://%s.evil.com/"))
        assertNull(SearchEngineEntry.normalizeTemplate("https://a.com/?q=%s&r=%s"))
        assertNull(SearchEngineEntry.normalizeTemplate("https://a.com/?q=%s x"))
        assertNull(SearchEngineEntry.normalizeTemplate(""))
    }
}

package io.github.asanaim.shunno.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UrlSanitizerTest {
    @Test fun stripsTrackingParams() {
        assertEquals("https://e.com/a?id=1#top", UrlSanitizer.sanitize("https://e.com/a?utm_source=x&id=1&fbclid=y#top"))
        assertEquals("https://e.com/a", UrlSanitizer.sanitize("https://e.com/a?gclid=1&UTM_Medium=2"))
        assertEquals("https://e.com/a?si=keep", UrlSanitizer.sanitize("https://e.com/a?si=keep"))
        assertEquals("https://youtu.be/x?t=3", UrlSanitizer.sanitize("https://youtu.be/x?si=abc&t=3"))
        assertEquals("https://e.com/a?q=1", UrlSanitizer.sanitize("https://e.com/a?q=1"))
        assertEquals("about:blank", UrlSanitizer.sanitize("about:blank"))
    }

    @Test fun amp() {
        assertEquals("https://example.com/news?id=1", UrlSanitizer.resolveAmp("https://www.google.com/amp/s/example.com/news?id=1"))
        assertEquals("https://example.com/news", UrlSanitizer.resolveAmp("https://amp.example.com/news"))
        assertNull(UrlSanitizer.resolveAmp("https://amp.co.uk/x"))
        assertNull(UrlSanitizer.resolveAmp("https://google.evil.com/amp/s/x.com"))
        assertNull(UrlSanitizer.resolveAmp("https://example.com/amp/s/x.com"))
    }
}

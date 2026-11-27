package io.github.asanaim.shunno.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HttpsPolicyTest {
    private var now = 0L
    private val p = HttpsPolicy(clock = { now })

    @Test fun upgradesPublicHttpOnly() {
        assertEquals(HttpsPolicy.Decision.Upgrade("https://example.com/a"), p.decide("http://example.com/a"))
        assertEquals(HttpsPolicy.Decision.Allow, p.decide("https://example.com/a"))
        assertEquals(HttpsPolicy.Decision.Allow, p.decide("http://192.168.1.1/"))
        assertEquals(HttpsPolicy.Decision.Allow, p.decide("http://router/"))
        p.enabled = false
        assertEquals(HttpsPolicy.Decision.Allow, p.decide("http://other.com/"))
    }

    @Test fun redirectBackToHttpWarns() {
        p.decide("http://loop.com/")
        now += 1000
        assertTrue(p.decide("http://loop.com/") is HttpsPolicy.Decision.Warn)
    }

    @Test fun commitClearsLoopState() {
        p.decide("http://ok.com/")
        p.committed("https://ok.com/")
        now += 1000
        assertTrue(p.decide("http://ok.com/x") is HttpsPolicy.Decision.Upgrade)
    }

    @Test fun failedUpgradeAndNonce() {
        p.decide("http://old.com/page")
        assertEquals("http://old.com/page", p.upgradeFailed("https://old.com/page"))
        assertNull(p.upgradeFailed("https://never-upgraded.com/"))
        val nonce = p.issueNonce("http://old.com/page")
        assertNull(p.redeemNonce("forged"))
        assertEquals("http://old.com/page", p.redeemNonce(nonce))
        assertNull(p.redeemNonce(nonce)) // one time
        assertEquals(HttpsPolicy.Decision.Allow, p.decide("http://old.com/other"))
    }
}

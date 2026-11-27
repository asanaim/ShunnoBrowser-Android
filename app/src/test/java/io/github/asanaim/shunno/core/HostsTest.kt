package io.github.asanaim.shunno.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HostsTest {
    @Test fun hostOf() {
        assertEquals("example.com", Hosts.hostOf("https://Example.COM/path?q#f"))
        assertEquals("example.com", Hosts.hostOf("https://user:pw@example.com:8443/x"))
        assertEquals("::1", Hosts.hostOf("http://[::1]:8080/"))
        assertEquals("example.com", Hosts.hostOf("https://example.com."))
        assertEquals("a.b", Hosts.hostOf("http://a.b?x=@evil.com"))
        assertNull(Hosts.hostOf("about:blank"))
        assertNull(Hosts.hostOf("https:///nohost"))
    }

    @Test fun registrableDomain() {
        assertEquals("example.com", Hosts.registrableDomain("a.b.example.com"))
        assertEquals("example.com.bd", Hosts.registrableDomain("www.example.com.bd"))
        assertEquals("bbc.co.uk", Hosts.registrableDomain("news.bbc.co.uk"))
        assertEquals("1.2.3.4", Hosts.registrableDomain("1.2.3.4"))
    }

    @Test fun thirdParty() {
        assertEquals(false, Hosts.isThirdParty("cdn.example.com", "www.example.com"))
        assertEquals(true, Hosts.isThirdParty("tracker.net", "www.example.com"))
        assertNull(Hosts.isThirdParty("tracker.net", null))
    }

    @Test fun publicHosts() {
        assertTrue(Hosts.isPublicHost("example.com"))
        assertTrue(Hosts.isPublicHost("8.8.8.8"))
        assertTrue(Hosts.isPublicHost("2606:4700::1111"))
        for (h in listOf("localhost", "router", "nas.local", "x.lan", "10.0.0.1", "192.168.1.1", "172.16.0.1", "127.0.0.1",
            "169.254.169.254", "100.64.0.1", "0.0.0.0", "::1", "fe80::1", "fd00::1", "::ffff:192.168.1.1", "64:ff9b::a00:1", "2002:c0a8:101::")) {
            assertFalse(h, Hosts.isPublicHost(h))
        }
    }
}

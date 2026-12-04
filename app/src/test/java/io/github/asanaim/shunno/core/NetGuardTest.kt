package io.github.asanaim.shunno.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

class NetGuardTest {
    private fun res(vararg ips: String): (String) -> List<InetAddress> = { ips.map { InetAddress.getByName(it) } }

    @Test fun controlCharactersAreNotUrls() {
        assertFalse(Hosts.isHttpUrl("https://public.com/a\nhttp://192.168.1.1/admin.mp4"))
        assertFalse(Hosts.isHttpUrl("https://public.com/a b"))
        assertTrue(Hosts.isHttpUrl("https://public.com/a%20b"))
    }

    @Test fun publicNameResolvingToLanIsRefused() {
        assertTrue(Hosts.mayConnect("https://cdn.example.com/f", null, res("93.184.216.34")))
        assertFalse(Hosts.mayConnect("https://rebind.example.com/f", null, res("93.184.216.34", "192.168.1.1")))
        assertFalse(Hosts.mayConnect("http://192.168.1.1/config", null, res()))
        assertFalse(Hosts.mayConnect("http://localhost:8080/x", null, res()))
    }

    @Test fun onlyTheStartHostMayBeLocal() {
        assertTrue(Hosts.mayConnect("http://192.168.1.1/a", "192.168.1.1", res()))
        assertFalse(Hosts.mayConnect("http://192.168.1.2/a", "192.168.1.1", res()))
        assertTrue(Hosts.localStartHost("http://10.0.0.5/x") == "10.0.0.5")
        assertTrue(Hosts.localStartHost("https://example.com/x") == null)
    }

    @Test fun otherIpv4SpellingsAreNotPublic() {
        for (h in listOf("012.0.0.1", "0177.0.0.1", "127.1", "2130706433", "0x7f.0.0.1", "10.0.0.0x1", "1.2.3.04")) {
            assertFalse(h, Hosts.isPublicHost(h))
            assertFalse(h, Hosts.mayConnect("http://$h/x", null, res("93.184.216.34")))
        }
        assertTrue(Hosts.isPublicHost("12.0.0.1"))
        assertTrue(Hosts.isPublicHost("example.com"))
    }
}

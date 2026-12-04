package io.github.asanaim.shunno.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BangsTest {
    @Test fun leadingTrailingAndAlone() {
        assertEquals("https://www.youtube.com/results?search_query=cats+videos", Bangs.url("!yt cats videos"))
        assertEquals("https://www.youtube.com/results?search_query=cats", Bangs.url("cats !YT"))
        assertEquals("https://github.com/", Bangs.url("!gh"))
        assertEquals("https://bn.wikipedia.org/w/index.php?search=%E0%A6%A2%E0%A6%BE%E0%A6%95%E0%A6%BE", Bangs.url("!wbn ঢাকা"))
    }

    @Test fun unknownOrMiddleBangIsNotABang() {
        assertNull(Bangs.url("!nope cats"))
        assertNull(Bangs.url("cats !yt dogs"))
        assertNull(Bangs.url("hello world"))
        assertNull(Bangs.url("!b cats")) // Bing is not offered on Android
    }

    @Test fun queryCannotChangeTheHost() {
        assertEquals("github.com", Hosts.hostOf(Bangs.url("!gh @evil.com/x")!!))
    }
}

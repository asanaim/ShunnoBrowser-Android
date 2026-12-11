package io.github.asanaim.shunno.host

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Text lines of the media notification (iOS Now Playing order). */
class MediaNotificationTest {
    @Test fun titleThenChannelThenSite() {
        val l = MediaService.nowPlayingLines("Song title", "Channel", "m.youtube.com")
        assertEquals("Song title", l.title)
        assertEquals("Channel", l.text)
        assertEquals("m.youtube.com", l.source)
    }

    @Test fun withoutArtistTheSiteIsTheSecondLine() {
        val l = MediaService.nowPlayingLines("Song title", " ", "m.youtube.com")
        assertEquals("m.youtube.com", l.text)
        assertNull(l.source)
    }

    @Test fun artistSameAsTitleIsNotRepeated() {
        val l = MediaService.nowPlayingLines("Podcast", "podcast", "example.com")
        assertEquals("example.com", l.text)
        assertNull(l.source)
    }

    @Test fun privateTabShowsNoSite() {
        val l = MediaService.nowPlayingLines("Private tab", "", "")
        assertEquals("Private tab", l.title)
        assertEquals("", l.text)
        assertNull(l.source)
    }

    @Test fun blankTitleFallsBackToSiteThenApp() {
        assertEquals("example.com", MediaService.nowPlayingLines("", "", "example.com").title)
        assertEquals("Shunno", MediaService.nowPlayingLines("", "", "").title)
    }
}

package io.github.asanaim.shunno.core.youtube

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerCaptureTest {
    private val slice = "https://rr3---sn-q4fl6nsr.googlevideo.com/videoplayback?expire=1795804000&ei=abc&ip=103.1.2.3&id=o-AB&itag=248&aitags=133%2C134&source=youtube" +
        "&mime=video%2Fwebm&clen=81234567&dur=212.1&c=MWEB&n=Xy1&sparams=expire%2Cei%2Cip%2Cid%2Citag%2Cmime%2Cclen%2Cdur%2Cn&sig=AJfQ&pot=Mn0&range=0-123456&rn=3&rbuf=0&alr=yes"

    @Test fun sliceBecomesWholeFile() {
        val s = PlayerCapture.parse(slice)!!
        assertEquals(248, s.itag)
        assertEquals("video/webm", s.mime)
        assertEquals(81234567L, s.contentLength)
        assertTrue(s.isVideo && s.hadRange && s.hasPot && s.hasN)
        assertFalse(s.sabr)
        assertFalse(s.url.contains("range=") || s.url.contains("&rn=") || s.url.contains("rbuf=") || s.url.contains("alr="))
        // Signed parameters stay exactly as the player sent them.
        assertTrue(s.url.contains("&sig=AJfQ&pot=Mn0") && s.url.contains("sparams=expire%2Cei%2Cip%2Cid%2Citag%2Cmime%2Cclen%2Cdur%2Cn"))
        assertTrue(s.url.startsWith("https://rr3---sn-q4fl6nsr.googlevideo.com/videoplayback?expire="))
    }

    @Test fun sabrAndForeignHostsAreNotCaptured() {
        assertTrue(PlayerCapture.parse(slice, "POST")!!.sabr)
        assertTrue(PlayerCapture.parse(slice.replace("&c=MWEB", "&c=MWEB&sabr=1"))!!.sabr)
        assertNull(PlayerCapture.parse(slice.replace("googlevideo.com", "googlevideo.com.evil.net")))
        assertNull(PlayerCapture.parse(slice.replace("https://", "http://")))
        assertNull(PlayerCapture.parse(slice.replace("itag=248", "itagx=248")))
        assertNull(PlayerCapture.parse("https://rr3---sn.googlevideo.com/generate_204"))
        assertTrue(PlayerCapture.parse(slice.replace("video%2Fwebm", "audio%2Fwebm"))!!.isAudio)
    }

    @Test fun qualitiesFromThePlayerResponse() {
        val meta = PlayerCapture.parseMeta(
            """[{"itag":313,"mimeType":"video/webm; codecs=\"vp9\"","height":2160,"fps":30,"contentLength":"9"},
               {"itag":248,"mimeType":"video/webm; codecs=\"vp9\"","height":1080,"fps":30,"contentLength":"8"},
               {"itag":137,"mimeType":"video/mp4; codecs=\"avc1\"","height":1080,"fps":30},
               {"itag":251,"mimeType":"audio/webm; codecs=\"opus\"","height":0,"fps":0}]""",
        )
        assertEquals(listOf(2160, 1080), PlayerCapture.heights(meta))
        assertTrue(meta.first { it.itag == 251 }.audio)
        assertEquals("hd1080", PlayerCapture.qualityName(1080))
        assertEquals("large", PlayerCapture.qualityName(480))
        assertEquals("tiny", PlayerCapture.qualityName(144))
        assertEquals("hd2160", PlayerCapture.qualityName(2160))
    }
}

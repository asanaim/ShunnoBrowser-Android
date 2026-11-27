package io.github.asanaim.shunno.core.media

import io.github.asanaim.shunno.core.download.FileNames
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Fixtures follow the structure of real Vimeo and site playlists observed on 2026-11-27 (tokens removed). */
class MediaParsersTest {
    private val base = "https://vod-adaptive-ak.vimeocdn.com/exp=1~acl=x~hmac=y/ccfaa6de/v2/playlist/av/primary/playlist.m3u8?omit=av1"

    private val vimeoMaster = """
        #EXTM3U
        #EXT-X-INDEPENDENT-SEGMENTS
        #EXT-X-MEDIA:TYPE=SUBTITLES,GROUP-ID="subs",NAME="English",LANGUAGE="en",URI="../../../../../../sub/140662/media.m3u8?d=1"
        #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="audio-low",NAME="English",DEFAULT=YES,AUTOSELECT=YES,LANGUAGE="en",CHANNELS="2",URI="../../../ccfaa6de/avf/3e8cd9c0/media.m3u8?pathsig=a"
        #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="audio-high",NAME="English",DEFAULT=YES,AUTOSELECT=YES,LANGUAGE="en",CHANNELS="2",URI="../../../ccfaa6de/avf/5850de2a/media.m3u8?pathsig=b"
        #EXT-X-STREAM-INF:SUBTITLES="subs",BANDWIDTH=3063040,AVERAGE-BANDWIDTH=2644000,RESOLUTION=1280x720,FRAME-RATE=23.976,CODECS="avc1.64001F,mp4a.40.2",AUDIO="audio-high"
        ../../../ccfaa6de/avf/720/media.m3u8?pathsig=c
        #EXT-X-STREAM-INF:SUBTITLES="subs",BANDWIDTH=464090,AVERAGE-BANDWIDTH=407000,RESOLUTION=480x270,FRAME-RATE=23.976,CODECS="avc1.42C01E,mp4a.40.2",AUDIO="audio-low"
        ../../../ccfaa6de/avf/270/media.m3u8?pathsig=d
        #EXT-X-STREAM-INF:SUBTITLES="subs",BANDWIDTH=921925,AVERAGE-BANDWIDTH=794000,RESOLUTION=640x360,FRAME-RATE=23.976,CODECS="avc1.64001F,mp4a.40.2",AUDIO="audio-low"
        ../../../ccfaa6de/avf/360/media.m3u8?pathsig=e
    """.trimIndent()

    @Test fun masterWithSeparateAudio() {
        val m = Hls.parseMaster(base, vimeoMaster)
        assertEquals(3, m.variants.size)
        assertEquals(2, m.audio.size) // subtitles are not audio
        val best = Hls.pick(m, null)!!
        assertEquals(720, best.height)
        assertEquals("audio-high", best.audioGroup)
        assertEquals("https://vod-adaptive-ak.vimeocdn.com/exp=1~acl=x~hmac=y/ccfaa6de/v2/ccfaa6de/avf/5850de2a/media.m3u8?pathsig=b", m.audioFor(best))
        assertEquals(360, Hls.pick(m, 480)!!.height)
        assertEquals(270, Hls.pick(m, 270)!!.height)
        assertEquals(270, Hls.pick(m, 100)!!.height) // nothing fits: the closest (smallest) variant
        assertTrue(best.uri.endsWith("/ccfaa6de/avf/720/media.m3u8?pathsig=c"))
    }

    @Test fun muxedVariantsHaveNoSeparateAudio() {
        val text = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=854x480,CODECS=\"avc1.4d401f,mp4a.40.2\"\nhls/480.m3u8\n#EXT-X-STREAM-INF:BANDWIDTH=2000000,RESOLUTION=1280x720\nhls/720.m3u8\n"
        val m = Hls.parseMaster("https://cdn.example.com/v/master.m3u8", text)
        val v = Hls.pick(m, null)!!
        assertEquals("https://cdn.example.com/v/hls/720.m3u8", v.uri)
        assertNull(m.audioFor(v))
    }

    @Test fun drmIsRefused() {
        val fairplay = "#EXTM3U\n#EXT-X-VERSION:6\n#EXT-X-KEY:METHOD=SAMPLE-AES,URI=\"skd://drm\",KEYFORMAT=\"com.apple.streamingkeydelivery\"\n#EXT-X-MAP:URI=\"init.mp4\"\n#EXTINF:6.0,\nseg1.mp4\n"
        val widevineAes = "#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=\"https://k/1\",KEYFORMAT=\"urn:uuid:edef8ba9-79d6-4ace-a3c8-27dcd51d21ed\"\n#EXTINF:6.0,\nseg1.ts\n"
        for (t in listOf(fairplay, widevineAes)) {
            try {
                Hls.parseMedia(base, t)
                fail("DRM must be refused")
            } catch (e: Hls.DrmException) {
                assertTrue(e.message!!.contains("DRM"))
            }
        }
    }

    @Test fun mediaPlaylistKeysRangesAndInit() {
        val t = "#EXTM3U\n#EXT-X-MEDIA-SEQUENCE:7\n#EXT-X-KEY:METHOD=AES-128,URI=\"key.bin\",IV=0x000102030405060708090a0b0c0d0e0f\n#EXT-X-MAP:URI=\"init.mp4\",BYTERANGE=\"720@0\"\n" +
            "#EXTINF:4,\n#EXT-X-BYTERANGE:1000@720\nall.mp4\n#EXTINF:4,\n#EXT-X-BYTERANGE:500\nall.mp4\n#EXT-X-KEY:METHOD=NONE\n#EXTINF:4,\nplain.ts\n"
        val s = Hls.parseMedia("https://c.example.com/a/b/index.m3u8?t=1", t)
        assertEquals(4, s.size)
        assertTrue(s[0].isInit)
        assertEquals(0L..719L, s[0].range)
        assertEquals(720L..1719L, s[1].range)
        assertEquals(1720L..2219L, s[2].range) // continues after the previous range
        assertEquals("https://c.example.com/a/b/key.bin", s[1].key!!.url)
        assertEquals(7L, s[1].seq)
        assertNotNull(s[1].key!!.iv)
        assertNull(s[3].key)
    }

    @Test fun heightInTaskUrl() {
        val u = Hls.withHeight(base, 720)
        assertEquals(720, Hls.preferredHeight(u))
        assertEquals(base, Hls.withHeight(u, null))
        assertNull(Hls.preferredHeight(base))
        assertTrue(Hls.parseMaster(u, vimeoMaster).variants.all { !it.uri.contains("shunno") })
    }

    @Test fun unsafeAddressesInPlaylistsAreRejected() {
        for (bad in listOf("file:///data/data/x", "javascript:alert(1)", "content://x/y")) {
            try {
                Hls.parseMedia(base, "#EXTM3U\n#EXTINF:1,\n$bad\n")
                fail(bad)
            } catch (e: java.io.IOException) {
                assertFalse(e is Hls.DrmException)
            }
        }
    }

    @Test fun vimeoIdsAndConfig() {
        assertEquals("76979871", Vimeo.videoId("https://vimeo.com/76979871"))
        assertEquals("76979871", Vimeo.videoId("https://vimeo.com/channels/staffpicks/76979871?x=1"))
        assertEquals("76979871", Vimeo.videoId("https://player.vimeo.com/video/76979871?h=abc"))
        assertNull(Vimeo.videoId("https://vimeo.com/about"))
        assertNull(Vimeo.videoId("https://notvimeo.com/76979871"))
        val cfg = Vimeo.parseConfig(
            """{"video":{"id":76979871,"title":"The New Vimeo Player"},"request":{"files":{
              "progressive":[{"quality":"360p","url":"https://vod-progressive.akamaized.net/a.mp4","height":360,"fps":30},{"quality":"1080p","url":"https://vod-progressive.akamaized.net/b.mp4","height":1080,"fps":30},{"quality":"x","url":"http://insecure/c.mp4","height":720}],
              "hls":{"default_cdn":"akfire_interconnect_quic","cdns":{"akfire_interconnect_quic":{"url":"https://vod-adaptive-ak.vimeocdn.com/m.m3u8","avc_url":"https://vod-adaptive-ak.vimeocdn.com/avc.m3u8"}}}}}}""",
        )
        assertEquals("76979871", cfg.id)
        assertEquals(listOf(1080, 360), cfg.progressive.map { it.height }) // http entries dropped, best first
        assertEquals("https://vod-adaptive-ak.vimeocdn.com/avc.m3u8", cfg.hls) // H.264 manifest preferred (no AV1)
        val empty = Vimeo.parseConfig("""{"video":{"id":1,"title":""},"request":{"files":{"progressive":[]}}}""")
        assertTrue(empty.progressive.isEmpty())
        assertNull(empty.hls)
        assertEquals("Vimeo video", empty.title)
    }

    @Test fun mediaRowAnsweredWithPageIsAnError() {
        assertEquals("", FileNames.webPageInsteadOf("text/html", "76979871", "https://vimeo.com/76979871", expectFile = true))
        assertNull(FileNames.webPageInsteadOf("text/html", "76979871", "https://vimeo.com/76979871", expectFile = false))
        assertNull(FileNames.webPageInsteadOf("video/mp4", "76979871", "https://vimeo.com/76979871", expectFile = true))
    }
}

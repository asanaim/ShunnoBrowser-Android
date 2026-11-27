package io.github.asanaim.shunno.host

import com.sun.net.httpserver.HttpServer
import io.github.asanaim.shunno.core.youtube.PlayerCapture
import io.github.asanaim.shunno.core.youtube.YouTube
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger

/** TubeMate's method: the YouTube page's own player response, unscrambled with the page's player script. */
class PageResolverTest {
    private lateinit var server: HttpServer
    private val separate = AtomicInteger()
    @Volatile private var answer = BOT
    private val scripts = ArrayList<String>()

    private val fake = object : ChallengeSolver {
        override fun currentPlayerId(fromPage: String?) = "abcdef12"
        override fun tvPlayer(id: String): String { scripts += "tv:$id"; return "tv" }
        override fun pagePlayer(path: String): String { scripts += path; return "page" }
        override fun solve(playerJs: String, n: List<String>, sig: List<String>) =
            n.associateWith { it.uppercase() } to sig.associateWith { it.reversed() }
    }

    @Before fun start() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/youtubei/v1/player") { ex ->
            separate.incrementAndGet()
            ex.requestBody.readBytes()
            val out = answer.toByteArray()
            ex.sendResponseHeaders(200, out.size.toLong())
            ex.responseBody.use { it.write(out) }
        }
        server.start()
        YouTubeResolver.base = "http://127.0.0.1:${server.address.port}"
        YouTubeResolver.solver = fake
    }

    @After fun stop() {
        server.stop(0)
        YouTubeResolver.base = "https://www.youtube.com"
        YouTubeResolver.solver = null
    }

    private fun state(response: String = PAGE, pot: String? = POT, path: String? = PATH) = YouTubeResolver.PageState(response, path, pot, "PageUA/1.0")

    @Test fun withTokenThePageAnswerComesFirstAndNeedsNoRequest() {
        val p = YouTubeResolver.resolve("CCCCCCCCCC1", null, fresh = true, incognito = true, pageState = state())
        assertEquals(0, separate.get())
        assertEquals(listOf("tv:abcdef12"), scripts) // the TV script of the page's player build
        assertEquals("PageUA/1.0", p.client.userAgent)
        val audio = p.formats.single { it.itag == 140 }
        assertTrue(audio.url, audio.url.contains("n=NCHAL") && audio.url.endsWith("&pot=$POT"))
        val video = p.formats.single { it.itag == 137 }
        assertTrue(video.url, video.url.contains("&sig=GIS") && video.url.contains("n=NCHAL") && video.url.endsWith("&pot=$POT"))
        assertNull(video.sig)
    }

    @Test fun withoutTokenTheSeparateRequestsComeFirstThenThePage() {
        val p = YouTubeResolver.resolve("CCCCCCCCCC2", null, fresh = true, incognito = true, pageState = state(pot = null))
        assertTrue("separate requests tried first", separate.get() >= 1)
        assertEquals(2, p.formats.size)
        assertTrue(p.formats.none { it.url.contains("pot=") })
    }

    @Test fun sabrOnlyPageFallsBackToSeparateRequests() {
        answer = OK_SEPARATE
        val sabr = """{"playabilityStatus":{"status":"OK"},"videoDetails":{"videoId":"CCCCCCCCCC3","title":"S"},"streamingData":{"serverAbrStreamingUrl":"1","adaptiveFormats":[{"itag":137,"mimeType":"video/mp4"}]}}"""
        val p = YouTubeResolver.resolve("CCCCCCCCCC3", null, fresh = true, incognito = true, pageState = state(sabr))
        assertEquals(1, separate.get())
        assertEquals("VISIONOS", p.client.key)
        assertEquals(YouTube.FormatCounts(0, 0, 1, true), YouTube.formatCounts(sabr))
    }

    @Test fun bothRefusedKeepsTheSeparateRequestsReason() {
        try {
            YouTubeResolver.resolve("CCCCCCCCCC4", null, fresh = true, incognito = true, pageState = state(path = "https://evil.example/x.js"))
            fail("expected a failure")
        } catch (e: YouTube.UnavailableException) {
            assertTrue(e.message, e.message!!.contains("Sign in to YouTube"))
        }
        assertTrue(PATH !in scripts) // the page script of a rejected path is never fetched
    }

    @Test fun helpers() {
        assertEquals(PATH, YouTube.pagePlayerPath(PATH))
        assertNull(YouTube.pagePlayerPath("/s/player/abcdef12/../../x.js"))
        assertNull(YouTube.pagePlayerPath("//evil.example/s/player/abcdef12/base.js"))
        assertEquals(POT, PlayerCapture.potOf("https://rr1---sn-a.googlevideo.com/videoplayback?itag=18&pot=$POT&n=x"))
        assertNull(PlayerCapture.potOf("https://evil.example/videoplayback?pot=$POT"))
        assertNull(PlayerCapture.potOf("https://rr1---sn-a.googlevideo.com/videoplayback?itag=18&pot=short"))
        val p = YouTube.parsePlayer(PAGE, YouTube.pageClient("UA"))
        val once = YouTube.withPot(p, POT)
        assertEquals(once, YouTube.withPot(once, POT)) // never added twice
        assertEquals(p, YouTube.withPot(p, "bad token with spaces"))
    }

    companion object {
        const val POT = "MnQBAbCdEfGhIjKlMnOpQrStUvWxYz0123456789_-"
        const val PATH = "/s/player/abcdef12/player-plasma-ias-phone-en_US.vflset/base.js"
        const val BOT = """{"playabilityStatus":{"status":"LOGIN_REQUIRED","reason":"Sign in to confirm you're not a bot"}}"""
        const val OK_SEPARATE = """{"playabilityStatus":{"status":"OK"},"videoDetails":{"title":"V"},"streamingData":{"adaptiveFormats":[{"itag":140,"url":"https://g.googlevideo.com/videoplayback?itag=140","mimeType":"audio/mp4; codecs=\"mp4a.40.2\""}]}}"""
        val PAGE = """{"playabilityStatus":{"status":"OK"},"videoDetails":{"videoId":"X","title":"Page video","lengthSeconds":"10"},"streamingData":{"adaptiveFormats":[
            {"itag":140,"url":"https://rr1---sn-a.googlevideo.com/videoplayback?itag=140&n=nchal","mimeType":"audio/mp4; codecs=\"mp4a.40.2\"","bitrate":129000,"contentLength":"100"},
            {"itag":137,"signatureCipher":"s=SIG&sp=sig&url=https%3A%2F%2Frr1---sn-a.googlevideo.com%2Fvideoplayback%3Fitag%3D137%26n%3Dnchal","mimeType":"video/mp4; codecs=\"avc1.640028\"","height":1080,"fps":30,"bitrate":4000000,"contentLength":"1000"}]}}"""
    }
}

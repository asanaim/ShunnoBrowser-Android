package io.github.asanaim.shunno.host

import com.sun.net.httpserver.HttpServer
import io.github.asanaim.shunno.core.youtube.YouTube
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList

/** Resolver against a local server standing in for youtube.com (no live YouTube traffic in tests). */
class YouTubeResolverTest {
    private lateinit var server: HttpServer
    private val bodies = CopyOnWriteArrayList<JSONObject>()
    private val headers = CopyOnWriteArrayList<Map<String, String?>>()
    @Volatile private var answer = ""

    private fun ok(id: String) = """{"playabilityStatus":{"status":"OK"},"videoDetails":{"title":"T $id","lengthSeconds":"5"},
        "streamingData":{"adaptiveFormats":[{"itag":140,"url":"https://g.googlevideo.com/videoplayback?itag=140","mimeType":"audio/mp4; codecs=\"mp4a.40.2\"","bitrate":129000,"contentLength":"10"}]}}"""

    @Before fun start() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/youtubei/v1/player") { ex ->
            val b = JSONObject(ex.requestBody.readBytes().decodeToString())
            bodies += b
            headers += mapOf("name" to ex.requestHeaders.getFirst("X-YouTube-Client-Name"), "visitor" to ex.requestHeaders.getFirst("X-Goog-Visitor-Id"),
                "ua" to ex.requestHeaders.getFirst("User-Agent"), "query" to ex.requestURI.rawQuery, "method" to ex.requestMethod)
            val out = (answer.ifEmpty { ok(b.getString("videoId")) }).toByteArray()
            ex.sendResponseHeaders(200, out.size.toLong())
            ex.responseBody.use { it.write(out) }
        }
        server.start()
        YouTubeResolver.base = "http://127.0.0.1:${server.address.port}"
    }

    @After fun stop() {
        server.stop(0)
        YouTubeResolver.base = "https://www.youtube.com"
    }

    @Test fun requestCacheAndVisitorHandling() {
        val p = YouTubeResolver.resolve("AAAAAAAAAA1", "VISITOR_ONE", fresh = false)
        assertEquals("T AAAAAAAAAA1", p.title)
        assertEquals("POST", headers[0]["method"])
        assertEquals("prettyPrint=false", headers[0]["query"])
        assertEquals("101", headers[0]["name"])
        assertEquals(YouTube.CLIENT.userAgent, headers[0]["ua"])
        assertEquals("VISITOR_ONE", headers[0]["visitor"])
        // Cached for the quality list...
        YouTubeResolver.resolve("AAAAAAAAAA1", null, fresh = false)
        assertEquals(1, bodies.size)
        // ...but a download job always asks again, reusing the normal session's visitor id.
        YouTubeResolver.resolve("AAAAAAAAAA1", null, fresh = true)
        assertEquals(2, bodies.size)
        assertEquals("VISITOR_ONE", headers[1]["visitor"])
        // Private tabs do not reuse it and do not replace it.
        YouTubeResolver.resolve("AAAAAAAAAA2", null, fresh = true, incognito = true)
        assertNull(headers[2]["visitor"])
        assertTrue(!bodies[2].getJSONObject("context").getJSONObject("client").has("visitorData"))
        YouTubeResolver.resolve("AAAAAAAAAA2", "PRIVATE_ONE", fresh = true, incognito = true)
        YouTubeResolver.resolve("AAAAAAAAAA3", null, fresh = true)
        assertEquals("VISITOR_ONE", headers[4]["visitor"])
    }

    @Test fun unavailableReasonsReachTheUser() {
        answer = """{"playabilityStatus":{"status":"LOGIN_REQUIRED","reason":"Sign in to confirm your age"}}"""
        expectMessage("Sign in to confirm your age")
        answer = """{"playabilityStatus":{"status":"OK"},"videoDetails":{"isLive":true},"streamingData":{"adaptiveFormats":[{"itag":140,"url":"https://g/v","mimeType":"audio/mp4"}]}}"""
        expectMessage("Live streams")
        answer = """{"playabilityStatus":{"status":"OK"},"streamingData":{"adaptiveFormats":[{"itag":140,"signatureCipher":"s=x","mimeType":"audio/mp4"}]}}"""
        expectMessage("no downloadable formats")
    }

    private fun expectMessage(part: String) {
        try {
            YouTubeResolver.resolve("BBBBBBBBBB" + part.length % 10, null, fresh = true, incognito = true)
            fail("expected UnavailableException")
        } catch (e: YouTube.UnavailableException) {
            assertTrue(e.message, e.message!!.contains(part))
        }
    }
}

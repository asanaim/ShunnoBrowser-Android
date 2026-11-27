package io.github.asanaim.shunno.core.youtube

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** TV client: ciphered formats, challenges and their solutions (shapes as yt-dlp-ejs 0.8.0 returns them). */
class TvClientTest {
    private val player = """{"playabilityStatus":{"status":"OK"},"videoDetails":{"title":"T"},"streamingData":{"adaptiveFormats":[
      {"itag":248,"mimeType":"video/webm; codecs=\"vp9\"","height":1080,"fps":25,"bitrate":1158000,"contentLength":"30846580",
       "signatureCipher":"s=AOq0QJ8wRgIhAJ%3D%3D&sp=sig&url=https%3A%2F%2Frr1---sn-x.googlevideo.com%2Fvideoplayback%3Fitag%3D248%26n%3DkpZdS6yX1sD3nE0q%26mime%3Dvideo%252Fwebm"},
      {"itag":251,"mimeType":"audio/webm; codecs=\"opus\"","bitrate":129000,"contentLength":"3433755",
       "url":"https://rr1---sn-x.googlevideo.com/videoplayback?itag=251&n=kpZdS6yX1sD3nE0q&mime=audio%2Fwebm"}]}}"""

    @Test fun cipheredFormatsParseOnlyForTheTvClient() {
        assertEquals(1, YouTube.parsePlayer(player).formats.size) // VISIONOS: no solver, ciphered format skipped
        val p = YouTube.parsePlayer(player, YouTube.TV_SAMSUNG)
        assertEquals(2, p.formats.size)
        val v = p.formats.first { it.itag == 248 }
        assertEquals("AOq0QJ8wRgIhAJ==", v.sig)
        assertEquals("sig", v.sigParam)
        assertEquals(listOf("kpZdS6yX1sD3nE0q"), YouTube.nChallenges(p))
        assertEquals(listOf("AOq0QJ8wRgIhAJ=="), YouTube.sigChallenges(p))
    }

    @Test fun solutionsMakeFinalUrls() {
        val p = YouTube.parsePlayer(player, YouTube.TV_SAMSUNG)
        val solved = YouTube.applySolutions(p, mapOf("kpZdS6yX1sD3nE0q" to "4glIempGSfzb_"), mapOf("AOq0QJ8wRgIhAJ==" to "Oq0Q/J8w+R=="))
        val v = solved.formats.first { it.itag == 248 }
        assertTrue(v.url.contains("&n=4glIempGSfzb_&") && !v.url.contains("kpZdS6yX1sD3nE0q"))
        assertTrue(v.url.endsWith("&sig=Oq0Q%2FJ8w%2BR%3D%3D"))
        assertNull(v.sig)
        assertTrue(solved.formats.first { it.itag == 251 }.url.contains("n=4glIempGSfzb_"))
        // Unsolved challenges drop the format instead of handing out a refused or throttled URL.
        assertEquals(listOf(251), YouTube.applySolutions(p, mapOf("kpZdS6yX1sD3nE0q" to "x"), emptyMap()).formats.map { it.itag })
        assertTrue(YouTube.applySolutions(p, emptyMap(), emptyMap()).formats.isEmpty())
    }

    @Test fun solverInputAndOutput() {
        val input = JSONObject(YouTube.solverInput("var a=1", listOf("n1"), listOf("s1")))
        assertEquals("player", input.getString("type"))
        assertEquals("n", input.getJSONArray("requests").getJSONObject(0).getString("type"))
        assertFalse(input.getBoolean("output_preprocessed"))
        val (n, s) = YouTube.solverOutput("""{"type":"result","responses":[{"type":"result","data":{"n1":"N"}},{"type":"result","data":{"s1":"S"}}]}""", listOf("n1"), listOf("s1"))
        assertEquals(mapOf("n1" to "N"), n)
        assertEquals(mapOf("s1" to "S"), s)
        val (n2, s2) = YouTube.solverOutput("""{"type":"result","responses":[{"type":"error","error":"x"},{"type":"result","data":{"s1":"S"}}]}""", listOf("n1"), listOf("s1"))
        assertTrue(n2.isEmpty())
        assertEquals("S", s2["s1"])
        try {
            YouTube.solverOutput("""{"type":"error","error":"boom"}""", listOf("n1"), emptyList())
            throw AssertionError("expected")
        } catch (e: YouTube.UnavailableException) {
            assertTrue(e.message!!.contains("boom"))
        }
    }

    @Test fun playerScriptDetails() {
        assertEquals("b485e332", YouTube.playerIdFrom("""var scriptUrl = 'https:\/\/www.youtube.com\/s\/player\/b485e332\/www-widgetapi.vflset\/www-widgetapi.js';"""))
        assertEquals("b485e332", YouTube.playerIdFrom("/s/player/b485e332/player_ias.vflset/en_US/base.js"))
        assertNull(YouTube.playerIdFrom("/s/other/b485e332/"))
        assertEquals("https://www.youtube.com/s/player/b485e332/tv-player-ias.vflset/tv-player-ias.js", YouTube.tvPlayerUrl("b485e332"))
        assertEquals(20779, YouTube.signatureTimestamp("x={signatureTimestamp:20779,y:1}"))
        assertEquals(20779, YouTube.signatureTimestamp("sts: 20779"))
        assertNull(YouTube.signatureTimestamp("no timestamp"))
        val body = JSONObject(YouTube.playerBody("dQw4w9WgXcQ", null, YouTube.TV_SAMSUNG, 20779))
        assertEquals("TVHTML5", body.getJSONObject("context").getJSONObject("client").getString("clientName"))
        assertEquals(20779, body.getJSONObject("playbackContext").getJSONObject("contentPlaybackContext").getInt("signatureTimestamp"))
        assertEquals("7", YouTube.playerHeaders(null, YouTube.TV_SAMSUNG)["X-YouTube-Client-Name"])
    }
}

package io.github.asanaim.shunno.core.youtube

import io.github.asanaim.shunno.core.download.FileNames
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Synthetic player answers shaped like VISIONOS responses observed with yt-dlp 2026.11.23. */
class YouTubeTest {
    private fun fmt(itag: Int, mime: String, h: Int = 0, fps: Int = 0, br: Long = 0, len: Long = 1000, url: Boolean = true, drm: Boolean = false) =
        JSONObject().put("itag", itag).put("mimeType", mime).put("bitrate", br).put("contentLength", len.toString()).apply {
            if (h > 0) put("height", h).put("width", h * 16 / 9).put("fps", fps).put("qualityLabel", "${h}p")
            if (url) put("url", "https://rr1---sn.googlevideo.com/videoplayback?itag=$itag&n=abc") else put("signatureCipher", "s=AAA&url=https%3A%2F%2Fx")
            if (drm) put("drmFamilies", JSONArray().put("WIDEVINE"))
        }

    private fun player(status: String = "OK", reason: String? = null, live: Boolean = false): String {
        val muxed = JSONArray().put(fmt(18, "video/mp4; codecs=\"avc1.42001E, mp4a.40.2\"", 360, 30, 500_000, 9_000))
        val adaptive = JSONArray()
            .put(fmt(137, "video/mp4; codecs=\"avc1.640028\"", 1080, 30, 4_000_000, 80_000))
            .put(fmt(299, "video/mp4; codecs=\"avc1.64002A\"", 1080, 60, 6_000_000, 120_000))
            .put(fmt(303, "video/webm; codecs=\"vp9\"", 1080, 60, 5_000_000, 100_000))
            .put(fmt(313, "video/webm; codecs=\"vp9\"", 2160, 30, 20_000_000, 400_000))
            .put(fmt(401, "video/mp4; codecs=\"av01.0.12M.08\"", 2160, 30, 15_000_000, 300_000))
            .put(fmt(134, "video/mp4; codecs=\"avc1.4D401E\"", 360, 30, 300_000, 7_000))
            .put(fmt(140, "audio/mp4; codecs=\"mp4a.40.2\"", br = 129_000, len = 3_000))
            .put(fmt(251, "audio/webm; codecs=\"opus\"", br = 140_000, len = 3_100))
            .put(fmt(250, "audio/webm; codecs=\"opus\"", br = 65_000, len = 1_500))
            .put(fmt(248, "video/webm; codecs=\"vp9\"", 1080, 30, 3_000_000, url = false))
            .put(fmt(9999, "video/mp4; codecs=\"avc1.640028\"", 1440, 30, 9_000_000, drm = true))
        return JSONObject()
            .put("playabilityStatus", JSONObject().put("status", status).apply { reason?.let { put("reason", it) } })
            .put("videoDetails", JSONObject().put("title", "Me at the zoo").put("author", "jawed").put("lengthSeconds", "19").put("isLive", live))
            .put("streamingData", JSONObject().put("formats", muxed).put("adaptiveFormats", adaptive))
            .toString()
    }

    @Test fun videoIdForms() {
        val id = "jNQXAC9IVRw"
        listOf(
            "https://www.youtube.com/watch?v=$id", "https://m.youtube.com/watch?feature=share&v=$id&t=10",
            "https://youtu.be/$id?si=x", "https://www.youtube.com/shorts/$id", "https://music.youtube.com/watch?v=$id&list=RD",
            "https://www.youtube.com/live/$id", "https://www.youtube-nocookie.com/embed/$id",
        ).forEach { assertEquals(it, id, YouTube.videoId(it)) }
        listOf(
            "https://www.youtube.com/", "https://www.youtube.com/watch?v=short", "https://evil.com/watch?v=$id",
            "https://youtube.com.evil.com/watch?v=$id", "javascript:alert(1)//youtu.be/$id", "https://www.youtube.com/@channel",
        ).forEach { assertNull(it, YouTube.videoId(it)) }
    }

    @Test fun specRoundTrip() {
        val u = YouTube.specUrl("jNQXAC9IVRw", "137+140")
        assertEquals("https://www.youtube.com/watch?v=jNQXAC9IVRw#shunno-yt=137+140", u)
        assertEquals("jNQXAC9IVRw" to listOf(137, 140), YouTube.parseSpec(u))
        assertNull(YouTube.parseSpec("https://www.youtube.com/watch?v=jNQXAC9IVRw"))
        assertNull(YouTube.parseSpec("https://www.youtube.com/watch?v=jNQXAC9IVRw#shunno-yt=1+2+3"))
        assertNull(YouTube.parseSpec("https://www.youtube.com/watch?v=jNQXAC9IVRw#shunno-yt=abc"))
        assertNull(YouTube.parseSpec("https://evil.com/watch?v=jNQXAC9IVRw#shunno-yt=18"))
    }

    @Test fun parsingSkipsCipheredAndDrmFormats() {
        val p = YouTube.parsePlayer(player())
        assertEquals("OK", p.status)
        assertEquals("Me at the zoo", p.title)
        val tags = p.formats.map { it.itag }.toSet()
        assertFalse("ciphered format must be skipped", 248 in tags)
        assertFalse("DRM format must be skipped", 9999 in tags)
        assertTrue(18 in tags && 140 in tags)
        val muxed = p.formats.first { it.itag == 18 }
        assertTrue(muxed.hasVideo && muxed.hasAudio)
        val audio = p.formats.first { it.itag == 140 }
        assertTrue(!audio.hasVideo && audio.hasAudio)
    }

    @Test fun qualityListMergesOnlyMuxableCodecs() {
        val opts = YouTube.options(YouTube.parsePlayer(player()))
        val labels = opts.map { it.label }
        // 2160p: only VP9 (AV1 is excluded) merged with Opus into WebM.
        val uhd = opts.first { it.height == 2160 }
        assertEquals(listOf(313, 251), uhd.itags)
        assertEquals("webm", uhd.ext)
        assertTrue(opts.none { 401 in it.itags })
        // 1080p60: H.264 + AAC; VP9 at the same frame rate is not offered twice.
        val fhd = opts.filter { it.height == 1080 }
        assertEquals(1, fhd.size)
        assertEquals(listOf(299, 140), fhd[0].itags)
        assertEquals("1080p60 MP4", fhd[0].label)
        assertEquals(120_000L + 3_000L, fhd[0].bytes)
        assertTrue(labels.contains("360p MP4 (single file)"))
        // Audio rows, highest bitrate first, no conversion.
        val audio = opts.filter { it.audioOnly }
        assertEquals(listOf(listOf(251), listOf(140)), audio.map { it.itags })
        assertEquals("Audio Opus 140 kbps (.webm)", audio[0].label)
    }

    @Test fun bestPicksHeightThenFrameRate() {
        val opts = YouTube.options(YouTube.parsePlayer(player()))
        // TubeMate style: the best H.264 MP4 (every phone merges and plays it), not 2160p VP9 WebM.
        assertEquals(listOf(299, 140), YouTube.best(opts)!!.itags)
        assertEquals(2160, YouTube.best(opts.filter { it.ext != "mp4" })!!.height) // WebM only when there is no MP4
        val noUhd = opts.filter { it.height != 2160 }
        assertEquals(listOf(299, 140), YouTube.best(noUhd)!!.itags)
        val same = listOf(
            YouTube.Option("720p MP4", listOf(136, 140), "mp4", -1, false, 720, 30),
            YouTube.Option("720p60 WEBM", listOf(302, 251), "webm", -1, false, 720, 60),
        )
        assertEquals("mp4", YouTube.best(same)!!.ext) // MP4 wins over a smoother WebM
        val mp4s = listOf(
            YouTube.Option("720p MP4", listOf(136, 140), "mp4", -1, false, 720, 30),
            YouTube.Option("720p60 MP4", listOf(298, 140), "mp4", -1, false, 720, 60),
        )
        assertEquals(60, YouTube.best(mp4s)!!.fps)
        assertEquals(listOf(251), YouTube.bestAudio(opts)!!.itags)
        val name = YouTube.fileName("Me at the zoo", noUhd.first { it.itags == listOf(299, 140) })
        assertEquals("Me at the zoo (1080p60_MP4).mp4", name)
    }

    @Test fun statusAndLiveAreReported() {
        val p = YouTube.parsePlayer(player("LOGIN_REQUIRED", "Sign in to confirm"))
        assertEquals("LOGIN_REQUIRED", p.status)
        assertEquals("Sign in to confirm", p.reason)
        assertTrue(YouTube.parsePlayer(player(live = true)).live)
        val empty = YouTube.parsePlayer("""{"playabilityStatus":{"status":"OK"}}""")
        assertTrue(empty.formats.isEmpty())
        assertTrue(YouTube.options(empty).isEmpty())
        assertNull(YouTube.best(emptyList()))
    }

    @Test fun requestShape() {
        val body = JSONObject(YouTube.playerBody("jNQXAC9IVRw", "CgtWSVNJVE9S"))
        val c = body.getJSONObject("context").getJSONObject("client")
        assertEquals("VISIONOS", c.getString("clientName"))
        assertEquals("CgtWSVNJVE9S", c.getString("visitorData"))
        assertEquals("jNQXAC9IVRw", body.getString("videoId"))
        assertFalse(JSONObject(YouTube.playerBody("jNQXAC9IVRw", null)).getJSONObject("context").getJSONObject("client").has("visitorData"))
        val h = YouTube.playerHeaders(null)
        assertEquals("101", h["X-YouTube-Client-Name"])
        assertNull(h["X-Goog-Visitor-Id"])
        assertNotNull(h["User-Agent"])
    }

    @Test fun webPageInsteadOfFile() {
        assertEquals("mp4", FileNames.webPageInsteadOf("text/html; charset=utf-8", "video.mp4", "https://x/video.mp4"))
        assertEquals("pdf", FileNames.webPageInsteadOf("text/html", "download", "https://x/a/report.pdf?token=1"))
        assertNull(FileNames.webPageInsteadOf("text/html", "page.html", "https://x/page.html"))
        assertNull(FileNames.webPageInsteadOf("text/html", "watch", "https://www.youtube.com/watch?v=x"))
        assertNull(FileNames.webPageInsteadOf("video/mp4", "video.mp4", "https://x/video.mp4"))
        assertNull(FileNames.webPageInsteadOf(null, "video.mp4", "https://x/video.mp4"))
    }
}

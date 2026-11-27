package io.github.asanaim.shunno.core.youtube

import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder

/**
 * YouTube format resolution without yt-dlp (Android cannot run it).
 *
 * The player endpoint is asked as the `VISIONOS` InnerTube client. As of yt-dlp 2026.11.23 that client
 * returns plain https format URLs (no signature cipher, no PO token, no JS player needed) for every
 * resolution, and the URLs answer HTTP Range requests, so the segmented engine applies.
 * YouTube changes clients often; [CLIENT] is the single place to update when it stops working.
 *
 * Pure Kotlin and org.json only, so it is unit tested on the JVM.
 */
object YouTube {
    /** [requiresJs]: format URLs carry scrambled challenges solved with YouTube's own player code. */
    data class Client(val name: String, val id: Int, val version: String, val userAgent: String, val extra: Map<String, String>, val requiresJs: Boolean = false, val key: String = name)

    val VISIONOS = Client(
        name = "VISIONOS", id = 101, version = "1.02",
        userAgent = "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15",
        extra = mapOf("deviceMake" to "Apple", "deviceModel" to "RealityDevice17,1", "osName" to "visionOS", "osVersion" to "26.5.23O471"),
    )

    /**
     * yt-dlp 2026.11.23's first default client (`tv_samsung`), also its first client for signed in
     * users: accepts the user's own YouTube session, needs no proof of origin token, but its URLs need
     * the signature and `n` challenges solved with the TV player script.
     */
    val TV_SAMSUNG = Client(
        name = "TVHTML5", id = 7, version = "5.20260707",
        userAgent = "Mozilla/5.0 (SMART-TV; Linux; Tizen 2.4.0) AppleWebKit/538.1 (KHTML, like Gecko) Version/2.4.0 TV Safari/538.1",
        extra = mapOf("deviceMake" to "Samsung", "deviceModel" to "UKS9800", "osName" to "Tizen", "osVersion" to "2.4.0"),
        requiresJs = true, key = "TV_SAMSUNG",
    )

    val CLIENT = VISIONOS

    /**
     * The YouTube page's own player response, read from the page (TubeMate's method): no separate
     * request, so no "not a bot" check. Its URLs are unscrambled with the page's own player script and
     * fetched with the page's user agent and the page player's proof of origin token ([withPot]).
     */
    fun pageClient(userAgent: String) = Client(name = "PAGE", id = 2, version = "", userAgent = userAgent, extra = emptyMap(), requiresJs = true, key = "PAGE")

    /** Counts of a player response's formats: with a plain URL, with a scrambled one, and with neither (SABR only). */
    data class FormatCounts(val url: Int, val cipher: Int, val none: Int, val sabr: Boolean)

    fun formatCounts(json: String): FormatCounts {
        val sd = JSONObject(json).optJSONObject("streamingData")
        var u = 0; var c = 0; var n = 0
        for (key in listOf("formats", "adaptiveFormats")) {
            val a = sd?.optJSONArray(key) ?: continue
            for (i in 0 until a.length()) {
                val f = a.optJSONObject(i) ?: continue
                when {
                    f.optString("url").startsWith("https://") -> u++
                    f.has("signatureCipher") || f.has("cipher") -> c++
                    else -> n++
                }
            }
        }
        return FormatCounts(u, c, n, sd?.has("serverAbrStreamingUrl") == true)
    }

    /** Adds the page player's proof of origin token to every URL that has none. */
    fun withPot(p: Player, pot: String?): Player {
        if (pot.isNullOrBlank() || !pot.matches(POT)) return p
        val enc = java.net.URLEncoder.encode(pot, "UTF-8")
        return p.copy(formats = p.formats.map { f -> if (Regex("[?&]pot=").containsMatchIn(f.url)) f else f.copy(url = f.url + "&pot=" + enc) })
    }

    private val POT = Regex("[A-Za-z0-9_=%-]{16,4096}")

    /** Page player script path (ytcfg PLAYER_JS_URL), or null for anything that is not one. */
    fun pagePlayerPath(path: String?): String? = path?.takeIf { it.matches(Regex("/s/player/[A-Za-z0-9_-]{6,}/[A-Za-z0-9_./-]{1,120}\\.js")) && !it.contains("..") }

    const val PLAYER_PATH = "/youtubei/v1/player?prettyPrint=false"
    const val FRAGMENT = "shunno-yt="
    private val ID = Regex("^[A-Za-z0-9_-]{11}$")

    /** Video id from watch, youtu.be, shorts, live, embed and music links; null for anything else. */
    fun videoId(url: String): String? {
        val u = runCatching { URI(url.trim()) }.getOrNull() ?: return null
        if (u.scheme?.lowercase() !in setOf("http", "https")) return null
        val host = u.host?.lowercase()?.removePrefix("www.")?.removePrefix("m.")?.removePrefix("music.") ?: return null
        val path = u.rawPath.orEmpty()
        val id = when (host) {
            "youtu.be" -> path.trim('/').substringBefore('/')
            "youtube.com", "youtube-nocookie.com" -> when {
                path == "/watch" -> query(u.rawQuery)["v"]
                path.startsWith("/shorts/") || path.startsWith("/live/") || path.startsWith("/embed/") || path.startsWith("/v/") ->
                    path.split('/').getOrNull(2)
                else -> null
            }
            else -> null
        }
        return id?.takeIf { ID.matches(it) }
    }

    /** Canonical watch URL carrying the chosen itags, e.g. `...watch?v=ID#shunno-yt=137+140`. */
    fun specUrl(id: String, spec: String) = "https://www.youtube.com/watch?v=$id#$FRAGMENT$spec"

    /** (videoId, itags) when [url] is a spec URL made by [specUrl]. */
    fun parseSpec(url: String): Pair<String, List<Int>>? {
        val frag = url.substringAfter('#', "")
        if (!frag.startsWith(FRAGMENT)) return null
        val id = videoId(url.substringBefore('#')) ?: return null
        val itags = frag.removePrefix(FRAGMENT).split('+').map { it.toIntOrNull() ?: return null }
        if (itags.size !in 1..2) return null
        return id to itags
    }

    fun playerBody(id: String, visitorData: String?, c: Client = VISIONOS, sts: Int? = null): String {
        val client = JSONObject().put("clientName", c.name).put("clientVersion", c.version)
            .put("userAgent", c.userAgent).put("hl", "en").put("gl", "US")
        c.extra.forEach { (k, v) -> client.put(k, v) }
        if (!visitorData.isNullOrBlank()) client.put("visitorData", visitorData)
        val body = JSONObject().put("context", JSONObject().put("client", client)).put("videoId", id)
            .put("contentCheckOk", true).put("racyCheckOk", true)
        if (sts != null) body.put("playbackContext", JSONObject().put("contentPlaybackContext", JSONObject().put("signatureTimestamp", sts)))
        return body.toString()
    }

    fun playerHeaders(visitorData: String?, c: Client = VISIONOS): Map<String, String> = buildMap {
        put("Content-Type", "application/json")
        put("User-Agent", c.userAgent)
        put("X-YouTube-Client-Name", c.id.toString())
        put("X-YouTube-Client-Version", c.version)
        put("Origin", "https://www.youtube.com")
        if (!visitorData.isNullOrBlank()) put("X-Goog-Visitor-Id", visitorData)
    }

    data class Format(
        val itag: Int, val url: String, val mime: String, val codecs: String,
        val hasVideo: Boolean, val hasAudio: Boolean, val height: Int, val fps: Int,
        val bitrate: Long, val contentLength: Long, val drm: Boolean,
        /** Scrambled signature still to be solved (signatureCipher `s`), and the parameter it goes in. */
        val sig: String? = null, val sigParam: String = "signature",
    ) {
        val container get() = mime.substringAfter('/')
        val videoCodec get() = codecs.split(',').map { it.trim() }.firstOrNull { it.startsWith("avc1") || it.startsWith("vp9") || it.startsWith("vp09") || it.startsWith("av01") }
    }

    data class Player(
        val status: String, val reason: String?, val title: String, val author: String, val lengthSec: Long, val live: Boolean,
        val formats: List<Format>, val hlsManifestUrl: String? = null,
        /** Client that answered: its user agent is used for the media requests. */
        val client: Client = VISIONOS,
    )

    /** Pseudo itag of the "whole HLS stream" option, used when YouTube offers no plain format URLs. */
    const val HLS_ITAG = 0

    class UnavailableException(message: String) : Exception(message)

    fun parsePlayer(json: String, client: Client = VISIONOS): Player {
        val o = JSONObject(json)
        val ps = o.optJSONObject("playabilityStatus")
        val status = ps?.optString("status").orEmpty()
        val reason = ps?.optString("reason")?.takeIf { it.isNotBlank() }
        val vd = o.optJSONObject("videoDetails")
        val sd = o.optJSONObject("streamingData")
        val out = ArrayList<Format>()
        for (key in listOf("formats", "adaptiveFormats")) {
            val a = sd?.optJSONArray(key) ?: continue
            for (i in 0 until a.length()) {
                val f = a.optJSONObject(i) ?: continue
                var url = f.optString("url")
                var sig: String? = null
                var sp = "signature"
                if (!url.startsWith("https://") && client.requiresJs && (f.has("signatureCipher") || f.has("cipher"))) {
                    val q = query(f.optString("signatureCipher").ifEmpty { f.optString("cipher") })
                    url = q["url"].orEmpty()
                    sig = q["s"]
                    sp = q["sp"] ?: "signature"
                }
                if (!url.startsWith("https://")) continue // SABR only, or ciphered for a client without a solver
                val mimeFull = f.optString("mimeType")
                val mime = mimeFull.substringBefore(';').trim()
                val codecs = Regex("codecs=\"([^\"]*)\"").find(mimeFull)?.groupValues?.get(1).orEmpty()
                val isVideo = mime.startsWith("video/")
                val muxed = key == "formats"
                out += Format(
                    itag = f.optInt("itag"), url = url, mime = mime, codecs = codecs,
                    hasVideo = isVideo, hasAudio = !isVideo || muxed,
                    height = f.optInt("height"), fps = f.optInt("fps"),
                    bitrate = f.optLong("bitrate"), contentLength = f.optString("contentLength").toLongOrNull() ?: -1,
                    drm = f.has("drmFamilies") || f.has("drmTrackType"),
                    sig = sig, sigParam = sp,
                )
            }
        }
        return Player(
            status = status, reason = reason,
            title = vd?.optString("title").orEmpty().ifBlank { "YouTube video" },
            author = vd?.optString("author").orEmpty(),
            lengthSec = vd?.optString("lengthSeconds")?.toLongOrNull() ?: 0,
            live = vd?.optBoolean("isLive") == true,
            formats = out.filter { !it.drm },
            hlsManifestUrl = sd?.optString("hlsManifestUrl")?.takeIf { it.startsWith("https://") },
            client = client,
        )
    }

    // ---- Challenges (signature and n) of clients that need the player script ----------------------

    private val N_PARAM = Regex("([?&])n=([^&]*)")

    fun nChallenges(p: Player): List<String> = p.formats.mapNotNull { f -> N_PARAM.find(f.url)?.groupValues?.get(2)?.let { decode(it) } }.distinct()
    fun sigChallenges(p: Player): List<String> = p.formats.mapNotNull { it.sig }.distinct()

    /** Final URLs; a format whose challenge stayed unsolved is dropped (its URL would be refused or throttled). */
    fun applySolutions(p: Player, n: Map<String, String>, sig: Map<String, String>): Player = p.copy(
        formats = p.formats.mapNotNull { f ->
            var url = f.url
            N_PARAM.find(url)?.let { m ->
                val solved = n[decode(m.groupValues[2])] ?: return@mapNotNull null
                url = url.replaceRange(m.range, m.groupValues[1] + "n=" + java.net.URLEncoder.encode(solved, "UTF-8"))
            }
            if (f.sig != null) {
                val solved = sig[f.sig] ?: return@mapNotNull null
                url += "&" + f.sigParam + "=" + java.net.URLEncoder.encode(solved, "UTF-8")
            }
            f.copy(url = url, sig = null)
        },
    )

    /** Player script id from any `/s/player/<id>/` path (ytcfg PLAYER_JS_URL, iframe_api). */
    fun playerIdFrom(text: String): String? = Regex("\\\\?/s\\\\?/player\\\\?/([A-Za-z0-9_-]{6,})\\\\?/").find(text)?.groupValues?.get(1)

    fun tvPlayerUrl(playerId: String) = "https://www.youtube.com/s/player/$playerId/tv-player-ias.vflset/tv-player-ias.js"

    fun signatureTimestamp(playerJs: String): Int? = Regex("(?:signatureTimestamp|sts)\\s*:\\s*([0-9]{5})").find(playerJs)?.groupValues?.get(1)?.toIntOrNull()

    /** Input of yt-dlp's EJS solver (`jsc`), as yt-dlp builds it. */
    fun solverInput(playerJs: String, n: List<String>, sig: List<String>): String {
        val requests = org.json.JSONArray()
        if (n.isNotEmpty()) requests.put(JSONObject().put("type", "n").put("challenges", org.json.JSONArray(n)))
        if (sig.isNotEmpty()) requests.put(JSONObject().put("type", "sig").put("challenges", org.json.JSONArray(sig)))
        return JSONObject().put("type", "player").put("player", playerJs).put("requests", requests).put("output_preprocessed", false).toString()
    }

    /** (n solutions, sig solutions) from the solver's output; failures are left out. */
    fun solverOutput(json: String, n: List<String>, sig: List<String>): Pair<Map<String, String>, Map<String, String>> {
        val o = JSONObject(json)
        if (o.optString("type") == "error") throw UnavailableException("The YouTube player script could not be solved (${o.optString("error").take(120)}).")
        val responses = o.optJSONArray("responses") ?: return emptyMap<String, String>() to emptyMap()
        val nOut = HashMap<String, String>()
        val sOut = HashMap<String, String>()
        var i = 0
        for ((kind, list) in listOf("n" to n, "sig" to sig)) {
            if (list.isEmpty()) continue
            val r = responses.optJSONObject(i++) ?: continue
            if (r.optString("type") == "error") continue
            val data = r.optJSONObject("data") ?: continue
            for (c in list) data.optString(c).takeIf { it.isNotEmpty() }?.let { (if (kind == "n") nOut else sOut)[c] = it }
        }
        return nOut to sOut
    }

    private fun decode(s: String) = runCatching { URLDecoder.decode(s, "UTF-8") }.getOrDefault(s)

    /** One row of the TubeMate style quality list. [itags] is video then audio when merged. */
    data class Option(val label: String, val itags: List<Int>, val ext: String, val bytes: Long, val audioOnly: Boolean, val height: Int, val fps: Int = 0)

    /**
     * Quality list. Merges only pairs Android's MediaMuxer can write without re-encoding:
     * H.264 + AAC into MP4, VP9 + Opus into WebM. AV1 is left out (MediaMuxer support varies by device).
     */
    fun options(p: Player): List<Option> {
        val fs = p.formats
        val m4a = fs.filter { !it.hasVideo && it.mime == "audio/mp4" && it.codecs.startsWith("mp4a") }.maxByOrNull { it.bitrate }
        val opus = fs.filter { !it.hasVideo && it.mime == "audio/webm" && it.codecs.startsWith("opus") }.maxByOrNull { it.bitrate }
        val out = ArrayList<Option>()
        val videoOnly = fs.filter { it.hasVideo && !it.hasAudio && it.height > 0 }
        for (h in videoOnly.map { it.height }.distinct().sortedDescending()) {
            val avc = videoOnly.filter { it.height == h && it.videoCodec?.startsWith("avc1") == true }.maxWithOrNull(compareBy({ it.fps }, { it.bitrate }))
            val vp9 = videoOnly.filter { it.height == h && it.videoCodec?.let { c -> c.startsWith("vp9") || c.startsWith("vp09") } == true }.maxWithOrNull(compareBy({ it.fps }, { it.bitrate }))
            if (avc != null && m4a != null) out += pair(avc, m4a, "MP4", h)
            if (vp9 != null && opus != null && (avc == null || vp9.fps > avc.fps)) out += pair(vp9, opus, "WEBM", h)
        }
        fs.filter { it.hasVideo && it.hasAudio && it.mime == "video/mp4" }.forEach { f ->
            out += Option("${f.height}p${fpsTag(f.fps)} MP4 (single file)", listOf(f.itag), "mp4", f.contentLength, false, f.height, f.fps)
        }
        if (out.none { !it.audioOnly } && p.hlsManifestUrl != null && !p.live) {
            out += Option("Best quality (HLS stream)", listOf(HLS_ITAG), "mp4", -1, false, 1)
        }
        listOfNotNull(opus, m4a).sortedByDescending { it.bitrate }.forEach { a ->
            val ext = if (a.mime == "audio/webm") "webm" else "m4a"
            val kind = if (ext == "webm") "Opus" else "AAC"
            out += Option("Audio $kind ${a.bitrate / 1000} kbps (.${ext})", listOf(a.itag), ext, a.contentLength, true, 0)
        }
        return out
    }

    private fun pair(v: Format, a: Format, kind: String, h: Int): Option {
        val bytes = if (v.contentLength > 0 && a.contentLength > 0) v.contentLength + a.contentLength else -1
        return Option("${h}p${fpsTag(v.fps)} $kind", listOf(v.itag, a.itag), kind.lowercase(), bytes, false, h, v.fps)
    }

    private fun fpsTag(fps: Int) = if (fps > 30) fps.toString() else ""

    /**
     * Windows "Best quality", as TubeMate picks it: the highest H.264 MP4 (up to 1080p on YouTube), which
     * every Android phone merges and plays. WebM (VP9, 1440p and up) only when there is no MP4.
     */
    fun best(options: List<Option>): Option? {
        val video = options.filter { !it.audioOnly }
        return video.filter { it.ext == "mp4" }.maxWithOrNull(compareBy<Option>({ it.height }, { it.fps }))
            ?: video.maxWithOrNull(compareBy<Option>({ it.height }, { it.fps }))
    }

    /** Windows "Audio, original quality": highest bitrate audio track, no conversion. */
    fun bestAudio(options: List<Option>): Option? = options.firstOrNull { it.audioOnly }

    fun fileName(title: String, o: Option): String = "$title (${o.label.substringBefore(" (").substringBefore(" kbps").replace(' ', '_')}).${o.ext}"

    private fun query(raw: String?): Map<String, String> = raw.orEmpty().split('&').mapNotNull {
        val k = it.substringBefore('=')
        if (k.isEmpty()) null else k to URLDecoder.decode(it.substringAfter('=', ""), "UTF-8")
    }.toMap()
}

package io.github.asanaim.shunno.core.youtube

import java.net.URI
import java.net.URLDecoder

/**
 * IDM style YouTube: the file addresses the page's own player requests. When YouTube refuses a
 * separate player request ("confirm you're not a bot"), the page's player still plays: its requests
 * already carry the deciphered signature, the throttling parameter and the proof of origin token.
 * A request for a slice of a file (`&range=a-b&rn=..&rbuf=..`) minus those slice parameters is the
 * whole file, which the segmented engine then fetches with Range headers.
 * SABR (YouTube's newer streaming protocol: POST requests or `sabr=1`) has no reusable addresses.
 */
object PlayerCapture {
    data class Stream(
        val itag: Int, val url: String, val mime: String, val contentLength: Long,
        val sabr: Boolean, val hasPot: Boolean, val hasN: Boolean, val hadRange: Boolean,
    ) {
        val isAudio get() = mime.startsWith("audio/")
        val isVideo get() = mime.startsWith("video/")
    }

    private val SLICE_PARAMS = setOf("range", "rn", "rbuf", "ump", "srfvp", "alr", "cpn_sq")

    /** The proof of origin token in a googlevideo.com media request's address (GET or SABR POST), if any. */
    fun potOf(url: String): String? {
        val u = runCatching { URI(url) }.getOrNull() ?: return null
        if (u.host?.lowercase()?.endsWith(".googlevideo.com") != true) return null
        val raw = u.rawQuery.orEmpty().split('&').firstOrNull { it.startsWith("pot=") }?.substringAfter('=') ?: return null
        return runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrNull()?.takeIf { it.length in 16..4096 }
    }

    /** Null for anything that is not a googlevideo.com media request. */
    fun parse(url: String, method: String = "GET"): Stream? {
        val u = runCatching { URI(url) }.getOrNull() ?: return null
        val host = u.host?.lowercase() ?: return null
        if (u.scheme != "https" || !host.endsWith(".googlevideo.com") || u.rawPath != "/videoplayback") return null
        val pairs = u.rawQuery.orEmpty().split('&').filter { it.isNotEmpty() }.map { it.substringBefore('=') to it.substringAfter('=', "") }
        val q = pairs.associate { (k, v) -> k to runCatching { URLDecoder.decode(v, "UTF-8") }.getOrDefault(v) }
        val itag = q["itag"]?.toIntOrNull() ?: return null
        val kept = pairs.filter { it.first !in SLICE_PARAMS }.joinToString("&") { "${it.first}=${it.second}" }
        return Stream(
            itag = itag,
            url = "https://$host/videoplayback?$kept",
            mime = q["mime"].orEmpty(),
            contentLength = q["clen"]?.toLongOrNull() ?: -1,
            sabr = method.equals("POST", ignoreCase = true) || q["sabr"] == "1",
            hasPot = q.containsKey("pot"),
            hasN = q.containsKey("n"),
            hadRange = q.containsKey("range"),
        )
    }

    /** The player API's quality names. */
    fun qualityName(height: Int): String = when {
        height >= 2160 -> "hd2160"
        height >= 1440 -> "hd1440"
        height >= 1080 -> "hd1080"
        height >= 720 -> "hd720"
        height >= 480 -> "large"
        height >= 360 -> "medium"
        height >= 240 -> "small"
        else -> "tiny"
    }

    data class Meta(val itag: Int, val height: Int, val fps: Int, val audio: Boolean, val contentLength: Long)

    /** `streamingData.adaptiveFormats` of the page's own player response: metadata only (no URLs needed). */
    fun parseMeta(json: String): List<Meta> {
        val a = org.json.JSONArray(json)
        return (0 until a.length()).mapNotNull { i ->
            val f = a.optJSONObject(i) ?: return@mapNotNull null
            val mime = f.optString("mimeType")
            Meta(f.optInt("itag"), f.optInt("height"), f.optInt("fps"), mime.startsWith("audio/"), f.optString("contentLength").toLongOrNull() ?: -1)
        }.filter { it.itag > 0 }
    }

    /** Heights offered, highest first (the player picks the codec it can decode). */
    fun heights(meta: List<Meta>): List<Int> = meta.filter { !it.audio && it.height > 0 }.map { it.height }.distinct().sortedDescending()
}

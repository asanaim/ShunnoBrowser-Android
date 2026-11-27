package io.github.asanaim.shunno.core.media

import org.json.JSONObject
import java.net.URI

/**
 * Vimeo: the player config (`player.vimeo.com/video/<id>/config`, or `window.playerConfig` in the
 * player page) lists progressive MP4 files when the owner allows them, and HLS/DASH manifests.
 * Direct config requests are often refused (403) without the page's signed URL, so the page script
 * hands the config it already loaded to the host.
 */
object Vimeo {
    private val ID = Regex("^\\d{4,12}$")

    fun videoId(url: String): String? {
        val u = runCatching { URI(url.trim()) }.getOrNull() ?: return null
        if (u.scheme?.lowercase() !in setOf("http", "https")) return null
        val host = u.host?.lowercase()?.removePrefix("www.") ?: return null
        val parts = u.rawPath.orEmpty().split('/').filter { it.isNotEmpty() }
        return when (host) {
            "vimeo.com" -> parts.firstOrNull { ID.matches(it) }
            "player.vimeo.com" -> if (parts.getOrNull(0) == "video") parts.getOrNull(1)?.takeIf { ID.matches(it) } else null
            else -> null
        }
    }

    data class File(val label: String, val url: String, val height: Int, val fps: Int)
    data class Config(val id: String, val title: String, val progressive: List<File>, val hls: String?, val drm: Boolean)

    fun parseConfig(json: String): Config {
        val o = JSONObject(json)
        val video = o.optJSONObject("video")
        val files = o.optJSONObject("request")?.optJSONObject("files")
        val prog = ArrayList<File>()
        files?.optJSONArray("progressive")?.let { a ->
            for (i in 0 until a.length()) {
                val f = a.optJSONObject(i) ?: continue
                val url = f.optString("url")
                if (!url.startsWith("https://")) continue
                val h = f.optInt("height")
                prog += File(f.optString("quality").ifBlank { "${h}p" }, url, h, f.optInt("fps"))
            }
        }
        val hls = files?.optJSONObject("hls")?.let { h ->
            val cdns = h.optJSONObject("cdns")
            val cdn = cdns?.optJSONObject(h.optString("default_cdn")) ?: cdns?.keys()?.asSequence()?.firstOrNull()?.let { cdns.optJSONObject(it) }
            (cdn?.optString("avc_url")?.takeIf { it.startsWith("https://") } ?: cdn?.optString("url"))?.takeIf { it.startsWith("https://") }
        }
        val drm = files?.has("drm") == true || o.optJSONObject("request")?.has("drm") == true
        return Config(
            id = video?.opt("id")?.toString().orEmpty(),
            title = video?.optString("title").orEmpty().ifBlank { "Vimeo video" },
            progressive = prog.sortedByDescending { it.height },
            hls = hls,
            drm = drm,
        )
    }
}

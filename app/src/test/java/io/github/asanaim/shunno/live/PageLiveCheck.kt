package io.github.asanaim.shunno.live

import io.github.asanaim.shunno.core.youtube.YouTube
import io.github.asanaim.shunno.host.YouTubeResolver
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.net.HttpURLConnection
import java.net.URL

/**
 * Manual: TubeMate's method against live YouTube. Reads the mobile watch page's own player response
 * and player script path (as Shunno reads them from the page), unscrambles with the app's solver
 * assets under node, then asks for the first bytes of each kind of file. No proof of origin token
 * here (no page player ran), so refusals measure what the token is needed for.
 * `-Dshunno.live=VIDEO_ID`. Skipped in CI.
 */
class PageLiveCheck {
    private val ua = "Mozilla/5.0 (Linux; Android 13; SM-G998B) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/142.0.0.0 Mobile Safari/537.36"

    @Test fun pageEndToEnd() {
        val id = System.getProperty("shunno.live") ?: ""
        assumeTrue(id.isNotEmpty())
        val c = URL("https://m.youtube.com/watch?v=$id").openConnection() as HttpURLConnection
        c.setRequestProperty("User-Agent", ua)
        c.setRequestProperty("Accept-Language", "en-US,en;q=0.9")
        val html = c.inputStream.bufferedReader().readText()
        val path = Regex("\"PLAYER_JS_URL\":\"([^\"]+)\"").find(html)?.groupValues?.get(1)?.replace("\\/", "/")
        val start = html.indexOf("ytInitialPlayerResponse = ").takeIf { it >= 0 }?.plus(26)
            ?: html.indexOf("ytInitialPlayerResponse\":").takeIf { it >= 0 }?.plus(25)
        println("LIVE page html=${html.length} playerPath=$path responseAt=$start")
        if (start == null) {
            Regex("var ytInitialPlayerResponse = '([^']*)'").find(html)?.let { println("LIVE escaped response present") }
            return
        }
        val obj = JSONObject(org.json.JSONTokener(html.substring(start)))
        val json = obj.toString()
        println("LIVE status=${obj.optJSONObject("playabilityStatus")?.optString("status")} reason=${obj.optJSONObject("playabilityStatus")?.optString("reason")} counts=${YouTube.formatCounts(json)}")
        val p = runCatching { YouTubeResolver.resolvePage(id, YouTubeResolver.PageState(json, path, null, ua), TvLiveCheck.NodeSolver()) }
        println("LIVE resolvePage: ${p.exceptionOrNull() ?: "formats=${p.getOrNull()?.formats?.size}"}")
        p.getOrNull()?.formats?.distinctBy { it.hasVideo to it.hasAudio }?.forEach { f ->
            val m = URL(f.url + "&range=0-9999").openConnection() as HttpURLConnection
            m.setRequestProperty("User-Agent", ua)
            println("LIVE media itag=${f.itag} video=${f.hasVideo} audio=${f.hasAudio} -> HTTP ${m.responseCode} bytes=${runCatching { m.inputStream.readBytes().size }.getOrDefault(-1)}")
        }
    }
}

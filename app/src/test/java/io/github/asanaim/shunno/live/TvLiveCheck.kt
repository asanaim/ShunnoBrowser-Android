package io.github.asanaim.shunno.live

import io.github.asanaim.shunno.core.download.DownloadEngine
import io.github.asanaim.shunno.core.download.DownloadRequest
import io.github.asanaim.shunno.core.youtube.YouTube
import io.github.asanaim.shunno.host.ChallengeSolver
import io.github.asanaim.shunno.host.YouTubeResolver
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.net.URL

/**
 * Manual: the TV client path end to end against live YouTube, with the app's own solver assets run
 * by node instead of a WebView. `-Dshunno.live=VIDEO_ID`. Skipped in CI.
 */
class TvLiveCheck {
    internal class NodeSolver : ChallengeSolver {
        private val assets = File("src/main/assets/ejs")
        override fun currentPlayerId(fromPage: String?) = YouTube.playerIdFrom(URL("https://www.youtube.com/iframe_api").readText())!!
        override fun tvPlayer(id: String) = URL(YouTube.tvPlayerUrl(id)).readText()
        override fun pagePlayer(path: String) = URL("https://www.youtube.com$path").readText()
        override fun solve(playerJs: String, n: List<String>, sig: List<String>): Pair<Map<String, String>, Map<String, String>> {
            val script = File.createTempFile("solve", ".js")
            script.writeText(File(assets, "lib.min.js").readText() + "\nObject.assign(globalThis, lib);\n" + File(assets, "core.min.js").readText() +
                "\nconsole.log(JSON.stringify(jsc(" + YouTube.solverInput(playerJs, n, sig) + ")));")
            val p = ProcessBuilder("node", script.path).redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader().readText()
            p.waitFor()
            script.delete()
            return YouTube.solverOutput(out.trim().lines().last(), n, sig)
        }
    }

    @Test fun tvEndToEnd() = runBlocking {
        val id = System.getProperty("shunno.live") ?: ""
        assumeTrue(id.isNotEmpty())
        YouTubeResolver.solver = NodeSolver()
        YouTubeResolver.tvOnly = true
        try {
            val p = YouTubeResolver.resolve(id, null, fresh = true, page = null)
            println("LIVE client=${p.client.key} status=${p.status} formats=${p.formats.size} options=${YouTube.options(p).take(4).map { it.label }}")
            val engine = DownloadEngine()
            for (itag in listOf(251, 248)) {
                val f = p.formats.firstOrNull { it.itag == itag } ?: continue
                val probe = engine.probe(DownloadRequest(f.url, p.client.userAgent, null, { null }, 1))
                println("LIVE itag=$itag probe total=${probe.totalBytes} range=${probe.rangeSupported} type=${probe.contentType}")
            }
        } finally {
            YouTubeResolver.solver = null
            YouTubeResolver.tvOnly = false
        }
    }
}

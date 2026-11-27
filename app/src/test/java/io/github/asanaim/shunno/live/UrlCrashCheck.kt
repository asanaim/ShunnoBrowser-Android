package io.github.asanaim.shunno.live

import io.github.asanaim.shunno.core.Hosts
import io.github.asanaim.shunno.core.UrlSanitizer
import io.github.asanaim.shunno.core.filter.FilterEngine
import io.github.asanaim.shunno.core.filter.FilterParser
import io.github.asanaim.shunno.core.filter.FilterStats
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Manual: every request URL of a recorded browsing flow through the network thread code. -Dshunno.urls=file */
class UrlCrashCheck {
    @Test fun recordedUrls() {
        val f = System.getProperty("shunno.urls")?.let(::File)
        assumeTrue(f != null && f.isFile)
        val dir = System.getProperty("shunno.lists")?.let(::File)
        val text = dir?.listFiles { x -> x.name.endsWith(".txt") }?.sortedBy { it.name }?.joinToString("\n") { it.readText() } ?: ""
        val engine = FilterEngine.Builder().also { FilterParser.parse(text + "\n" + File("src/main/assets/builtin_filters.txt").readText(), it, FilterStats()) }.build()
        val urls = f!!.readLines().filter { it.isNotBlank() }
        var blocked = 0
        var failures = 0
        val pages = listOf(null, "www.bing.com", "www.utorrent.com", "www.bittorrent.com")
        for (u in urls) for (ph in pages) {
            try {
                if (engine.shouldBlock(u, ph)) blocked++
                Hosts.hostOf(u); UrlSanitizer.sanitize(u)
            } catch (e: Throwable) {
                failures++
                println("CRASH ${e.javaClass.simpleName}: ${e.message?.take(120)} for ${u.take(160)} page=$ph")
            }
        }
        println("CHECKED ${urls.size} urls x ${pages.size} pages, blocked=$blocked, failures=$failures")
    }
}

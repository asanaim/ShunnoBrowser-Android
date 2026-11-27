package io.github.asanaim.shunno.live

import io.github.asanaim.shunno.core.download.DownloadEngine
import io.github.asanaim.shunno.core.download.DownloadRequest
import io.github.asanaim.shunno.core.download.DownloadSink
import io.github.asanaim.shunno.core.download.SegmentPlanner
import io.github.asanaim.shunno.core.youtube.YouTube
import io.github.asanaim.shunno.host.YouTubeResolver
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.RandomAccessFile

/** Manual check against live YouTube: `-Dshunno.live=VIDEO_ID`. Skipped in CI. */
class YouTubeLiveCheck {
    @Test fun endToEnd() = runBlocking {
        val id = System.getProperty("shunno.live") ?: ""
        assumeTrue(id.isNotEmpty())
        val p = YouTubeResolver.resolve(id, null, fresh = true)
        val opts = YouTube.options(p)
        println("LIVE status=${p.status} formats=${p.formats.size} options=${opts.map { it.label }}")
        val engine = DownloadEngine()
        for (itag in listOf(140, 137)) {
            val f = p.formats.first { it.itag == itag }
            val req = DownloadRequest(f.url, YouTube.CLIENT.userAgent, "https://www.youtube.com/", { null }, 8)
            val probe = engine.probe(req)
            println("LIVE probe itag=$itag total=${probe.totalBytes} range=${probe.rangeSupported} type=${probe.contentType} final=${probe.finalUrl.take(40)}")
            val file = java.io.File.createTempFile("yt$itag", ".bin")
            RandomAccessFile(file, "rw").use { raf ->
                val sink = object : DownloadSink {
                    override fun write(position: Long, buffer: ByteArray, length: Int) = synchronized(raf) { raf.seek(position); raf.write(buffer, 0, length) }
                    override fun truncate(size: Long) = synchronized(raf) { raf.setLength(size) }
                }
                val all = SegmentPlanner.plan(probe.totalBytes, 8)
                // Small scale: the audio file whole; the video's first three segments, 1 MiB each.
                val work = if (itag == 140) all else all.take(3).map { s -> io.github.asanaim.shunno.core.download.Segment(s.start, minOf(s.end, s.start + 1024 * 1024 - 1)) }
                val t0 = System.nanoTime()
                var bytes = 0L
                engine.download(req, probe, work, sink) { n -> synchronized(this) { bytes += n } }
                println("LIVE itag=$itag downloaded=$bytes in ${(System.nanoTime() - t0) / 1_000_000} ms, segments=${work.size}, complete=${work.all { it.complete }}")
            }
            file.delete()
        }
    }
}

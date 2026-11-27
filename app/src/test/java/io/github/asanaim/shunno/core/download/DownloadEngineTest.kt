package io.github.asanaim.shunno.core.download

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.net.InetSocketAddress
import java.util.Random
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/** Integration tests against a real local HTTP server (JDK HttpServer). */
class DownloadEngineTest {
    private lateinit var server: HttpServer
    private val data = ByteArray(5 * 1024 * 1024 + 123).also { Random(7).nextBytes(it) }
    @Volatile private var etag = "\"v1\""
    @Volatile private var supportRanges = true
    @Volatile private var slowMs = 0L
    private val rangeRequests = AtomicInteger()
    private val seenCookies = ConcurrentLinkedQueue<String>()
    private var base = ""

    @Before fun start() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = java.util.concurrent.Executors.newCachedThreadPool()
        server.createContext("/file") { ex -> serveFile(ex) }
        server.createContext("/redirect") { ex ->
            ex.responseHeaders.add("Location", "/file")
            ex.sendResponseHeaders(302, -1)
            ex.close()
        }
        server.createContext("/missing") { ex ->
            ex.sendResponseHeaders(404, -1)
            ex.close()
        }
        server.start()
        base = "http://127.0.0.1:${server.address.port}"
    }

    @After fun stop() = server.stop(0)

    private fun serveFile(ex: HttpExchange) {
        ex.requestHeaders.getFirst("Cookie")?.let { seenCookies.add(it) }
        val range = ex.requestHeaders.getFirst("Range")
        val ifRange = ex.requestHeaders.getFirst("If-Range")
        ex.responseHeaders.add("ETag", etag)
        ex.responseHeaders.add("Content-Type", "application/octet-stream")
        ex.responseHeaders.add("Content-Disposition", "attachment; filename=\"data.bin\"")
        val honour = supportRanges && range != null && (ifRange == null || ifRange == etag)
        try {
            if (honour) {
                rangeRequests.incrementAndGet()
                val spec = range!!.removePrefix("bytes=")
                val a = spec.substringBefore('-').toLong()
                val b = spec.substringAfter('-').ifEmpty { "${data.size - 1}" }.toLong().coerceAtMost(data.size - 1L)
                ex.responseHeaders.add("Content-Range", "bytes $a-$b/${data.size}")
                ex.sendResponseHeaders(206, b - a + 1)
                ex.responseBody.use { out -> writeSlow(out, a.toInt(), (b - a + 1).toInt()) }
            } else {
                ex.sendResponseHeaders(200, data.size.toLong())
                ex.responseBody.use { out -> writeSlow(out, 0, data.size) }
            }
        } catch (_: java.io.IOException) {
            // client disconnected (cancel test)
        } finally {
            ex.close()
        }
    }

    private fun writeSlow(out: java.io.OutputStream, off: Int, len: Int) {
        var p = off
        val end = off + len
        while (p < end) {
            val n = minOf(32 * 1024, end - p)
            out.write(data, p, n)
            p += n
            if (slowMs > 0) Thread.sleep(slowMs)
        }
    }

    private class FileSink(f: File) : DownloadSink, AutoCloseable {
        private val raf = RandomAccessFile(f, "rw")
        override fun write(position: Long, buffer: ByteArray, length: Int) {
            val bb = java.nio.ByteBuffer.wrap(buffer, 0, length)
            var pos = position
            while (bb.hasRemaining()) pos += raf.channel.write(bb, pos)
        }
        override fun truncate(size: Long) = raf.channel.truncate(size).let { }
        override fun close() = raf.close()
    }

    private fun req(path: String = "/file", n: Int = 8) =
        DownloadRequest("$base$path", "ShunnoTest", "$base/page", { "sid=abc" }, n)

    private val engine = DownloadEngine(retryBaseDelayMs = 10)

    @Test fun multiConnectionDownloadIsByteExact(): Unit = runBlocking {
        val f = File.createTempFile("shunno-dl", ".bin")
        val probe = engine.probe(req())
        assertTrue(probe.rangeSupported)
        assertEquals(data.size.toLong(), probe.totalBytes)
        assertEquals("\"v1\"", DownloadEngine.validator(probe))
        val segs = SegmentPlanner.plan(probe.totalBytes, 8)
        assertEquals(5, segs.size) // 5 MiB -> five 1 MiB segments
        val progress = AtomicLong()
        FileSink(f).use { engine.download(req(), probe, segs, it) { n -> progress.addAndGet(n) } }
        assertArrayEquals(data, f.readBytes())
        assertEquals(data.size.toLong(), progress.get())
        assertTrue(seenCookies.all { it == "sid=abc" })
        f.delete()
    }

    @Test fun followsRedirectAndFallsBackToSingleStream(): Unit = runBlocking {
        supportRanges = false
        val f = File.createTempFile("shunno-dl", ".bin")
        val probe = engine.probe(req("/redirect"))
        assertFalse(probe.rangeSupported)
        assertTrue(probe.finalUrl.endsWith("/file"))
        FileSink(f).use { engine.download(req("/redirect"), probe, null, it) { } }
        assertArrayEquals(data, f.readBytes())
        f.delete()
    }

    @Test fun pauseAndResumeContinuesFromOffsets(): Unit = runBlocking {
        slowMs = 25
        val f = File.createTempFile("shunno-dl", ".bin")
        val probe = engine.probe(req())
        val segs = SegmentPlanner.plan(probe.totalBytes, 4)
        val sink = FileSink(f)
        val job: Job = launch { engine.download(req(), probe, segs, sink) { } }
        delay(300)
        job.cancel()
        job.join()
        val partial = segs.sumOf { it.done }
        assertTrue("partial=$partial", partial in 1 until data.size)
        // Persist and restore the state like the app does.
        val restored = Segment.decode(Segment.encode(segs))!!
        slowMs = 0
        val before = rangeRequests.get()
        engine.download(req(), probe, restored, sink) { }
        sink.close()
        assertArrayEquals(data, f.readBytes())
        assertTrue(rangeRequests.get() > before)
        f.delete()
    }

    @Test fun changedFileIsDetectedOnResume(): Unit = runBlocking {
        val probe = engine.probe(req())
        val segs = SegmentPlanner.plan(probe.totalBytes, 2)
        segs[0].advance(10)
        etag = "\"v2\"" // the server file changed; If-Range no longer matches, server sends 200
        val f = File.createTempFile("shunno-dl", ".bin")
        try {
            FileSink(f).use { engine.download(req(), probe, segs, it) { } }
            fail("expected ServerChangedException")
        } catch (e: ServerChangedException) {
            // expected
        } catch (e: CancellationException) {
            fail("unexpected cancel")
        } finally {
            f.delete()
        }
    }

    @Test fun httpErrorIsReported(): Unit = runBlocking {
        try {
            engine.probe(req("/missing"))
            fail("expected HttpStatusException")
        } catch (e: HttpStatusException) {
            assertEquals(404, e.code)
        }
    }

    @Test fun contentRangeParsing() {
        assertEquals(100L, DownloadEngine.parseContentRangeTotal("bytes 0-0/100", 0))
        assertEquals(-1L, DownloadEngine.parseContentRangeTotal("bytes 0-0/*", 0))
        assertEquals(-1L, DownloadEngine.parseContentRangeTotal("bytes 5-9/100", 0))
        assertEquals(-1L, DownloadEngine.parseContentRangeTotal("garbage", 0))
        assertEquals(5L, DownloadEngine.parseContentRangeStart("bytes 5-9/100"))
    }
}

package io.github.asanaim.shunno.core.download

import io.github.asanaim.shunno.core.Hosts

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.Collections
import kotlin.coroutines.coroutineContext

/** Positional, thread safe output. Implemented over a FileChannel on Android and in tests. */
interface DownloadSink {
    fun write(position: Long, buffer: ByteArray, length: Int)
    fun truncate(size: Long)
}

class HttpStatusException(val code: Int) : IOException("HTTP $code")

/** The server no longer serves the same file (validator mismatch or range ignored). */
class ServerChangedException(message: String) : IOException(message)

class DownloadRequest(
    val url: String,
    val userAgent: String?,
    val referer: String?,
    /** Cookie header for a URL, looked up again after every cross host redirect. */
    val cookies: (String) -> String?,
    val connections: Int,
    /** The one non-public host this download may connect to (see [io.github.asanaim.shunno.core.Hosts.mayConnect]). */
    val allowedLocalHost: String? = io.github.asanaim.shunno.core.Hosts.localStartHost(url),
    /** Every hop is checked with this; tests replace it. */
    val mayConnect: (String) -> Boolean = { io.github.asanaim.shunno.core.Hosts.mayConnect(it, allowedLocalHost) },
)

data class ProbeResult(
    val finalUrl: String,
    /** -1 when the server did not say. */
    val totalBytes: Long,
    val rangeSupported: Boolean,
    val etag: String?,
    val lastModified: String?,
    val contentType: String?,
    val contentDisposition: String?,
)

/**
 * Multi connection HTTP downloader. Range support is accepted only when the probe returns 206 with
 * a matching `Content-Range`; otherwise the file is fetched as one stream. Each segment request
 * carries `If-Range` with the strong ETag or Last-Modified validator, and its 206 response must
 * start at the requested offset with the same total size, so bytes of a changed file are never
 * mixed into a partial one.
 */
class DownloadEngine(
    private val openConnection: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
    private val bufferSize: Int = 64 * 1024,
    private val maxRetries: Int = 3,
    private val retryBaseDelayMs: Long = 1000,
    private val connectTimeoutMs: Int = 20_000,
    private val readTimeoutMs: Int = 30_000,
) {

    suspend fun probe(request: DownloadRequest): ProbeResult = withContext(Dispatchers.IO) {
        var conn = connect(request, request.url, mapOf("Range" to "bytes=0-0"))
        // 416: an empty file, or a server that refuses the one byte range; ask once without a range.
        if (conn.responseCode == 416) {
            conn.disconnect()
            conn = connect(request, request.url, emptyMap())
        }
        try {
            val code = conn.responseCode
            val finalUrl = conn.url.toString()
            val type = conn.getHeaderField("Content-Type")
            val disposition = conn.getHeaderField("Content-Disposition")
            val etag = conn.getHeaderField("ETag")
            val lastModified = conn.getHeaderField("Last-Modified")
            when (code) {
                206 -> {
                    val total = parseContentRangeTotal(conn.getHeaderField("Content-Range"), 0)
                    ProbeResult(finalUrl, total, total > 0, etag, lastModified, type, disposition)
                }
                200 -> ProbeResult(finalUrl, conn.contentLengthLong, false, etag, lastModified, type, disposition)
                else -> throw HttpStatusException(code)
            }
        } finally {
            conn.disconnect()
        }
    }

    /**
     * Downloads into [sink]. [segments] are the ranges to fetch (from [SegmentPlanner] or a saved
     * state); with no range support pass null and the file is fetched as one stream from 0.
     * [onProgress] is called from worker threads after each buffer with the bytes just written.
     */
    suspend fun download(
        request: DownloadRequest,
        probe: ProbeResult,
        segments: List<Segment>?,
        sink: DownloadSink,
        onProgress: (Long) -> Unit,
    ) = withContext(Dispatchers.IO) {
        if (segments == null || !probe.rangeSupported) {
            singleStream(request, probe, sink, onProgress)
            return@withContext
        }
        val open: MutableSet<HttpURLConnection> = Collections.synchronizedSet(HashSet())
        try {
            coroutineScope {
                for (segment in segments) {
                    if (segment.complete) continue
                    launch { fetchSegment(request, probe, segment, sink, open, onProgress) }
                }
            }
        } finally {
            // Unblocks reads that are still waiting when the job was cancelled.
            synchronized(open) { open.toList() }.forEach { it.disconnect() }
        }
        val incomplete = segments.firstOrNull { !it.complete }
        if (incomplete != null) throw IOException("segment $incomplete incomplete")
    }

    private suspend fun fetchSegment(
        request: DownloadRequest,
        probe: ProbeResult,
        segment: Segment,
        sink: DownloadSink,
        open: MutableSet<HttpURLConnection>,
        onProgress: (Long) -> Unit,
    ) {
        var attempt = 0
        while (!segment.complete) {
            coroutineContext.ensureActive()
            try {
                val from = segment.nextOffset
                val headers = HashMap<String, String>()
                headers["Range"] = "bytes=$from-${segment.end}"
                validator(probe)?.let { headers["If-Range"] = it }
                val conn = connect(request, probe.finalUrl, headers)
                open.add(conn)
                try {
                    when (val code = conn.responseCode) {
                        206 -> {
                            val cr = conn.getHeaderField("Content-Range")
                            val start = parseContentRangeStart(cr)
                            val total = parseContentRangeTotal(cr, from)
                            if (start != from || (probe.totalBytes > 0 && total != probe.totalBytes)) {
                                throw ServerChangedException("unexpected Content-Range $cr for offset $from")
                            }
                        }
                        200 -> throw ServerChangedException("server ignored the range request")
                        else -> throw HttpStatusException(code)
                    }
                    conn.inputStream.use { copy(it, segment, sink, onProgress) }
                } finally {
                    open.remove(conn)
                    conn.disconnect()
                }
                attempt = 0
            } catch (e: CancellationException) {
                throw e
            } catch (e: ServerChangedException) {
                throw e
            } catch (e: HttpStatusException) {
                if (e.code in 400..499 && e.code != 408 && e.code != 429) throw e
                attempt = retryOrThrow(attempt, e)
            } catch (e: IOException) {
                coroutineContext.ensureActive()
                attempt = retryOrThrow(attempt, e)
            }
        }
    }

    private suspend fun retryOrThrow(attempt: Int, e: IOException): Int {
        if (attempt >= maxRetries) throw e
        delay(retryBaseDelayMs shl attempt)
        return attempt + 1
    }

    private suspend fun copy(input: InputStream, segment: Segment, sink: DownloadSink, onProgress: (Long) -> Unit) {
        val buf = ByteArray(bufferSize)
        val ctx = coroutineContext
        while (ctx.isActive && !segment.complete) {
            val remaining = segment.length - segment.done
            val want = if (remaining < buf.size) remaining.toInt() else buf.size
            val n = input.read(buf, 0, want)
            if (n < 0) throw IOException("connection closed at ${segment.nextOffset}")
            if (n == 0) continue
            sink.write(segment.nextOffset, buf, n)
            segment.advance(n.toLong())
            onProgress(n.toLong())
        }
        ctx.ensureActive()
    }

    private suspend fun singleStream(request: DownloadRequest, probe: ProbeResult, sink: DownloadSink, onProgress: (Long) -> Unit) {
        val conn = connect(request, probe.finalUrl, emptyMap())
        try {
            val code = conn.responseCode
            if (code != 200) throw HttpStatusException(code)
            sink.truncate(0)
            var position = 0L
            val buf = ByteArray(bufferSize)
            val ctx = coroutineContext
            conn.inputStream.use { input ->
                while (true) {
                    ctx.ensureActive()
                    val n = input.read(buf)
                    if (n < 0) break
                    if (n == 0) continue
                    sink.write(position, buf, n)
                    position += n
                    onProgress(n.toLong())
                }
            }
            val expected = conn.contentLengthLong
            if (expected >= 0 && position != expected) throw IOException("got $position of $expected bytes")
        } finally {
            conn.disconnect()
        }
    }

    /** Opens a connection and follows up to 8 redirects manually (http and https only). */
    private fun connect(request: DownloadRequest, url: String, extra: Map<String, String>): HttpURLConnection {
        var current = url
        repeat(MAX_REDIRECTS + 1) {
            val scheme = current.substringBefore(':').lowercase()
            if (scheme != "http" && scheme != "https") throw IOException("unsupported scheme")
            if (!request.mayConnect(current)) throw IOException("blocked: the address leads to the local network")
            val conn = openConnection(URL(current))
            conn.instanceFollowRedirects = false
            conn.connectTimeout = connectTimeoutMs
            conn.readTimeout = readTimeoutMs
            conn.useCaches = false
            conn.setRequestProperty("Accept-Encoding", "identity")
            request.userAgent?.let { conn.setRequestProperty("User-Agent", it) }
            // After a redirect to another host only the page's origin is sent, as browsers do by default.
            request.referer?.let { r -> refererFor(r, url, current)?.let { conn.setRequestProperty("Referer", it) } }
            request.cookies(current)?.takeIf { it.isNotBlank() }?.let { conn.setRequestProperty("Cookie", it) }
            extra.forEach { (k, v) -> conn.setRequestProperty(k, v) }
            val code = conn.responseCode
            if (code in REDIRECT_CODES) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) throw IOException("redirect without Location")
                current = URI(current).resolve(location.trim()).toString()
                return@repeat
            }
            return conn
        }
        throw IOException("too many redirects")
    }

    companion object {
        private const val MAX_REDIRECTS = 8

        /**
         * Referer for a hop: the page address while on the start host, its origin on another host,
         * nothing when an https page leads to an http address.
         */
        fun refererFor(referer: String, start: String, current: String): String? = when {
            referer.startsWith("https:", true) && current.startsWith("http:", true) -> null
            Hosts.hostOf(current) == Hosts.hostOf(start) -> referer
            else -> originOf(referer)
        }

        /** `https://host[:port]/` of a URL, or the URL itself if it cannot be parsed. */
        fun originOf(u: String): String = try {
            val x = URI(u)
            x.scheme + "://" + x.rawAuthority + "/"
        } catch (_: Exception) {
            u
        }
        private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)

        fun validator(probe: ProbeResult): String? {
            val etag = probe.etag?.trim()
            if (!etag.isNullOrEmpty() && !etag.startsWith("W/")) return etag
            return probe.lastModified?.trim()?.ifEmpty { null }
        }

        /** Total of `bytes a-b/total`, or -1 when absent, `*`, malformed or [expectedStart] mismatches. */
        fun parseContentRangeTotal(header: String?, expectedStart: Long): Long {
            if (header == null) return -1
            val start = parseContentRangeStart(header) ?: return -1
            if (start != expectedStart) return -1
            val total = header.substringAfter('/', "").trim()
            return total.toLongOrNull()?.takeIf { it > 0 } ?: -1
        }

        fun parseContentRangeStart(header: String?): Long? {
            if (header == null) return null
            val h = header.trim()
            if (!h.startsWith("bytes", ignoreCase = true)) return null
            val range = h.substring(5).trim().substringBefore('/')
            return range.substringBefore('-').trim().toLongOrNull()
        }
    }
}

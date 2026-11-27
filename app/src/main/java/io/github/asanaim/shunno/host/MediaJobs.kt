package io.github.asanaim.shunno.host

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.webkit.CookieManager
import io.github.asanaim.shunno.core.Hosts
import io.github.asanaim.shunno.core.download.DownloadSink
import io.github.asanaim.shunno.core.youtube.YouTube
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.nio.ByteBuffer
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Stream jobs that Windows hands to FFmpeg, done with Android platform APIs instead (Android does
 * not allow running downloaded executables, and FFmpeg would not fit the size budget).
 * - HLS: playlists, variant choice, byte ranges, fMP4 init sections and AES-128 decryption; the
 *   segments are joined losslessly (.ts, or .mp4 for fMP4 streams).
 * - DASH: separate video and audio files merged with MediaMuxer (MP4, or WebM for VP8/VP9).
 * - YouTube: formats resolved by [YouTubeResolver], then the same segmented download and merge.
 * SAMPLE-AES and other DRM schemes are refused.
 */
object MediaJobs {
    private const val MAX_PLAYLIST = 8 * 1024 * 1024

    lateinit var appContext: Context

    private data class Seg(val url: String, val range: LongRange?, val key: Key?, val seq: Long, val isInit: Boolean)
    private data class Key(val url: String, val iv: ByteArray?)

    suspend fun hls(d: Downloads, t: DlTask, cookies: CookieManager) {
        var url = t.finalUrl ?: t.url
        var text = fetchText(d, t, url, cookies)
        if (text.contains("#EXT-X-STREAM-INF")) {
            url = bestVariant(url, text) ?: throw IOException("No playable stream in the playlist")
            text = fetchText(d, t, url, cookies)
        }
        t.finalUrl = url
        val segs = parseMedia(url, text)
        if (segs.isEmpty()) throw IOException("The playlist has no segments (a live stream cannot be saved)")
        val fmp4 = segs.any { it.isInit }
        if (t.savedPath == null) {
            val name = t.fileName.substringBeforeLast('.') + if (fmp4) ".mp4" else ".ts"
            val uri = d.createMediaItem(name, if (fmp4) "video/mp4" else "video/mp2t", pending = true)
            t.savedPath = uri.toString()
            t.fileName = d.queryName(uri) ?: name
        }
        // Resume point: "hls:<next segment index>:<byte offset>".
        var index = 0
        var offset = 0L
        t.segState?.takeIf { it.startsWith("hls:") }?.split(':')?.let { p ->
            index = p.getOrNull(1)?.toIntOrNull() ?: 0
            offset = p.getOrNull(2)?.toLongOrNull() ?: 0
        }
        val keys = HashMap<String, ByteArray>()
        d.openSink(t.savedPath!!.toUri()).use { sink ->
            sink.truncate(offset)
            t.downloadedBytes = offset
            while (index < segs.size) {
                currentCoroutineContext().ensureActive()
                val s = segs[index]
                var bytes = fetchBytes(d, t, s.url, s.range, cookies, 512L * 1024 * 1024)
                s.key?.let { k ->
                    val key = keys.getOrPut(k.url) { fetchBytes(d, t, k.url, null, cookies, 64).also { if (it.size != 16) throw IOException("Bad HLS key") } }
                    val iv = k.iv ?: ByteArray(16).also { b -> var v = s.seq; for (i in 15 downTo 8) { b[i] = (v and 0xff).toByte(); v = v shr 8 } }
                    val c = Cipher.getInstance("AES/CBC/PKCS5Padding")
                    c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
                    bytes = c.doFinal(bytes)
                }
                sink.write(offset, bytes, bytes.size)
                offset += bytes.size
                t.downloadedBytes = offset
                index++
                t.segmentMap = "[HLS $index/${segs.size}]"
                t.segState = "hls:$index:$offset"
            }
        }
        t.totalBytes = offset
        d.publish(t.savedPath!!.toUri())
    }

    suspend fun dash(d: Downloads, t: DlTask, cookies: CookieManager) =
        downloadAndMux(d, t, t.url, t.audioUrl ?: throw IOException("No audio stream"), cookies, null)

    /**
     * TubeMate style YouTube job. The task URL is a spec URL (`watch?v=ID#shunno-yt=137+140`); media
     * URLs expire after a few hours, so they are resolved again every time the job starts or resumes.
     */
    suspend fun youtube(d: Downloads, t: DlTask, cookies: CookieManager) {
        val (id, itags) = YouTube.parseSpec(t.url) ?: throw IOException("Not a YouTube download")
        t.segmentMap = "[Resolving]"
        val player = YouTubeResolver.resolve(id, null, fresh = true)
        val formats = itags.map { tag -> player.formats.firstOrNull { it.itag == tag } ?: throw IOException("YouTube no longer offers this quality. Pick another one.") }
        if (formats.size == 1) {
            val f = formats[0]
            if (t.savedPath == null) {
                val ext = when (f.mime) { "audio/mp4" -> "m4a"; "audio/webm", "video/webm" -> "webm"; else -> "mp4" }
                t.fileName = t.fileName.substringBeforeLast('.') + "." + ext
                t.category = DlTask.category(t.fileName)
                val uri = d.createMediaItem(t.fileName, f.mime, pending = true)
                t.savedPath = uri.toString()
                t.fileName = d.queryName(uri) ?: t.fileName
            }
            t.segmentMap = "[YouTube]"
            d.fetchToUri(t, f.url, t.savedPath!!.toUri(), cookies, YouTube.CLIENT.userAgent)
            d.publish(t.savedPath!!.toUri())
        } else {
            downloadAndMux(d, t, formats[0].url, formats[1].url, cookies, YouTube.CLIENT.userAgent)
        }
    }

    private suspend fun downloadAndMux(d: Downloads, t: DlTask, videoUrl: String, audioUrl: String, cookies: CookieManager, ua: String?) {
        val dir = File(appContext.cacheDir, "dash").apply { mkdirs() }
        val vFile = File(dir, "${t.id}-video")
        val aFile = File(dir, "${t.id}-audio")
        try {
            t.downloadedBytes = 0
            t.totalBytes = -1
            t.segmentMap = "[Video]"
            download(d, t, videoUrl, vFile, cookies, ua)
            t.segmentMap = "[Audio]"
            download(d, t, audioUrl, aFile, cookies, ua)
            t.status = "MUXING"
            t.segmentMap = "[Merging]"
            val webm = trackMime(vFile, "video/")?.let { it.contains("vp8") || it.contains("vp9") } == true
            val name = t.fileName.substringBeforeLast('.') + if (webm) ".webm" else ".mp4"
            if (t.savedPath == null) {
                val uri = d.createMediaItem(name, if (webm) "video/webm" else "video/mp4", pending = true)
                t.savedPath = uri.toString()
                t.fileName = d.queryName(uri) ?: name
            }
            val uri = t.savedPath!!.toUri()
            appContext.contentResolver.openFileDescriptor(uri, "rwt").use { pfd ->
                pfd ?: throw IOException("Cannot open the output file")
                mux(vFile, aFile, pfd.fileDescriptor, if (webm) MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM else MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            }
            t.totalBytes = vFile.length() + aFile.length()
            t.downloadedBytes = t.totalBytes
            d.publish(uri)
        } finally {
            vFile.delete()
            aFile.delete()
        }
    }

    private suspend fun download(d: Downloads, t: DlTask, url: String, file: File, cookies: CookieManager, ua: String?) {
        RandomAccessFile(file, "rw").use { raf ->
            raf.setLength(0)
            val sink = object : DownloadSink {
                override fun write(position: Long, buffer: ByteArray, length: Int) {
                    val bb = ByteBuffer.wrap(buffer, 0, length)
                    var p = position
                    while (bb.hasRemaining()) p += raf.channel.write(bb, p)
                }
                override fun truncate(size: Long) = raf.setLength(size)
            }
            d.fetchInto(t, url, cookies, sink, ua, accumulate = true) { n -> t.addBytes(n) }
        }
    }

    private fun trackMime(file: File, prefix: String): String? {
        val ex = MediaExtractor()
        return try {
            ex.setDataSource(file.path)
            (0 until ex.trackCount).map { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME) }.firstOrNull { it?.startsWith(prefix) == true }
        } catch (_: Exception) {
            null
        } finally {
            ex.release()
        }
    }

    /** Lossless merge: samples are copied as they are. */
    private fun mux(video: File, audio: File, out: java.io.FileDescriptor, format: Int) {
        val muxer = MediaMuxer(out, format)
        val sources = listOf(video to "video/", audio to "audio/").map { (f, p) ->
            val ex = MediaExtractor()
            ex.setDataSource(f.path)
            val track = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith(p) == true }
                ?: throw IOException("No ${p.trimEnd('/')} track found")
            ex.selectTrack(track)
            Triple(ex, muxer.addTrack(ex.getTrackFormat(track)), ex.getTrackFormat(track))
        }
        try {
            muxer.start()
            val buf = ByteBuffer.allocate(4 * 1024 * 1024)
            val info = MediaCodec.BufferInfo()
            // Interleaved by timestamp so players do not seek between the two ends of the file.
            val live = sources.toMutableList()
            while (live.isNotEmpty()) {
                val next = live.minBy { it.first.sampleTime }
                val (ex, idx, _) = next
                val size = ex.readSampleData(buf, 0)
                if (size < 0) { live.remove(next); continue }
                info.set(0, size, ex.sampleTime, if (ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                muxer.writeSampleData(idx, buf, info)
                ex.advance()
            }
            muxer.stop()
        } finally {
            sources.forEach { it.first.release() }
            runCatching { muxer.release() }
        }
    }

    private fun bestVariant(base: String, text: String): String? {
        var best: String? = null
        var bestBw = -1L
        val lines = text.lines()
        for ((i, l) in lines.withIndex()) {
            if (!l.startsWith("#EXT-X-STREAM-INF")) continue
            val bw = Regex("BANDWIDTH=(\\d+)").find(l)?.groupValues?.get(1)?.toLongOrNull() ?: 0
            val next = lines.drop(i + 1).firstOrNull { it.isNotBlank() && !it.startsWith("#") } ?: continue
            if (bw > bestBw) {
                bestBw = bw
                best = resolve(base, next.trim())
            }
        }
        return best
    }

    private fun parseMedia(base: String, text: String): List<Seg> {
        val out = ArrayList<Seg>()
        var key: Key? = null
        var seq = Regex("#EXT-X-MEDIA-SEQUENCE:(\\d+)").find(text)?.groupValues?.get(1)?.toLongOrNull() ?: 0
        var range: LongRange? = null
        var lastEnd = 0L
        for (raw in text.lines()) {
            val l = raw.trim()
            when {
                l.startsWith("#EXT-X-KEY:") -> {
                    val method = attr(l, "METHOD")
                    key = when (method) {
                        "NONE", null -> null
                        "AES-128" -> Key(resolve(base, attr(l, "URI") ?: throw IOException("HLS key without URI")), attr(l, "IV")?.let(::hex))
                        else -> throw IOException("This stream is protected ($method) and cannot be saved")
                    }
                }
                l.startsWith("#EXT-X-MAP:") -> {
                    val r = attr(l, "BYTERANGE")?.let { parseRange(it, 0) }
                    out.add(Seg(resolve(base, attr(l, "URI") ?: continue), r, null, -1, true))
                }
                l.startsWith("#EXT-X-BYTERANGE:") -> range = parseRange(l.substringAfter(':'), lastEnd)
                l.isEmpty() || l.startsWith("#") -> Unit
                else -> {
                    out.add(Seg(resolve(base, l), range, key, seq, false))
                    range?.let { lastEnd = it.last + 1 }
                    range = null
                    seq++
                }
            }
        }
        if (out.size > 20000) throw IOException("Playlist too long")
        return out
    }

    private fun parseRange(spec: String, defaultStart: Long): LongRange? {
        val len = spec.substringBefore('@').trim().toLongOrNull() ?: return null
        val start = spec.substringAfter('@', "").trim().toLongOrNull() ?: defaultStart
        return start until start + len
    }

    private fun attr(line: String, name: String): String? =
        Regex("$name=(\"([^\"]*)\"|[^,]*)").find(line)?.let { m -> m.groupValues[2].ifEmpty { m.groupValues[1] } }?.ifEmpty { null }

    private fun hex(s: String): ByteArray? {
        val h = s.removePrefix("0x").removePrefix("0X")
        if (h.length != 32) return null
        return ByteArray(16) { h.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }

    private fun resolve(base: String, ref: String): String {
        val r = URI(base).resolve(ref.trim()).toString()
        if (!Hosts.isHttpUrl(r)) throw IOException("Unsupported address in playlist")
        return r
    }

    private fun fetchText(d: Downloads, t: DlTask, url: String, cookies: CookieManager): String =
        String(fetchBytes(d, t, url, null, cookies, MAX_PLAYLIST.toLong())).also {
            if (!it.trimStart().startsWith("#EXTM3U")) throw IOException("Not an HLS playlist")
        }

    private fun fetchBytes(d: Downloads, t: DlTask, url: String, range: LongRange?, cookies: CookieManager, max: Long): ByteArray {
        var attempt = 0
        while (true) {
            try {
                val c = URL(url).openConnection() as HttpURLConnection
                c.connectTimeout = 20_000
                c.readTimeout = 30_000
                d.userAgent?.let { c.setRequestProperty("User-Agent", it) }
                t.referer?.let { c.setRequestProperty("Referer", it) }
                cookies.getCookie(url)?.let { c.setRequestProperty("Cookie", it) }
                range?.let { c.setRequestProperty("Range", "bytes=${it.first}-${it.last}") }
                try {
                    val code = c.responseCode
                    if (code !in 200..299) throw IOException("Server answered $code")
                    val out = java.io.ByteArrayOutputStream()
                    c.inputStream.use { input ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            if (out.size() > max) throw IOException("Response too large")
                        }
                    }
                    return out.toByteArray()
                } finally {
                    c.disconnect()
                }
            } catch (e: IOException) {
                if (++attempt > 3) throw e
                Thread.sleep(1000L shl attempt)
            }
        }
    }
}

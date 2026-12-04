package io.github.asanaim.shunno.host

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.webkit.CookieManager
import io.github.asanaim.shunno.core.Hosts
import io.github.asanaim.shunno.core.download.DownloadSink
import io.github.asanaim.shunno.core.download.FileNames
import io.github.asanaim.shunno.core.youtube.YouTube
import io.github.asanaim.shunno.core.media.Hls
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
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
    /** A single HLS segment over this is refused (Windows v2.48.0); up to [HLS_PARALLEL] are held at once. */
    private const val MAX_SEGMENT = 256L * 1024 * 1024
    const val DEFAULT_YT_NAME = "YouTube video.mp4"

    lateinit var appContext: Context


    /**
     * HLS, IDM style: segments fetched [HLS_PARALLEL] at a time and written in order to a private
     * part file (resumable at segment granularity), then remuxed losslessly to MP4. Separate audio
     * renditions (Vimeo and most modern sites) are downloaded too and merged. If the phone cannot
     * remux the codecs, the raw stream is saved instead (only possible when audio is not separate).
     */
    suspend fun hls(d: Downloads, t: DlTask, cookies: CookieManager, master: String? = null) {
        var videoUrl = master ?: t.finalUrl ?: t.url.substringBefore('#')
        var audioUrl = t.audioUrl
        var text = fetchText(d, t, videoUrl, cookies)
        if (Hls.isMaster(text)) {
            val master = Hls.parseMaster(videoUrl, text)
            val v = Hls.pick(master, Hls.preferredHeight(t.url)) ?: throw IOException("No playable stream in the playlist")
            videoUrl = v.uri
            audioUrl = master.audioFor(v)
            text = fetchText(d, t, videoUrl, cookies)
        }
        t.finalUrl = videoUrl
        t.audioUrl = audioUrl
        val vSegs = Hls.parseMedia(videoUrl, text)
        if (vSegs.isEmpty()) throw IOException("The playlist has no segments (a live stream cannot be saved)")
        val aSegs = audioUrl?.let { Hls.parseMedia(it, fetchText(d, t, it, cookies)) }
        val dir = File(appContext.filesDir, "hls").apply { mkdirs() }
        val vFile = File(dir, "${t.id}-v")
        val aFile = File(dir, "${t.id}-a")
        // Resume point: "hls2:<phase 0 video, 1 audio>:<next segment>:<byte offset>".
        var phase = 0
        var index = 0
        var offset = 0L
        t.segState?.takeIf { it.startsWith("hls2:") }?.split(':')?.let { p ->
            phase = p.getOrNull(1)?.toIntOrNull() ?: 0
            index = p.getOrNull(2)?.toIntOrNull() ?: 0
            offset = p.getOrNull(3)?.toLongOrNull() ?: 0
        }
        if ((phase == 0 && vFile.length() < offset) || (phase == 1 && (aFile.length() < offset || !vFile.exists()))) { phase = 0; index = 0; offset = 0 }
        if (phase == 0) {
            fetchSegments(d, t, vSegs, index, offset, vFile, cookies, 0, if (aSegs != null) "Video" else "HLS", 0)
            index = 0
            offset = 0
        }
        if (aSegs != null) fetchSegments(d, t, aSegs, index, offset, aFile, cookies, 1, "Audio", vFile.length())
        t.status = "MUXING"
        t.segmentMap = "[Merging]"
        val base = t.fileName.substringBeforeLast('.')
        val inputs = listOfNotNull(vFile, aFile.takeIf { aSegs != null })
        try {
            if (t.savedPath == null) {
                val uri = d.createMediaItem("$base.mp4", "video/mp4", pending = true)
                t.savedPath = uri.toString()
                t.fileName = d.queryName(uri) ?: "$base.mp4"
            }
            val uri = t.savedPath!!.toUri()
            try {
                appContext.contentResolver.openFileDescriptor(uri, "rwt").use { pfd ->
                    remux(inputs, (pfd ?: throw IOException("Cannot open the output file")).fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                }
            } catch (e: Exception) {
                if (aSegs != null) throw IOException("Could not merge this stream's video and audio on this phone (${e.message})")
                Diag.log("hls", "remux failed, saving raw stream: ${e.javaClass.simpleName}: ${e.message}", t.fromPrivate)
                // Raw stream: .ts, or .mp4 when the segments are fMP4.
                val fmp4 = vSegs.any { it.isInit }
                appContext.contentResolver.delete(uri, null, null)
                val name = "$base." + if (fmp4) "mp4" else "ts"
                val raw = d.createMediaItem(name, if (fmp4) "video/mp4" else "video/mp2t", pending = true)
                t.savedPath = raw.toString()
                t.fileName = d.queryName(raw) ?: name
                appContext.contentResolver.openOutputStream(raw, "wt")!!.use { out -> vFile.inputStream().use { it.copyTo(out, 1 shl 20) } }
            }
            t.totalBytes = inputs.sumOf { it.length() }
            t.downloadedBytes = t.totalBytes
            t.category = DlTask.category(t.fileName)
            d.publish(t.savedPath!!.toUri())
        } finally {
            cleanup(t.id)
        }
    }

    /** Part files of a task (called on completion and when the task is deleted). */
    fun cleanup(id: Long) {
        File(appContext.filesDir, "hls").listFiles { f -> f.name.startsWith("$id-") }?.forEach { it.delete() }
        File(appContext.cacheDir, "dash").listFiles { f -> f.name.startsWith("$id-") }?.forEach { it.delete() }
    }

    private const val HLS_PARALLEL = 6

    private suspend fun fetchSegments(
        d: Downloads, t: DlTask, segs: List<Hls.Segment>, startIndex: Int, startOffset: Long, file: File,
        cookies: CookieManager, phase: Int, label: String, before: Long,
    ) = coroutineScope {
        val keys = java.util.concurrent.ConcurrentHashMap<String, ByteArray>()
        RandomAccessFile(file, "rw").use { raf ->
            raf.setLength(startOffset)
            var offset = startOffset
            var index = startIndex
            var next = startIndex
            t.downloadedBytes = before + offset
            val window = ArrayDeque<Deferred<ByteArray>>()
            fun launchNext() {
                val s = segs[next++]
                window.addLast(async(Dispatchers.IO) {
                    var bytes = fetchBytes(d, t, s.url, s.range, cookies, MAX_SEGMENT)
                    s.key?.let { k ->
                        val key = keys.getOrPut(k.url) { fetchBytes(d, t, k.url, null, cookies, 64).also { if (it.size != 16) throw IOException("Bad HLS key") } }
                        val iv = k.iv ?: ByteArray(16).also { b -> var v = s.seq; for (i in 15 downTo 8) { b[i] = (v and 0xff).toByte(); v = v shr 8 } }
                        val c = Cipher.getInstance("AES/CBC/PKCS5Padding")
                        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
                        bytes = c.doFinal(bytes)
                    }
                    bytes
                })
            }
            while (next < segs.size && window.size < HLS_PARALLEL) launchNext()
            while (window.isNotEmpty()) {
                currentCoroutineContext().ensureActive()
                val bytes = window.removeFirst().await()
                val bb = ByteBuffer.wrap(bytes)
                var p = offset
                while (bb.hasRemaining()) p += raf.channel.write(bb, p)
                offset += bytes.size
                index++
                t.downloadedBytes = before + offset
                t.segmentMap = "[$label $index/${segs.size}]"
                t.segState = "hls2:$phase:$index:$offset"
                if (next < segs.size) launchNext()
            }
        }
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
        try {
            youtubeWith(d, t, cookies, id, itags, YouTubeResolver.forDownload(id, forceFresh = false, incognito = t.fromPrivate))
        } catch (e: io.github.asanaim.shunno.core.download.HttpStatusException) {
            if (e.code != 403) throw e
            Diag.log("youtube", "$id: media URL refused (403), asking YouTube again", t.fromPrivate)
            t.segState = null
            youtubeWith(d, t, cookies, id, itags, YouTubeResolver.forDownload(id, forceFresh = true, incognito = t.fromPrivate))
        }
    }

    private suspend fun youtubeWith(d: Downloads, t: DlTask, cookies: CookieManager, id: String, spec: List<Int>, player: YouTube.Player) {
        // "0": best quality on offer now (a page address sent to the downloader).
        val best = if (spec == listOf(0)) YouTube.best(YouTube.options(player)) ?: throw IOException("YouTube offered no downloadable formats for this video.") else null
        val itags = best?.itags ?: spec
        // Downloads started without a name (stream list, link menu) take the video's title.
        if (t.savedPath == null && t.fileName == DEFAULT_YT_NAME) {
            val o = best ?: YouTube.options(player).firstOrNull { it.itags == itags }
            t.fileName = FileNames.sanitize(if (o != null) YouTube.fileName(player.title, o) else "${player.title}.mp4")
        }
        if (itags == listOf(YouTube.HLS_ITAG)) {
            hls(d, t, cookies, master = player.hlsManifestUrl ?: throw IOException("YouTube no longer offers the HLS stream for this video."))
            return
        }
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
            d.fetchToUri(t, f.url, t.savedPath!!.toUri(), cookies, player.client.userAgent)
            d.publish(t.savedPath!!.toUri())
        } else {
            downloadAndMux(d, t, formats[0].url, formats[1].url, cookies, player.client.userAgent)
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
                remux(listOf(vFile, aFile), pfd.fileDescriptor, if (webm) MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM else MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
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

    /**
     * Lossless merge: samples are copied as they are. The first video track and the first audio track
     * found across [inputs] are used (one input may hold both, as HLS transport streams do).
     */
    private fun remux(inputs: List<File>, out: java.io.FileDescriptor, format: Int) {
        val extractors = ArrayList<MediaExtractor>()
        val muxer = MediaMuxer(out, format)
        try {
            val sources = ArrayList<Pair<MediaExtractor, Int>>()
            for (prefix in listOf("video/", "audio/")) {
                // Audio from the separate audio input when there is one.
                for (f in if (prefix == "audio/") inputs.asReversed() else inputs) {
                    val ex = MediaExtractor()
                    ex.setDataSource(f.path)
                    val track = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith(prefix) == true }
                    if (track == null) { ex.release(); continue }
                    extractors += ex
                    ex.selectTrack(track)
                    sources += ex to muxer.addTrack(ex.getTrackFormat(track))
                    break
                }
            }
            if (sources.isEmpty()) throw IOException("No video or audio track found")
            if (inputs.size > 1 && sources.size < 2) throw IOException("Video or audio track missing")
            muxer.start()
            val buf = ByteBuffer.allocate(8 * 1024 * 1024)
            val info = MediaCodec.BufferInfo()
            // Interleaved by timestamp so players do not seek between the two ends of the file.
            val live = sources.toMutableList()
            while (live.isNotEmpty()) {
                val next = live.minBy { it.first.sampleTime }
                val (ex, idx) = next
                val size = ex.readSampleData(buf, 0)
                if (size < 0) { live.remove(next); continue }
                info.set(0, size, ex.sampleTime, if (ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                muxer.writeSampleData(idx, buf, info)
                ex.advance()
            }
            muxer.stop()
        } finally {
            extractors.forEach { it.release() }
            runCatching { muxer.release() }
        }
    }

    private suspend fun fetchText(d: Downloads, t: DlTask, url: String, cookies: CookieManager): String =
        String(fetchBytes(d, t, url, null, cookies, MAX_PLAYLIST.toLong())).also {
            if (!it.trimStart().removePrefix("\uFEFF").startsWith("#EXTM3U")) throw IOException(
                if (it.trimStart().startsWith("<")) "The playlist link answered with a web page (expired or needs the site's sign-in)" else "Not an HLS playlist",
            )
        }

    /**
     * One playlist, key or segment. Every address, including each redirect, must pass
     * [Hosts.mayConnect]: a public playlist cannot point the fetch at the local network (variant,
     * audio rendition, key or segment URLs). Retries wait with [delay], so cancelling the task stops
     * them, and the open connection is closed when the coroutine is cancelled.
     */
    private suspend fun fetchBytes(d: Downloads, t: DlTask, url: String, range: LongRange?, cookies: CookieManager, max: Long): ByteArray {
        val local = Hosts.localStartHost(t.url)
        var attempt = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            try {
                return fetchOnce(d, t, url, range, cookies, max, local)
            } catch (e: IOException) {
                if (e is BlockedException || ++attempt > 3) throw e
                delay(1000L shl attempt)
            }
        }
    }

    private class BlockedException : IOException("A playlist address leads to the local network; not fetched")

    private suspend fun fetchOnce(d: Downloads, t: DlTask, start: String, range: LongRange?, cookies: CookieManager, max: Long, local: String?): ByteArray {
        var url = start
        repeat(6) {
            if (!Hosts.mayConnect(url, local)) throw BlockedException()
            val c = URL(url).openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = 20_000
            c.readTimeout = 30_000
            d.userAgent?.let { c.setRequestProperty("User-Agent", it) }
            // As DownloadEngine: the full referrer on the start host, its origin elsewhere, none to http.
            t.referer?.let { r -> io.github.asanaim.shunno.core.download.DownloadEngine.refererFor(r, start, url)?.let { c.setRequestProperty("Referer", it) } }
            cookies.getCookie(url)?.let { c.setRequestProperty("Cookie", it) }
            range?.let { c.setRequestProperty("Range", "bytes=${it.first}-${it.last}") }
            val job = currentCoroutineContext()[kotlinx.coroutines.Job]
            val onCancel = job?.invokeOnCompletion { if (it != null) c.disconnect() }
            try {
                val code = c.responseCode
                if (code in 300..399) {
                    val loc = c.getHeaderField("Location") ?: throw IOException("Redirect without an address")
                    url = java.net.URI(url).resolve(loc.trim()).toString()
                    return@repeat
                }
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
                onCancel?.dispose()
                c.disconnect()
            }
        }
        throw IOException("Too many redirects")
    }
}

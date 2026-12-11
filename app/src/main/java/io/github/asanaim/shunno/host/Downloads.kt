package io.github.asanaim.shunno.host

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.webkit.CookieManager
import android.webkit.MimeTypeMap
import io.github.asanaim.shunno.core.Hosts
import io.github.asanaim.shunno.core.download.DownloadEngine
import io.github.asanaim.shunno.core.download.DownloadRequest
import io.github.asanaim.shunno.core.download.DownloadSink
import io.github.asanaim.shunno.core.download.FileNames
import io.github.asanaim.shunno.core.download.HttpStatusException
import io.github.asanaim.shunno.core.download.ProbeResult
import io.github.asanaim.shunno.core.download.Segment
import io.github.asanaim.shunno.core.download.SegmentPlanner
import io.github.asanaim.shunno.core.download.ServerChangedException
import io.github.asanaim.shunno.core.youtube.YouTube
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.security.MessageDigest

/** Parallel connections per googlevideo.com file (not measured; kept below the 16 used elsewhere to limit throttling). */
private const val YT_CONNECTIONS = 8

/** Windows `DownloadTask`, with Android storage fields kept out of the UI JSON. */
class DlTask(
    val id: Long,
    var url: String,
    var fileName: String,
    var kind: String = KIND_HTTP,
    var audioUrl: String? = null,
) {
    @Volatile var totalBytes = -1L
    private val counter = java.util.concurrent.atomic.AtomicLong()
    var downloadedBytes: Long
        get() = counter.get()
        set(v) = counter.set(v)
    fun addBytes(n: Long) = counter.addAndGet(n)
    @Volatile var status = "QUEUED"
    @Volatile var speedBps = 0L
    var threads = 16
    var category = "Documents"
    var supportsRanges = false
    var referer: String? = null
    var savedPath: String? = null
    var errorMessage: String? = null
    @Volatile var segmentMap = ""
    var scheduledStartEpoch: Long? = null
    var sha256: String? = null
    // Android only
    var finalUrl: String? = null
    var mime: String? = null
    var etag: String? = null
    var lastModified: String? = null
    var segState: String? = null
    var fromPrivate = false
    /** Started from a media row or a pasted link: a web page answer is an error, not the file. */
    var expectFile = false
    var createdAt = System.currentTimeMillis() / 1000

    fun uiJson(): JSONObject = JSONObject()
        .put("id", id).put("url", url).put("file_name", fileName).put("total_bytes", totalBytes)
        .put("downloaded_bytes", downloadedBytes).put("status", status).put("speed_bps", speedBps)
        .put("threads", threads).put("category", category).put("supports_ranges", supportsRanges)
        .put("referer", referer ?: JSONObject.NULL).put("cookie", JSONObject.NULL)
        .put("saved_path", savedPath ?: JSONObject.NULL).put("error_message", errorMessage ?: JSONObject.NULL)
        .put("segment_map", segmentMap).put("scheduled_start_epoch", scheduledStartEpoch ?: JSONObject.NULL)
        .put("kind", kind).put("audio_url", audioUrl ?: JSONObject.NULL).put("sha256", sha256 ?: JSONObject.NULL)

    /** Saved queue entry. Cookies are never written (Windows v2.36 sealed them; Android keeps none). */
    fun persistJson(): JSONObject = uiJson().put("final_url", finalUrl ?: JSONObject.NULL).put("mime", mime ?: JSONObject.NULL)
        .put("etag", etag ?: JSONObject.NULL).put("last_modified", lastModified ?: JSONObject.NULL)
        .put("seg_state", segState ?: JSONObject.NULL).put("private", fromPrivate).put("expect_file", expectFile).put("created_at", createdAt)

    companion object {
        const val KIND_HTTP = ""
        const val KIND_HLS = "HLS"
        const val KIND_DASH = "DASH"
        const val KIND_YTDLP = "YTDLP"
        const val KIND_YT = "YT"

        fun from(o: JSONObject): DlTask {
            fun s(k: String) = if (o.isNull(k)) null else o.optString(k)
            return DlTask(o.getLong("id"), o.getString("url"), o.getString("file_name"), o.optString("kind"), s("audio_url")).apply {
                totalBytes = o.optLong("total_bytes", -1)
                downloadedBytes = o.optLong("downloaded_bytes")
                status = o.optString("status", "PAUSED")
                threads = o.optInt("threads", 16)
                category = o.optString("category", "Documents")
                supportsRanges = o.optBoolean("supports_ranges")
                referer = s("referer")
                savedPath = s("saved_path")
                errorMessage = s("error_message")
                segmentMap = o.optString("segment_map")
                scheduledStartEpoch = if (o.isNull("scheduled_start_epoch")) null else o.optLong("scheduled_start_epoch")
                sha256 = s("sha256")
                finalUrl = s("final_url")
                mime = s("mime")
                etag = s("etag")
                lastModified = s("last_modified")
                segState = s("seg_state")
                fromPrivate = o.optBoolean("private")
                expectFile = o.optBoolean("expect_file")
                createdAt = o.optLong("created_at", createdAt)
            }
        }

        /** Windows `detect_download_category`. */
        fun category(fileName: String): String = when (fileName.substringAfterLast('.', "").lowercase()) {
            "mp4", "mkv", "webm", "mov", "avi", "ts", "m3u8", "m4s", "mpd" -> "Videos"
            "flac", "alac", "wav", "aiff", "aif", "ape", "wv" -> "Lossless Audio"
            "mp3", "m4a", "aac", "ogg", "oga", "opus", "wma" -> "Audio"
            "zip", "rar", "7z", "tar", "gz", "iso" -> "Archives"
            "exe", "msi", "apk", "xapk", "apks" -> "Programs"
            else -> "Documents"
        }

        /** Windows `expand_wildcard_range`: `file[01-12].jpg` → 12 URLs (at most 101). */
        fun expandWildcard(line: String): List<String>? {
            val open = line.indexOf('[')
            if (open < 0) return null
            val close = line.indexOf(']', open + 1)
            if (close < 0) return null
            val inner = line.substring(open + 1, close)
            val dash = inner.indexOf('-')
            if (dash <= 0 || dash == inner.length - 1) return null
            val a = inner.substring(0, dash)
            val b = inner.substring(dash + 1)
            if (!a.all { it.isDigit() } || !b.all { it.isDigit() } || a.length > 9 || b.length > 9) return null
            val start = a.toLong()
            val end = minOf(b.toLong(), start + 100)
            val token = line.substring(open, close + 1)
            return (start..end).map { line.replace(token, it.toString().padStart(a.length, '0')) }
        }
    }
}

/**
 * The Windows download engine semantics on Android: queue with a concurrency limit, schedules,
 * a global speed limit, multi connection HTTP, HLS and DASH (merged with MediaMuxer, no FFmpeg),
 * duplicate checks, and a saved queue without cookies. Files go to Download (or the folder chosen inside it) via MediaStore.
 */
class Downloads(private val context: Context, private val store: Store, private val scope: CoroutineScope, private val onChange: () -> Unit) {
    private val lock = Any()
    private val tasks = ArrayList<DlTask>()
    private val jobs = HashMap<Long, Job>()
    private val cookieSources = HashMap<Long, CookieManager>()
    private val engine = DownloadEngine()
    private val limiter = RateLimiter()
    private var nextId = 1L
    @Volatile var duplicateAlert: DlTask? = null
    var queueFinished: (() -> Unit)? = null
    var privateCookies: () -> CookieManager? = { null }

    init {
        store.read("downloads_queue.json")?.let { txt ->
            runCatching {
                val a = JSONArray(txt)
                for (i in 0 until a.length()) {
                    val t = DlTask.from(a.getJSONObject(i))
                    if (t.status == "DOWNLOADING" || t.status == "MUXING") t.status = "PAUSED"
                    t.speedBps = 0
                    tasks.add(t)
                }
            }
        }
        if (store.global.autoCleanCompleted) tasks.removeAll { it.status == "COMPLETED" }
        nextId = (tasks.maxOfOrNull { it.id } ?: 0) + 1
        scope.launch(Dispatchers.Default) { ticker() }
    }

    fun uiJson(): JSONArray = synchronized(lock) { JSONArray().apply { tasks.forEach { put(it.uiJson()) } } }
    fun hasActive(): Boolean = synchronized(lock) { tasks.any { it.status == "DOWNLOADING" || it.status == "MUXING" || it.status == "QUEUED" } }
    fun runningCount(): Int = synchronized(lock) { tasks.count { it.status == "DOWNLOADING" || it.status == "MUXING" } }

    /**
     * Writes the queue on one background thread (UI, ticker and download threads all ask for it).
     * Requests made while a write is pending share it, and the writer takes the list as it is then,
     * so the file never goes back to an older state and the UI thread never waits for the disk.
     */
    private fun save() {
        if (savePending.compareAndSet(false, true)) saver.execute {
            savePending.set(false)
            // Downloads from private tabs stay in the list for this session only: their address, file name
            // and referrer are never written to disk (the saved file itself is kept, as in other browsers).
            val text = synchronized(lock) { JSONArray().apply { tasks.filter { !it.fromPrivate }.forEach { put(it.persistJson()) } }.toString() }
            store.write("downloads_queue.json", text)
        }
    }

    private val savePending = java.util.concurrent.atomic.AtomicBoolean(false)
    private val saver = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "shunno-dl-save").apply { isDaemon = true } }

    fun setSpeedLimit(bps: Long) = limiter.setLimit(bps)

    /**
     * Windows `dispatch_download_with_httponly_cookies` + `enqueue`. [dupMode] is CHECK, RENAME or
     * OVERWRITE. Cookies come from [cookies] at request time and are never stored.
     */
    fun enqueue(
        rawUrl: String,
        threads: Int,
        referer: String?,
        cookies: CookieManager,
        dupMode: String,
        delaySecs: Long?,
        fromPrivate: Boolean,
        suggestedName: String? = null,
        mime: String? = null,
        expectFile: Boolean = false,
    ) {
        var url = rawUrl.trim()
        var kind = DlTask.KIND_HTTP
        for (p in listOf("ytdlp:", "ytdlp-audio:", "ytdlp-flac:")) {
            if (url.startsWith(p)) {
                url = url.removePrefix(p)
                kind = DlTask.KIND_YTDLP
            }
        }
        if (!Hosts.isHttpUrl(url)) return
        // A YouTube page address (from a link menu or the paste box) is the video, never the page's
        // HTML: it becomes a YouTube download of the best quality ("0").
        if (kind == DlTask.KIND_HTTP && YouTube.parseSpec(url) == null) YouTube.videoId(url)?.let { url = YouTube.specUrl(it, "0") }
        if (kind == DlTask.KIND_HTTP && YouTube.parseSpec(url) != null) kind = DlTask.KIND_YT
        synchronized(lock) {
            val existing = tasks.firstOrNull { it.url == url && it.status != "FAILED" }
            if (dupMode == "CHECK" && existing != null) {
                duplicateAlert = existing
                onChange()
                return
            }
            if (dupMode == "OVERWRITE") {
                tasks.filter { it.url == url }.forEach { removeLocked(it, deleteFile = true) }
            }
            val path = url.substringBefore('?').substringBefore('#').lowercase()
            if (kind == DlTask.KIND_HTTP && (path.endsWith(".m3u8") || mime?.contains("mpegurl", ignoreCase = true) == true)) kind = DlTask.KIND_HLS
            val name = suggestedName?.let(FileNames::sanitize) ?: FileNames.resolve(url, null, mime) { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) }
                .let { if (kind == DlTask.KIND_HLS) it.replace(Regex("\\.m3u8$", RegexOption.IGNORE_CASE), ".ts") else it }
            val t = DlTask(nextId++, url, if (kind == DlTask.KIND_YT) suggestedName?.let(FileNames::sanitize) ?: MediaJobs.DEFAULT_YT_NAME else name, kind).apply {
                this.threads = threads.coerceIn(1, SegmentPlanner.MAX_CONNECTIONS)
                this.referer = referer
                this.mime = mime
                this.fromPrivate = fromPrivate
                this.expectFile = expectFile
                category = DlTask.category(name)
                if (delaySecs != null && delaySecs > 0) {
                    scheduledStartEpoch = System.currentTimeMillis() / 1000 + delaySecs
                    segmentMap = "[Scheduled]"
                }
                if (kind == DlTask.KIND_YTDLP) {
                    status = "FAILED"
                    errorMessage = "Downloading from a video page needs yt-dlp, which Android cannot run. Play the video and pick its stream in the Streams list."
                }
            }
            tasks.add(0, t)
            cookieSources[t.id] = cookies
        }
        save()
        pump()
        onChange()
    }

    /** MUX_DASH: separate video and audio streams merged into one file without re-encoding. */
    fun enqueueDash(videoUrl: String, audioUrl: String, title: String, referer: String?, cookies: CookieManager, fromPrivate: Boolean) {
        if (!Hosts.isHttpUrl(videoUrl) || !Hosts.isHttpUrl(audioUrl)) return
        synchronized(lock) {
            val base = FileNames.sanitize(title.ifBlank { "Shunno_Muxed_Video" }).take(100)
            val t = DlTask(nextId++, videoUrl, "$base.mp4", DlTask.KIND_DASH, audioUrl).apply {
                this.referer = referer
                this.fromPrivate = fromPrivate
                category = "Videos"
            }
            tasks.add(0, t)
            cookieSources[t.id] = cookies
        }
        save()
        pump()
        onChange()
    }

    fun pause(id: Long) {
        val job = synchronized(lock) { jobs[id] } ?: return
        job.cancel(CancellationException("paused"))
    }

    fun resumeOrRestart(id: Long, newUrl: String?) {
        synchronized(lock) {
            val t = tasks.firstOrNull { it.id == id } ?: return
            if (jobs.containsKey(id) && newUrl == null) return
            if (newUrl != null && Hosts.isHttpUrl(newUrl)) {
                jobs[id]?.cancel()
                t.url = newUrl.trim()
                t.finalUrl = null
            }
            if (t.status == "COMPLETED") return
            t.status = "QUEUED"
            t.errorMessage = null
            t.scheduledStartEpoch = null
            if (t.segmentMap == "[Scheduled]") t.segmentMap = ""
            if (!cookieSources.containsKey(id)) {
                // A private download never falls back to the normal profile's (signed in) cookies.
                val source = if (t.fromPrivate) privateCookies() else CookieManager.getInstance()
                if (source == null) {
                    // "FAILED" (the list knows it: Retry, the Failed filter, Clear finished); the
                    // list is still refreshed below.
                    t.status = "FAILED"
                    t.errorMessage = "The private tab's cookies are gone; start the download again from a private tab."
                } else {
                    cookieSources[id] = source
                }
            }
        }
        save()
        pump()
        onChange()
    }

    fun delete(id: Long) {
        synchronized(lock) { tasks.firstOrNull { it.id == id }?.let { removeLocked(it, deleteFile = false) } }
        save()
        onChange()
    }

    private fun removeLocked(t: DlTask, deleteFile: Boolean) {
        jobs.remove(t.id)?.cancel()
        tasks.remove(t)
        cookieSources.remove(t.id)
        if (t.status != "COMPLETED") scope.launch(Dispatchers.IO) { delay(1500); MediaJobs.cleanup(t.id) }
        if (deleteFile || t.status != "COMPLETED") {
            t.savedPath?.let { p -> scope.launch(Dispatchers.IO) { runCatching { context.contentResolver.delete(p.toUri(), null, null) } } }
        }
    }

    /** A row that failed before it could start (e.g. a video page that offers no downloadable file). */
    /** [fromPrivate]: from a private tab, so it is kept out of the queue file and the diagnostics. */
    fun addFailed(name: String, url: String, message: String, fromPrivate: Boolean = false) {
        synchronized(lock) {
            tasks.add(0, DlTask(nextId++, url, FileNames.sanitize(name), DlTask.KIND_HTTP).apply {
                status = "FAILED"
                errorMessage = message
                category = DlTask.category(fileName)
                this.fromPrivate = fromPrivate
            })
        }
        Diag.log("download", "$name: $message", fromPrivate)
        save()
        onChange()
    }

    /** Windows `clear_finished`: completed and failed entries leave the list (files stay). */
    fun clearFinished() {
        synchronized(lock) { tasks.removeAll { it.status == "COMPLETED" || it.status == "FAILED" } }
        save()
        onChange()
    }

    fun pauseAll() = synchronized(lock) { jobs.values.toList() }.forEach { it.cancel(CancellationException("paused")) }

    fun dismissDuplicate() {
        duplicateAlert = null
    }

    fun openIntent(path: String): Intent? {
        val t = synchronized(lock) { tasks.firstOrNull { it.status == "COMPLETED" && it.savedPath == path } } ?: return null
        val uri = path.toUri()
        return Intent(Intent.ACTION_VIEW).setDataAndType(uri, t.mime ?: context.contentResolver.getType(uri))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    fun isKnownPath(path: String) = synchronized(lock) { tasks.any { it.savedPath == path } }

    /** EXPORT_DL_CSV: the download list as CSV in the download folder. Returns the file URI. */
    fun exportCsv(): Uri? {
        fun q(s: String?) = "\"" + (s ?: "").replace("\"", "\"\"") + "\""
        val csv = StringBuilder("id,file_name,status,total_bytes,category,url,created\n")
        synchronized(lock) {
            tasks.forEach { csv.append("${it.id},${q(it.fileName)},${it.status},${it.totalBytes},${q(it.category)},${q(it.url)},${it.createdAt}\n") }
        }
        return try {
            val uri = createMediaItem("shunno-downloads.csv", "text/csv", pending = false)
            context.contentResolver.openOutputStream(uri)?.use { it.write(csv.toString().toByteArray()) }
            uri
        } catch (_: IOException) {
            null
        }
    }

    /** Saves bytes made by the browser itself (offline page, screenshot) as a completed entry. */
    fun saveGenerated(name: String, mime: String, bytes: ByteArray, collection: Uri = MediaStore.Downloads.EXTERNAL_CONTENT_URI): Uri? = try {
        val uri = createMediaItem(FileNames.sanitize(name), mime, pending = false, collection = collection)
        context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
        uri
    } catch (_: IOException) {
        null
    }

    // ------------------------------------------------------------------ scheduling

    fun pump() {
        val toStart = ArrayList<DlTask>()
        synchronized(lock) {
            val now = System.currentTimeMillis() / 1000
            var running = tasks.count { jobs.containsKey(it.id) }
            val max = store.global.maxConcurrentDownloads.coerceIn(1, 8)
            for (t in tasks.reversed()) {
                if (running >= max) break
                if (t.status != "QUEUED" || jobs.containsKey(t.id)) continue
                val at = t.scheduledStartEpoch
                if (at != null && at > now) continue
                t.scheduledStartEpoch = null
                if (t.segmentMap == "[Scheduled]") t.segmentMap = ""
                toStart.add(t)
                running++
            }
            for (t in toStart) {
                t.status = "DOWNLOADING"
                jobs[t.id] = scope.launch(Dispatchers.IO) { runTask(t) }
            }
        }
        if (toStart.isNotEmpty()) DownloadService.ensureRunning(context)
    }

    private suspend fun ticker() {
        var wasBusy = false
        val last = HashMap<Long, Long>()
        while (scope.isActive) {
            delay(500)
            val busy = synchronized(lock) {
                tasks.forEach { t ->
                    if (t.status == "DOWNLOADING") {
                        val prev = last[t.id] ?: t.downloadedBytes
                        t.speedBps = (t.downloadedBytes - prev).coerceAtLeast(0) * 2
                        last[t.id] = t.downloadedBytes
                    } else {
                        t.speedBps = 0
                        last.remove(t.id)
                    }
                }
                tasks.any { it.status == "DOWNLOADING" || it.status == "MUXING" || it.status == "QUEUED" }
            }
            if (busy) pump()
            if (busy || wasBusy) onChange()
            if (wasBusy && !busy) {
                save()
                queueFinished?.invoke()
            }
            wasBusy = busy
            autoArchiveTick()
        }
    }

    private var lastSaveTick = 0L
    private fun autoArchiveTick() {
        val now = System.currentTimeMillis()
        if (now - lastSaveTick > 2000) {
            lastSaveTick = now
            if (synchronized(lock) { jobs.isNotEmpty() }) save()
        }
    }

    // ------------------------------------------------------------------ transfer

    private suspend fun runTask(t: DlTask) {
        val cookies = synchronized(lock) { cookieSources[t.id] } ?: CookieManager.getInstance()
        try {
            when (t.kind) {
                DlTask.KIND_HLS -> MediaJobs.hls(this, t, cookies)
                DlTask.KIND_DASH -> MediaJobs.dash(this, t, cookies)
                DlTask.KIND_YT -> MediaJobs.youtube(this, t, cookies)
                else -> http(t, cookies)
            }
            t.status = "COMPLETED"
            t.errorMessage = null
            t.speedBps = 0
            t.segState = null
            t.segmentMap = ""
            DownloadNotifications.completed(context, t.id, t.fileName)
            t.savedPath?.let { p -> scope.launch(Dispatchers.IO) { t.sha256 = sha256(p.toUri()); save(); onChange() } }
        } catch (e: CancellationException) {
            if (t.status != "COMPLETED") t.status = "PAUSED"
            t.speedBps = 0
        } catch (e: Exception) {
            t.status = "FAILED"
            t.speedBps = 0
            t.errorMessage = when (e) {
                is HttpStatusException -> "Server answered ${e.code}"
                else -> e.message ?: e.javaClass.simpleName
            }
            Diag.log("download", "${t.kind.ifEmpty { "HTTP" }} ${Hosts.hostOf(t.url)} ${t.fileName}: ${t.errorMessage} (${e.javaClass.simpleName})", t.fromPrivate)
        } finally {
            synchronized(lock) { jobs.remove(t.id) }
            save()
            onChange()
            pump()
        }
    }

    fun request(t: DlTask, url: String, cookies: CookieManager, ua: String? = null) = DownloadRequest(
        url = url, userAgent = ua ?: userAgent, referer = t.referer, cookies = { u -> cookies.getCookie(u) },
        connections = if (Hosts.hostOf(url)?.endsWith("googlevideo.com") == true) minOf(t.threads, YT_CONNECTIONS) else t.threads,
        allowedLocalHost = Hosts.localStartHost(t.url),
    )

    @Volatile var userAgent: String? = null

    private suspend fun http(t: DlTask, cookies: CookieManager) {
        val req = request(t, t.url, cookies)
        val saved = t.segState?.let { Segment.decode(it) }
        var probe: ProbeResult
        var segments: List<Segment>?
        if (t.savedPath != null && t.supportsRanges && saved != null && t.totalBytes > 0) {
            probe = ProbeResult(t.finalUrl ?: t.url, t.totalBytes, true, t.etag, t.lastModified, t.mime, null)
            segments = saved
        } else {
            probe = engine.probe(req)
            rejectWebPage(probe, t.fileName, t.expectFile)
            val name = FileNames.resolve(probe.finalUrl, probe.contentDisposition, probe.contentType ?: t.mime) {
                MimeTypeMap.getSingleton().getExtensionFromMimeType(it)
            }.let { if (it == "download" || FileNames.extensionOf(it) == null) t.fileName else it }
            t.mime = (probe.contentType ?: t.mime)?.substringBefore(';')?.trim()
            if (t.savedPath == null) {
                val uri = createMediaItem(name, t.mime, pending = true)
                t.savedPath = uri.toString()
                t.fileName = queryName(uri) ?: name
                t.category = DlTask.category(t.fileName)
            }
            t.finalUrl = probe.finalUrl
            t.totalBytes = probe.totalBytes
            t.supportsRanges = probe.rangeSupported
            t.etag = probe.etag
            t.lastModified = probe.lastModified
            segments = if (probe.rangeSupported) SegmentPlanner.plan(probe.totalBytes, t.threads) else null
            t.downloadedBytes = 0
            save()
        }
        transfer(t, req, probe, segments)
        publish(t.savedPath!!.toUri())
    }

    private suspend fun transfer(t: DlTask, req: DownloadRequest, probe: ProbeResult, segments: List<Segment>?) {
        var segs = segments
        t.downloadedBytes = segs?.sumOf { it.done } ?: 0
        openSink(t.savedPath!!.toUri()).use { sink ->
            val progress: (Long) -> Unit = { n -> t.addBytes(n) }
            val bar = scope.launch(Dispatchers.Default) {
                while (isActive) {
                    segs?.let {
                        t.segmentMap = segmentBar(it)
                        t.segState = Segment.encode(it)
                    }
                    delay(500)
                }
            }
            try {
                try {
                    engine.download(req, probe, segs, limited(sink), progress)
                } catch (e: ServerChangedException) {
                    val fresh = engine.probe(req)
                    segs = if (fresh.rangeSupported) SegmentPlanner.plan(fresh.totalBytes, t.threads) else null
                    sink.truncate(0)
                    t.downloadedBytes = 0
                    t.totalBytes = fresh.totalBytes
                    t.etag = fresh.etag
                    t.lastModified = fresh.lastModified
                    t.supportsRanges = fresh.rangeSupported
                    engine.download(req, fresh, segs, limited(sink), progress)
                }
            } finally {
                bar.cancel()
                segs?.let {
                    t.segmentMap = segmentBar(it)
                    t.segState = Segment.encode(it)
                }
            }
        }
        if (t.totalBytes <= 0) t.totalBytes = t.downloadedBytes
        if (segs == null) t.segmentMap = "[1 connection]"
    }

    /** Downloads a URL fully into an existing sink (used by HLS and DASH jobs). */
    /** [accumulate]: the task spans several files (video then audio), so their sizes add up. */
    suspend fun fetchInto(t: DlTask, url: String, cookies: CookieManager, sink: DownloadSink, ua: String? = null, accumulate: Boolean = false, onBytes: (Long) -> Unit): Long {
        val req = request(t, url, cookies, ua)
        val probe = engine.probe(req)
        rejectWebPage(probe, t.fileName)
        val segs = if (probe.rangeSupported && probe.totalBytes > 4L * SegmentPlanner.MIN_SEGMENT_BYTES) SegmentPlanner.plan(probe.totalBytes, req.connections) else null
        if (probe.totalBytes > 0) t.totalBytes = if (accumulate) t.totalBytes.coerceAtLeast(0) + probe.totalBytes else probe.totalBytes
        var total = 0L
        engine.download(req, probe, segs, limited(sink)) { n -> total += n; onBytes(n) }
        return total
    }

    /** Segmented download straight into a MediaStore item (YouTube single file formats). */
    suspend fun fetchToUri(t: DlTask, url: String, uri: Uri, cookies: CookieManager, ua: String?) {
        openSink(uri).use { sink ->
            sink.truncate(0)
            t.downloadedBytes = 0
            fetchInto(t, url, cookies, sink, ua) { n -> t.addBytes(n) }
        }
    }

    /**
     * A link that names a media or file type but answers with an HTML page is an error page, a login
     * wall or an expired link. Saving it as `video.mp4` was the "downloads only HTML" defect.
     */
    private fun rejectWebPage(probe: ProbeResult, expectedName: String, expectFile: Boolean = false) {
        FileNames.webPageInsteadOf(probe.contentType, expectedName, probe.finalUrl, expectFile)?.let { ext ->
            throw IOException(
                if (ext.isEmpty()) "This link opens a web page, not a file. Open it and use the download button on the video, or Save Page from the menu."
                else "The server sent a web page instead of the .$ext file. The link may have expired or need a sign-in.",
            )
        }
    }

    /** Windows segment bar: █ done, ▓ over half, ▒ started, ░ waiting. */
    fun segmentBar(segs: List<Segment>): String = buildString {
        append('[')
        segs.forEach { s ->
            val r = if (s.length > 0) s.done.toDouble() / s.length else 1.0
            append(if (r >= 0.999) '█' else if (r >= 0.5) '▓' else if (r > 0.05) '▒' else '░')
        }
        append(']')
    }

    private fun limited(sink: DownloadSink): DownloadSink = object : DownloadSink {
        override fun write(position: Long, buffer: ByteArray, length: Int) {
            limiter.acquire(length)
            sink.write(position, buffer, length)
        }
        override fun truncate(size: Long) = sink.truncate(size)
    }

    // ------------------------------------------------------------------ storage

    fun createMediaItem(name: String, mime: String?, pending: Boolean, collection: Uri = MediaStore.Downloads.EXTERNAL_CONTENT_URI): Uri {
        val sub = store.global.customDownloadsDir?.let { FileNames.sanitize(it).replace('_', ' ').trim() }?.takeIf { it.isNotEmpty() }
        val base = if (collection == MediaStore.Downloads.EXTERNAL_CONTENT_URI) Environment.DIRECTORY_DOWNLOADS else Environment.DIRECTORY_PICTURES
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            if (!mime.isNullOrBlank()) put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, if (sub == null) base else "$base/$sub")
            if (pending) put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        return context.contentResolver.insert(collection, values) ?: throw IOException("Could not create the file in Downloads")
    }

    fun publish(uri: Uri) {
        context.contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
    }

    fun queryName(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }.getOrNull()

    fun openSink(uri: Uri): ChannelSink = ChannelSink(context.contentResolver.openFileDescriptor(uri, "rw") ?: throw IOException("Cannot open $uri"))

    private fun sha256(uri: Uri): String? = runCatching {
        val md = MessageDigest.getInstance("SHA-256")
        context.contentResolver.openInputStream(uri)?.use { input ->
            val buf = ByteArray(256 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        md.digest().joinToString("") { "%02x".format(it) }
    }.getOrNull()
}

/** Thread safe positional writes over a file descriptor. */
class ChannelSink(private val pfd: android.os.ParcelFileDescriptor) : DownloadSink, AutoCloseable {
    private val stream = FileOutputStream(pfd.fileDescriptor)
    val channel = stream.channel

    override fun write(position: Long, buffer: ByteArray, length: Int) {
        val bb = ByteBuffer.wrap(buffer, 0, length)
        var pos = position
        while (bb.hasRemaining()) pos += channel.write(bb, pos)
    }

    override fun truncate(size: Long) {
        channel.truncate(size)
    }

    override fun close() {
        runCatching { channel.force(false) }
        stream.close()
        pfd.close()
    }
}

/**
 * Global speed limit shared by every connection (Windows `speed_limit_bps`): a token bucket that
 * refills at the limit with at most one second of burst. 0 = off.
 */
class RateLimiter {
    @Volatile private var limit = 0L
    private var tokens = 0.0
    private var last = System.nanoTime()

    fun setLimit(bps: Long) = synchronized(this) {
        limit = bps.coerceAtLeast(0)
        tokens = limit.toDouble()
        last = System.nanoTime()
    }

    fun acquire(bytes: Int) {
        if (limit <= 0) return
        val sleepMs: Long
        synchronized(this) {
            val l = limit
            if (l <= 0) return
            val now = System.nanoTime()
            tokens = minOf(l.toDouble(), tokens + (now - last) * l / 1e9)
            last = now
            tokens -= bytes
            sleepMs = if (tokens < 0) (-tokens * 1000 / l).toLong() else 0
        }
        if (sleepMs > 0) Thread.sleep(minOf(sleepMs, 5000))
    }
}

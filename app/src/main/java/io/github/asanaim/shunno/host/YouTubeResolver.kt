package io.github.asanaim.shunno.host

import io.github.asanaim.shunno.core.youtube.YouTube
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Player requests for [YouTube]. Sent from the user's own device and connection, with the page's own
 * visitor id when one is known; never with the user's YouTube account cookies.
 * Results are cached per video for 30 minutes for the quality list; download jobs always ask again
 * because media URLs expire.
 */
object YouTubeResolver {
    @Volatile var base = "https://www.youtube.com"
    private const val CACHE_MS = 30 * 60 * 1000L
    private const val MAX_BODY = 4 * 1024 * 1024
    private val cache = HashMap<String, Pair<Long, YouTube.Player>>()
    @Volatile private var lastVisitor: String? = null

    /** Private tabs neither reuse nor leave behind the normal session's visitor id. */
    /** Sends the player request through the YouTube page (status, body), or null when not possible. */
    /** [auth]: with the user's own YouTube session (signed in), as YouTube's own pages send it. */
    fun interface PageTransport { fun post(path: String, body: String, headers: Map<String, String>, auth: Boolean): Pair<Int, String>? }

    /** Set by the app: solves the TV client's challenges. Null in JVM tests. */
    @Volatile var solver: ChallengeSolver? = null

    /** Tests only: skip VISIONOS to exercise the TV client path. */
    @Volatile var tvOnly = false

    /**
     * Client chain, first answer with formats wins: VISIONOS (through the page, then directly), then
     * TV_SAMSUNG (through the page with the user's YouTube session when signed in, then directly),
     * whose URLs are unscrambled by [solver]. yt-dlp 2026.11.23 uses the same two clients.
     */
    fun resolve(id: String, visitorData: String?, fresh: Boolean, incognito: Boolean = false, page: PageTransport? = null, pagePlayerUrl: String? = null): YouTube.Player {
        if (!fresh) synchronized(cache) { cache[id]?.takeIf { System.currentTimeMillis() - it.first < CACHE_MS }?.let { return it.second } }
        val first = if (tvOnly) IOException("VISIONOS skipped") else try {
            return resolveVisionos(id, visitorData, true, incognito, page)
        } catch (e: Exception) {
            e
        }
        if ((first as? YouTube.UnavailableException)?.message?.startsWith("Live") == true) throw first
        val s = solver ?: throw first
        return try {
            resolveTv(id, visitorData, incognito, page, s, pagePlayerUrl)
        } catch (e: Exception) {
            Diag.log("youtube", "$id tv: ${e.javaClass.simpleName}: ${e.message}")
            throw e as? YouTube.UnavailableException ?: first
        }
    }

    private fun resolveTv(id: String, visitorData: String?, incognito: Boolean, page: PageTransport?, s: ChallengeSolver, pagePlayerUrl: String?): YouTube.Player {
        val visitor = visitorData?.takeIf { it.isNotBlank() } ?: if (incognito) null else lastVisitor
        val c = YouTube.TV_SAMSUNG
        val playerId = s.currentPlayerId(pagePlayerUrl)
        val js = s.tvPlayer(playerId)
        val body = YouTube.playerBody(id, visitor, c, YouTube.signatureTimestamp(js))
        val headers = YouTube.playerHeaders(visitor, c)
        var p: YouTube.Player? = null
        page?.let { tp ->
            val r = runCatching { tp.post(YouTube.PLAYER_PATH, body, headers - "User-Agent" - "Origin", !incognito) }.getOrNull()
            val parsed = r?.takeIf { it.first == 200 }?.let { runCatching { YouTube.parsePlayer(it.second, c) }.getOrNull() }
            Diag.log("youtube", "$id tv page: ${r?.first ?: "no answer"} ${parsed?.status} ${parsed?.reason ?: ""} formats=${parsed?.formats?.size}")
            if (parsed?.status == "OK" && parsed.formats.isNotEmpty()) p = parsed
        }
        if (p == null) {
            val (code, text) = postDirect(body, headers)
            val parsed = if (code == 200) YouTube.parsePlayer(text, c) else null
            Diag.log("youtube", "$id tv direct: $code ${parsed?.status} ${parsed?.reason ?: ""} formats=${parsed?.formats?.size}")
            when {
                parsed == null -> throw IOException("YouTube answered $code")
                parsed.status == "LOGIN_REQUIRED" -> throw YouTube.UnavailableException(
                    "YouTube asks this connection to confirm it is not a bot. Sign in to YouTube in Shunno (open youtube.com, tap Sign in), then try again: " +
                        "Shunno then asks with your own YouTube session.",
                )
                parsed.status != "OK" -> throw YouTube.UnavailableException("YouTube says: ${parsed.reason ?: parsed.status}")
                parsed.live -> throw YouTube.UnavailableException("Live streams cannot be downloaded while they are live.")
            }
            p = parsed
        }
        val player = p!!
        val n = YouTube.nChallenges(player)
        val sig = YouTube.sigChallenges(player)
        val (nOut, sOut) = s.solve(js, n, sig)
        val solved = YouTube.applySolutions(player, nOut, sOut)
        Diag.log("youtube", "$id tv solved: player=$playerId n=${nOut.size}/${n.size} sig=${sOut.size}/${sig.size} formats=${solved.formats.size}/${player.formats.size}")
        if (solved.formats.isEmpty()) throw YouTube.UnavailableException("YouTube changed its player; this video's addresses could not be unscrambled. An app update is needed.")
        return finish(id, solved)
    }

    private fun postDirect(body: String, headers: Map<String, String>): Pair<Int, String> {
        val c = URL(base + YouTube.PLAYER_PATH).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.connectTimeout = 15_000
            c.readTimeout = 20_000
            c.doOutput = true
            c.instanceFollowRedirects = false
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            c.outputStream.use { it.write(body.toByteArray()) }
            val code = c.responseCode
            if (code != 200) return code to ""
            val bytes = c.inputStream.use { it.readBytes() }
            if (bytes.size > MAX_BODY) throw IOException("YouTube answer too large")
            return code to String(bytes, Charsets.UTF_8)
        } finally {
            c.disconnect()
        }
    }

    private fun resolveVisionos(id: String, visitorData: String?, fresh: Boolean, incognito: Boolean, page: PageTransport?): YouTube.Player {
        if (!incognito && !visitorData.isNullOrBlank()) lastVisitor = visitorData
        if (!fresh) synchronized(cache) { cache[id]?.takeIf { System.currentTimeMillis() - it.first < CACHE_MS }?.let { return it.second } }
        val visitor = visitorData?.takeIf { it.isNotBlank() } ?: if (incognito) null else lastVisitor
        val body = YouTube.playerBody(id, visitor)
        // 1. Through the page: Chromium's network stack, same origin as the video the user watches.
        page?.let { tp ->
            val r = runCatching { tp.post(YouTube.PLAYER_PATH, body, YouTube.playerHeaders(visitor) - "User-Agent" - "Origin", false) }.getOrNull()
            if (r != null && r.first == 200) {
                val p = runCatching { YouTube.parsePlayer(r.second) }.getOrNull()
                Diag.log("youtube", "$id page: ${p?.status} ${p?.reason ?: ""} formats=${p?.formats?.size} hls=${p?.hlsManifestUrl != null}")
                if (p != null && p.status == "OK" && (p.formats.isNotEmpty() || p.hlsManifestUrl != null)) return finish(id, p)
            } else {
                Diag.log("youtube", "$id page request: ${r?.first ?: "no answer"}")
            }
        }
        // 2. Directly.
        val c = URL(base + YouTube.PLAYER_PATH).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.connectTimeout = 15_000
            c.readTimeout = 20_000
            c.doOutput = true
            c.instanceFollowRedirects = false
            YouTube.playerHeaders(visitor).forEach { (k, v) -> c.setRequestProperty(k, v) }
            c.outputStream.use { it.write(body.toByteArray()) }
            if (c.responseCode != 200) {
                Diag.log("youtube", "$id direct: HTTP ${c.responseCode}")
                throw IOException("YouTube answered ${c.responseCode}")
            }
            val bytes = c.inputStream.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    if (out.size() > MAX_BODY) throw IOException("YouTube answer too large")
                }
                out.toByteArray()
            }
            val p = YouTube.parsePlayer(String(bytes, Charsets.UTF_8))
            Diag.log("youtube", "$id direct: ${p.status} ${p.reason ?: ""} formats=${p.formats.size} hls=${p.hlsManifestUrl != null}")
            when {
                p.status != "OK" -> throw YouTube.UnavailableException(
                    if (p.status == "LOGIN_REQUIRED") "YouTube asked to sign in for this video (${p.reason ?: "age or bot check"}). Downloads work only for videos YouTube serves without sign in."
                    else "YouTube says: ${p.reason ?: p.status.ifBlank { "unavailable" }}",
                )
                p.live -> throw YouTube.UnavailableException("Live streams cannot be downloaded while they are live.")
                p.formats.isEmpty() && p.hlsManifestUrl == null -> throw YouTube.UnavailableException("YouTube offered no downloadable formats for this video (it may use DRM or a new streaming protocol). An app update is needed.")
            }
            return finish(id, p)
        } finally {
            c.disconnect()
        }
    }

    /**
     * For a download job: the answer the page already obtained when it is recent (media URLs stay
     * valid for hours, and the page's request passed YouTube's checks), otherwise a new one; the
     * recent answer is also the fallback when a new request fails.
     */
    fun forDownload(id: String, forceFresh: Boolean): YouTube.Player {
        val cached = synchronized(cache) { cache[id] }
        val age = cached?.let { System.currentTimeMillis() - it.first } ?: Long.MAX_VALUE
        if (!forceFresh && cached != null && age < 2 * 60 * 60 * 1000L) return cached.second
        return try {
            resolve(id, null, fresh = true)
        } catch (e: Exception) {
            if (cached != null && age < 5 * 60 * 60 * 1000L && !forceFresh) cached.second else throw e
        }
    }

    private fun finish(id: String, p: YouTube.Player): YouTube.Player {
        synchronized(cache) {
            cache[id] = System.currentTimeMillis() to p
            while (cache.size > 32) cache.remove(cache.minBy { it.value.first }.key)
        }
        return p
    }
}

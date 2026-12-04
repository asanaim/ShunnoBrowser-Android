package io.github.asanaim.shunno.host

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import android.webkit.WebViewClient
import io.github.asanaim.shunno.core.youtube.YouTube
import org.json.JSONArray
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/**
 * YouTube's signature and `n` challenges, solved the way yt-dlp does: its EJS solver (assets/ejs,
 * Unlicense) runs YouTube's own TV player script. Android cannot run node or deno, but a WebView is
 * a full JavaScript engine: a hidden one on an empty page, with network loads blocked, runs it.
 * Player scripts (2.5 MB) are cached per player id in files/ytplayer.
 */
/** Solves YouTube's challenges with its player script (an Android WebView here, node in JVM tests). */
interface ChallengeSolver {
    fun currentPlayerId(fromPage: String?): String
    fun tvPlayer(id: String): String
    /** The page's own player script (ytcfg PLAYER_JS_URL path, already checked with YouTube.pagePlayerPath). */
    fun pagePlayer(path: String): String
    fun solve(playerJs: String, n: List<String>, sig: List<String>): Pair<Map<String, String>, Map<String, String>>
}

@SuppressLint("SetJavaScriptEnabled")
class JsSolver(private val context: Context) : ChallengeSolver {
    private val main = Handler(Looper.getMainLooper())
    private var view: WebView? = null
    private var ready: CompletableFuture<Boolean>? = null
    @Volatile private var playerId: Pair<Long, String>? = null
    /** Calls waiting for an answer; failed at once when the solver's renderer dies (not after 60 s). */
    private val inflight = HashSet<CompletableFuture<String?>>()

    /** Background thread only. Returns (n solutions, sig solutions). */
    override fun solve(playerJs: String, n: List<String>, sig: List<String>): Pair<Map<String, String>, Map<String, String>> {
        if (n.isEmpty() && sig.isEmpty()) return emptyMap<String, String>() to emptyMap()
        check(Looper.myLooper() != Looper.getMainLooper()) { "solve() blocks; call it off the main thread" }
        try {
            ensureLoaded().get(20, TimeUnit.SECONDS)
        } catch (e: java.util.concurrent.ExecutionException) {
            throw IOException(e.cause?.message ?: "Solver page failed to load")
        }
        val result = CompletableFuture<String?>()
        // A thrown error comes back as its text instead of a bare null.
        val script = "(function(){try{return JSON.stringify(jsc(" + YouTube.solverInput(playerJs, n, sig) + "));}catch(e){return '!'+String(e&&e.message||e);}})()"
        synchronized(inflight) { inflight.add(result) }
        try {
            main.post { view?.evaluateJavascript(script) { r -> result.complete(r) } ?: result.complete(null) }
            val raw = result.get(60, TimeUnit.SECONDS) ?: throw IOException("Solver unavailable")
            if (raw == "null") throw IOException("Solver returned nothing")
            val text = JSONArray("[$raw]").getString(0)
            if (text.startsWith("!")) throw IOException("Solver error: ${text.drop(1).take(200)}")
            return YouTube.solverOutput(text, n, sig)
        } catch (e: java.util.concurrent.ExecutionException) {
            throw IOException(e.cause?.message ?: "Solver failed")
        } finally {
            synchronized(inflight) { inflight.remove(result) }
        }
    }

    private fun ensureLoaded(): CompletableFuture<Boolean> = synchronized(this) {
        ready?.let { return it }
        val f = CompletableFuture<Boolean>()
        ready = f
        main.post {
            try {
                val wv = WebView(context.applicationContext)
                wv.settings.javaScriptEnabled = true
                wv.settings.blockNetworkLoads = true
                wv.settings.allowFileAccess = false
                wv.settings.allowContentAccess = false
                wv.webViewClient = object : WebViewClient() {
                    // The renderer is shared by all of the app's WebViews: without this, its death would end the app.
                    override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                        Diag.log("solver", "renderer gone; reloaded on next use")
                        synchronized(this@JsSolver) {
                            if (this@JsSolver.view === view) {
                                this@JsSolver.view = null
                                ready = null
                            }
                        }
                        runCatching { view.destroy() }
                        if (!f.isDone) f.completeExceptionally(IOException("Solver page stopped"))
                        synchronized(inflight) { inflight.forEach { it.completeExceptionally(IOException("Solver page stopped")) } }
                        return true
                    }

                    override fun onPageFinished(view: WebView, url: String?) {
                        val lib = context.assets.open("ejs/lib.min.js").bufferedReader().use { it.readText() }
                        val core = context.assets.open("ejs/core.min.js").bufferedReader().use { it.readText() }
                        view.evaluateJavascript("$lib\n;Object.assign(globalThis, lib);\n$core\n;typeof jsc") { r ->
                            if (r?.contains("function") == true) f.complete(true) else f.completeExceptionally(IOException("Solver did not load ($r)"))
                        }
                    }
                }
                wv.loadDataWithBaseURL("https://appassets.androidplatform.net/solver/", "<!doctype html><title>solver</title>", "text/html", "utf-8", null)
                view = wv
            } catch (e: Exception) {
                f.completeExceptionally(e)
            }
        }
        f.exceptionally { synchronized(this) { if (ready === f) ready = null }; false }
        f
    }

    /** The current player id (from the iframe API script, cached for an hour). */
    override fun currentPlayerId(fromPage: String?): String {
        YouTube.playerIdFrom(fromPage.orEmpty())?.let { return it }
        playerId?.takeIf { System.currentTimeMillis() - it.first < 3600_000 }?.let { return it.second }
        val text = httpText("https://www.youtube.com/iframe_api", 512 * 1024)
        val id = YouTube.playerIdFrom(text) ?: throw IOException("YouTube player version not found")
        playerId = System.currentTimeMillis() to id
        return id
    }

    /** The TV player script for [id], from the cache or downloaded once. */
    override fun tvPlayer(id: String): String {
        val dir = File(context.filesDir, "ytplayer").apply { mkdirs() }
        val f = File(dir, "$id.js")
        if (f.length() > 100_000) return f.readText()
        val text = httpText(YouTube.tvPlayerUrl(id), 8 * 1024 * 1024)
        if (YouTube.signatureTimestamp(text) == null) throw IOException("Unexpected YouTube player script")
        writeCache(f, text)
        dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(2)?.forEach { it.delete() }
        return text
    }

    override fun pagePlayer(path: String): String {
        val dir = File(context.filesDir, "ytplayer").apply { mkdirs() }
        val f = File(dir, "page-" + path.removePrefix("/s/player/").replace('/', '_'))
        if (f.length() > 100_000) return f.readText()
        val text = httpText("https://www.youtube.com$path", 8 * 1024 * 1024)
        if (text.length < 100_000) throw IOException("Unexpected YouTube player script")
        writeCache(f, text)
        dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(3)?.forEach { it.delete() }
        return text
    }

    private fun httpText(url: String, max: Int): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000
            c.readTimeout = 30_000
            if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode} for ${URL(url).path}")
            val bytes = c.inputStream.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    if (out.size() > max) throw IOException("Response too large")
                }
                out.toByteArray()
            }
            return String(bytes, Charsets.UTF_8)
        } finally {
            c.disconnect()
        }
    }

    /** Written whole under another name, then renamed: a parallel reader never sees half a script. */
    private fun writeCache(f: File, text: String) {
        val tmp = File(f.parentFile, f.name + "." + Thread.currentThread().id + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(f)) tmp.delete()
    }
}

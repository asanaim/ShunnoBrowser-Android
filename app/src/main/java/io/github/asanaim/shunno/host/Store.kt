package io.github.asanaim.shunno.host

import android.content.Context
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Mirrors the Windows `state.rs` types. Field names match the JSON the Windows UI reads. */
class SearchEngineEntry(var name: String, var queryUrl: String) {
    fun json(): JSONObject = JSONObject().put("name", name).put("query_url", queryUrl)

    companion object {
        /**
         * A typed search address made usable, or null. Accepted: with or without https:// (http is
         * upgraded), a trailing "=" without %s (%s is added there), exactly one %s after the site name.
         * A bare site ("duckduckgo.com") is refused: where the words go cannot be guessed.
         */
        fun normalizeTemplate(raw: String): String? {
            var q = raw.trim()
            if (q.isEmpty() || q.any { it.isWhitespace() }) return null
            if (q.startsWith("http://", ignoreCase = true)) q = "https://" + q.substring(7)
            else if (!q.startsWith("https://", ignoreCase = true)) q = "https://$q"
            if (!q.contains("%s")) {
                if (!q.endsWith("=")) return null
                q += "%s"
            }
            return io.github.asanaim.shunno.core.SearchEngine.validateCustomTemplate(q)
        }

        /** Bing is removed for good (owner's decision, 1.0.8): never listed, restored or added. */
        fun isBlocked(url: String): Boolean {
            val h = runCatching { java.net.URI(url.replace("%s", "q")).host }.getOrNull()?.lowercase() ?: return false
            return h == "bing.com" || h.endsWith(".bing.com")
        }
    }
}

class QuickShortcut(var title: String, var url: String) {
    fun json(): JSONObject = JSONObject().put("title", title).put("url", url)
}

class GlobalSettings {
    var fullDarkMode = false
    var backgroundMediaPlay = true
    /** Android only: the toolbar (tabs and address bar) at the bottom of the screen. */
    var addressBarBottom = false
    var stripTrackingParams = true
    var blockPopups = true
    var autoPipOnBlur = false
    var autoCleanCompleted = false
    var maxConcurrentDownloads = 3
    var onQueueComplete = "NONE"
    var customDownloadsDir: String? = null
    var savePasswords = true
    var autoUpdate = true
    var httpsOnly = true
    /** Android: blocks third party cookies. On by default (Brave level privacy). */
    var strictTracking = true
    var autoArchiveHours = 0
    var peekLinks = true
    var showFavoritesBar = false
    var favoritesMigrated = true
    var themeMode = "system"
    var forceDarkPages = false
    var downloadTakeover = true
    var readerPrefs = DEFAULT_READER_PREFS
    var littleForLinks = true
    val approvedScriptHashes = ArrayList<String>()
    val quickShortcuts = arrayListOf(
        QuickShortcut("DuckDuckGo", "https://duckduckgo.com"),
        QuickShortcut("YouTube", "https://www.youtube.com"),
        QuickShortcut("GitHub", "https://github.com"),
        QuickShortcut("Wikipedia", "https://www.wikipedia.org"),
        QuickShortcut("Internet Archive", "https://archive.org"),
        QuickShortcut("Krishi Bank", "https://krishibank.org.bd"),
    )
    var defaultThreads = 16
    var speedLimitBps = 0L
    var activeSearchEngine = 0
    val searchEngines = arrayListOf(
        SearchEngineEntry("DuckDuckGo", "https://duckduckgo.com/?q=%s"),
        SearchEngineEntry("Google", "https://www.google.com/search?q=%s"),
        SearchEngineEntry("Startpage", "https://www.startpage.com/do/search?q=%s"),
        SearchEngineEntry("YouTube", "https://www.youtube.com/results?search_query=%s"),
    )

    val activeEngine: SearchEngineEntry get() = searchEngines.getOrElse(activeSearchEngine) { searchEngines[0] }

    fun json(): JSONObject = JSONObject()
        .put("full_dark_mode", fullDarkMode).put("background_media_play", backgroundMediaPlay).put("address_bar_bottom", addressBarBottom)
        .put("strip_tracking_params", stripTrackingParams).put("block_popups", blockPopups)
        .put("auto_pip_on_blur", autoPipOnBlur).put("auto_clean_completed", autoCleanCompleted)
        .put("max_concurrent_downloads", maxConcurrentDownloads).put("on_queue_complete", onQueueComplete)
        .put("custom_downloads_dir", customDownloadsDir ?: JSONObject.NULL).put("save_passwords", savePasswords)
        .put("auto_update", autoUpdate).put("https_only", httpsOnly).put("strict_tracking", strictTracking)
        .put("auto_archive_hours", autoArchiveHours).put("peek_links", peekLinks)
        .put("show_favorites_bar", showFavoritesBar).put("favorites_migrated", favoritesMigrated)
        .put("theme_mode", themeMode).put("force_dark_pages", forceDarkPages)
        .put("download_takeover", downloadTakeover).put("reader_prefs", readerPrefs)
        .put("little_for_links", littleForLinks)
        .put("approved_script_hashes", JSONArray(approvedScriptHashes))
        .put("quick_shortcuts", JSONArray().apply { quickShortcuts.forEach { put(it.json()) } })
        .put("default_threads", defaultThreads).put("speed_limit_bps", speedLimitBps)
        .put("active_search_engine", activeSearchEngine)
        .put("search_engines", JSONArray().apply { searchEngines.forEach { put(it.json()) } })

    fun load(o: JSONObject) {
        fullDarkMode = o.optBoolean("full_dark_mode", fullDarkMode)
        backgroundMediaPlay = o.optBoolean("background_media_play", backgroundMediaPlay)
        addressBarBottom = o.optBoolean("address_bar_bottom", addressBarBottom)
        stripTrackingParams = o.optBoolean("strip_tracking_params", stripTrackingParams)
        blockPopups = o.optBoolean("block_popups", blockPopups)
        autoPipOnBlur = o.optBoolean("auto_pip_on_blur", autoPipOnBlur)
        autoCleanCompleted = o.optBoolean("auto_clean_completed", autoCleanCompleted)
        maxConcurrentDownloads = o.optInt("max_concurrent_downloads", maxConcurrentDownloads).coerceIn(1, 8)
        onQueueComplete = o.optString("on_queue_complete", onQueueComplete)
        customDownloadsDir = o.optString("custom_downloads_dir", "").takeIf { it.isNotBlank() && it != "null" }
        savePasswords = o.optBoolean("save_passwords", savePasswords)
        autoUpdate = o.optBoolean("auto_update", autoUpdate)
        httpsOnly = o.optBoolean("https_only", httpsOnly)
        strictTracking = o.optBoolean("strict_tracking", strictTracking)
        autoArchiveHours = o.optInt("auto_archive_hours", autoArchiveHours).coerceIn(0, 24 * 30)
        peekLinks = o.optBoolean("peek_links", peekLinks)
        showFavoritesBar = o.optBoolean("show_favorites_bar", showFavoritesBar)
        themeMode = o.optString("theme_mode", themeMode).takeIf { it in setOf("system", "light", "dark") } ?: "system"
        forceDarkPages = o.optBoolean("force_dark_pages", forceDarkPages)
        downloadTakeover = o.optBoolean("download_takeover", downloadTakeover)
        readerPrefs = validReaderPrefs(o.optString("reader_prefs", readerPrefs)) ?: DEFAULT_READER_PREFS
        littleForLinks = o.optBoolean("little_for_links", littleForLinks)
        o.optJSONArray("approved_script_hashes")?.let { a ->
            approvedScriptHashes.clear()
            for (i in 0 until a.length()) a.optString(i).takeIf { it.length == 64 }?.let(approvedScriptHashes::add)
        }
        o.optJSONArray("quick_shortcuts")?.let { a ->
            quickShortcuts.clear()
            for (i in 0 until minOf(a.length(), 48)) a.optJSONObject(i)?.let { quickShortcuts.add(QuickShortcut(it.optString("title"), it.optString("url"))) }
        }
        defaultThreads = o.optInt("default_threads", defaultThreads).coerceIn(1, 32)
        speedLimitBps = o.optLong("speed_limit_bps", speedLimitBps).coerceAtLeast(0)
        var active = o.optInt("active_search_engine", 0)
        o.optJSONArray("search_engines")?.let { a ->
            val all = (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { SearchEngineEntry(it.optString("name"), it.optString("query_url")) } }
            // Saved lists lose Bing; the active choice follows its engine (Bing itself falls back to the first).
            val activeUrl = all.getOrNull(active)?.queryUrl
            val list = all.filter { it.name.isNotBlank() && it.queryUrl.startsWith("http") && !SearchEngineEntry.isBlocked(it.queryUrl) }
            if (list.isNotEmpty()) {
                searchEngines.clear()
                searchEngines.addAll(list)
                active = list.indexOfFirst { it.queryUrl == activeUrl }.coerceAtLeast(0)
            }
        }
        activeSearchEngine = active.coerceIn(0, searchEngines.size - 1)
    }

    companion object {
        const val DEFAULT_READER_PREFS = """{"size":19,"font":"serif","theme":"auto","width":"normal"}"""

        fun validReaderPrefs(json: String): String? {
            if (json.length > 300) return null
            return try {
                JSONObject(json).toString()
            } catch (_: Exception) {
                null
            }
        }
    }
}

class SitePolicy(
    var adblock: Boolean = true,
    var jsEnabled: Boolean = true,
    var imagesEnabled: Boolean = true,
    /** Android: the mobile site by default; switching it off requests the desktop site. */
    var mobileUa: Boolean = true,
    var sponsorblock: Boolean = true,
    var autoRejectCookies: Boolean = true,
    var fpProtect: Boolean = true,
    var zoom: Double = 1.0,
) {
    fun json(): JSONObject = JSONObject().put("adblock", adblock).put("js_enabled", jsEnabled).put("images_enabled", imagesEnabled)
        .put("mobile_ua", mobileUa).put("sponsorblock", sponsorblock).put("auto_reject_cookies", autoRejectCookies)
        .put("fp_protect", fpProtect).put("zoom", zoom)

    /** Same order as Windows `state::page_flags`. */
    fun pageFlags(): List<Boolean> = listOf(adblock, sponsorblock, autoRejectCookies, !imagesEnabled, fpProtect)

    fun isDefault() = pageFlags() == SitePolicy().pageFlags() && jsEnabled && mobileUa && zoom == 1.0

    companion object {
        fun from(o: JSONObject) = SitePolicy(
            o.optBoolean("adblock", true), o.optBoolean("js_enabled", true), o.optBoolean("images_enabled", true),
            o.optBoolean("mobile_ua", true), o.optBoolean("sponsorblock", true), o.optBoolean("auto_reject_cookies", true),
            o.optBoolean("fp_protect", true), o.optDouble("zoom", 1.0).takeIf { it in 0.25..5.0 } ?: 1.0,
        )
    }
}

class Bookmark(var title: String, var url: String, var folder: String, var createdAt: Long) {
    fun json(): JSONObject = JSONObject().put("title", title).put("url", url).put("folder", folder).put("created_at", createdAt)
}

class HistoryEntry(var title: String, val url: String, var visitedAt: Long) {
    fun json(): JSONObject = JSONObject().put("title", title).put("url", url).put("visited_at", visitedAt)
}

class SavedTab(val title: String, val url: String, val group: Int?)

class TabGroup(val id: Int, var name: String, var color: String, var collapsed: Boolean = false) {
    fun json(): JSONObject = JSONObject().put("id", id).put("name", name).put("color", color).put("collapsed", collapsed)
}

/**
 * JSON files in app private storage, written atomically. Cookies and passwords never go here
 * (passwords live in the encrypted vault).
 */
class Store(context: Context) {
    private val dir = File(context.filesDir, "state").apply { mkdirs() }
    val global = GlobalSettings()
    val sitePolicies = HashMap<String, SitePolicy>()
    val bookmarks = ArrayList<Bookmark>()
    val history = ArrayList<HistoryEntry>()
    val groups = ArrayList<TabGroup>()

    init {
        read("settings.json")?.let { runCatching { global.load(JSONObject(it)) } }
        read("site_policies.json")?.let { txt ->
            runCatching {
                val o = JSONObject(txt)
                for (k in o.keys()) o.optJSONObject(k)?.let { sitePolicies[k] = SitePolicy.from(it) }
            }
        }
        read("bookmarks.json")?.let { txt ->
            runCatching {
                val a = JSONArray(txt)
                for (i in 0 until a.length()) a.optJSONObject(i)?.let {
                    bookmarks.add(Bookmark(it.optString("title"), it.optString("url"), it.optString("folder", FAVORITES), it.optLong("created_at")))
                }
            }
        }
        read("history.json")?.let { txt ->
            runCatching {
                val a = JSONArray(txt)
                for (i in 0 until minOf(a.length(), HISTORY_CAP)) a.optJSONObject(i)?.let {
                    history.add(HistoryEntry(it.optString("title"), it.optString("url"), it.optLong("visited_at")))
                }
            }
        }
        read("groups.json")?.let { txt ->
            runCatching {
                val a = JSONArray(txt)
                for (i in 0 until a.length()) a.optJSONObject(i)?.let {
                    groups.add(TabGroup(it.optInt("id"), it.optString("name"), cleanColor(it.optString("color")), it.optBoolean("collapsed")))
                }
            }
        }
    }

    fun policy(host: String): SitePolicy = sitePolicies[host] ?: SitePolicy()

    fun saveGlobal() = writeLater("settings.json", global.json().toString())
    fun savePolicies() = writeLater(
        "site_policies.json",
        JSONObject().apply { sitePolicies.filter { !it.value.isDefault() }.forEach { (k, v) -> put(k, v.json()) } }.toString(),
    )
    fun saveBookmarks() = writeLater("bookmarks.json", JSONArray().apply { bookmarks.forEach { put(it.json()) } }.toString())
    fun saveHistory() = writeLater("history.json", JSONArray().apply { history.take(HISTORY_CAP).forEach { put(it.json()) } }.toString())
    fun saveGroups() = writeLater("groups.json", JSONArray().apply { groups.forEach { put(it.json()) } }.toString())

    fun recordVisit(title: String, url: String) {
        history.removeAll { it.url == url }
        history.add(0, HistoryEntry(title, url, System.currentTimeMillis() / 1000))
        while (history.size > HISTORY_CAP) history.removeAt(history.size - 1)
        saveHistory()
    }

    /** Page flags of every host whose flags differ from the defaults (Windows `page_policy_table_json`). */
    fun policyTableJson(): String {
        val def = SitePolicy().pageFlags()
        val o = JSONObject()
        sitePolicies.forEach { (h, p) -> if (h.isNotEmpty() && p.pageFlags() != def) o.put(h, JSONArray(p.pageFlags())) }
        return o.toString()
    }

    // ---- Session (normal tabs only) ----

    fun saveSession(tabs: List<SavedTab>) = write(
        "session.json",
        JSONArray().apply { tabs.forEach { put(JSONObject().put("title", it.title).put("url", it.url).put("group", it.group ?: JSONObject.NULL)) } }.toString(),
    )

    fun loadSession(): List<SavedTab> = read("session.json")?.let { txt ->
        runCatching {
            val a = JSONArray(txt)
            (0 until minOf(a.length(), 200)).mapNotNull { i ->
                a.optJSONObject(i)?.let { o ->
                    val url = o.optString("url")
                    if (url.startsWith("http://") || url.startsWith("https://") || url == NEWTAB) {
                        SavedTab(o.optString("title"), url, o.optInt("group", -1).takeIf { it > 0 })
                    } else {
                        null
                    }
                }
            }
        }.getOrNull()
    } ?: emptyList()

    fun read(name: String): String? = try {
        val f = AtomicFile(File(dir, name))
        if (f.baseFile.exists()) String(f.readFully()) else null
    } catch (_: Exception) {
        null
    }

    /**
     * The text is taken now (on the caller's thread, so later changes cannot reorder it) and written on
     * one background thread in order: history on every visit no longer waits for the disk on the UI
     * thread.
     */
    fun writeLater(name: String, text: String) = writer.execute { write(name, text) }

    private val writer = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "shunno-store").apply { isDaemon = true } }

    /** One writer per file: two AtomicFile writes of the same file share its temporary file. */
    private val writeLocks = java.util.concurrent.ConcurrentHashMap<String, Any>()

    fun write(name: String, text: String) = synchronized(writeLocks.getOrPut(name) { Any() }) {
        val f = AtomicFile(File(dir, name))
        val out = f.startWrite()
        try {
            out.write(text.toByteArray())
            f.finishWrite(out)
        } catch (e: Exception) {
            f.failWrite(out)
        }
    }

    companion object {
        const val NEWTAB = "shunno://newtab"
        const val FAVORITES = "Favorites"
        const val HISTORY_CAP = 250
        val GROUP_COLORS = listOf("#0A84FF", "#30D158", "#FF9F0A", "#FF375F", "#BF5AF2", "#64D2FF", "#FFD60A", "#8E8E93")

        fun cleanColor(c: String) = if (c in GROUP_COLORS) c else GROUP_COLORS[0]
        fun cleanGroupName(n: String) = n.trim().filter { it.code >= 0x20 }.take(40)
    }
}

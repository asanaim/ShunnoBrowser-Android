package io.github.asanaim.shunno.host

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import io.github.asanaim.shunno.core.Hosts
import io.github.asanaim.shunno.core.filter.FilterCatalog
import io.github.asanaim.shunno.core.filter.FilterEngine
import io.github.asanaim.shunno.core.filter.FilterParser
import io.github.asanaim.shunno.core.filter.FilterStats
import io.github.asanaim.shunno.core.filter.Scriptlets
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger

/**
 * Windows `blocker.rs` on Android: the same catalog, list settings, My Filters, status texts and
 * panel view; the engine is Shunno's own (core.filter) with a keyed and checksummed cache.
 */
class Blocker(private val context: Context, private val scope: CoroutineScope, private val onChange: () -> Unit) {
    private val dir = File(context.filesDir, "filters").apply { mkdirs() }
    private val userFile = File(dir, "user.txt")
    private val settingsFile = File(dir, "settings.json")
    private val cacheFile = AtomicFile(File(dir, "engine.bin"))
    private val mutex = Mutex()
    /** One list download pass at a time (start, Update Now and list changes could overlap). */
    private val refreshMutex = Mutex()
    /** Guards [enabled], [autoUpdate] and [intervalDays]: read on the UI thread, iterated on IO. */
    private val lock = Any()

    @Volatile private var engine: FilterEngine = FilterEngine.EMPTY
    /** Bumped whenever the engine changes; tabs re-register their scriptlets when it differs. */
    val generation = AtomicInteger(0)
    private val enabled = LinkedHashSet<String>(DEFAULT_ENABLED)
    private var autoUpdate = true
    private var intervalDays = DEFAULT_INTERVAL
    private val busyCount = AtomicInteger(0)

    /** The Windows scriptlet implementations (assets/windows/scriptlets.json), loaded once. */
    val library: Scriptlets.Library? by lazy {
        runCatching {
            val o = JSONObject(context.assets.open("windows/scriptlets.json").bufferedReader().use { it.readText() })
            val map = HashMap<String, Scriptlets.Impl>()
            val a = o.getJSONArray("scriptlets")
            for (i in 0 until a.length()) {
                val it = a.getJSONObject(i)
                val impl = it.getJSONArray("names").let { n -> Scriptlets.Impl(it.getString("fn"), it.getString("src"), n.getString(0)) }
                val names = it.getJSONArray("names")
                for (j in 0 until names.length()) map[names.getString(j)] = impl
            }
            Scriptlets.Library(o.getString("helpers"), map)
        }.onFailure { Log.w("ShunnoBlocker", "scriptlets: ${it.message}") }.getOrNull()
    }
    @Volatile var status = "Built-in list (downloading filter lists)"
    @Volatile var notice = ""
    @Volatile var busy = false

    init {
        runCatching {
            val o = JSONObject(settingsFile.readText())
            o.optJSONArray("enabled")?.let { a ->
                enabled.clear()
                for (i in 0 until a.length()) a.optString(i).takeIf { FilterCatalog.byId(it) != null }?.let(enabled::add)
            }
            autoUpdate = o.optBoolean("auto_update", true)
            intervalDays = o.optInt("interval_days", DEFAULT_INTERVAL).takeIf { it in FilterCatalog.UPDATE_INTERVALS_DAYS } ?: DEFAULT_INTERVAL
        }
    }

    fun start() {
        scope.launch(Dispatchers.IO) {
            userRuleCount = ruleLines(userText()).size
            rebuild()
            refresh(onlyMissing = !synchronized(lock) { autoUpdate }, force = false)
        }
    }

    private fun enabledIds(): List<String> = synchronized(lock) { enabled.toList() }

    /**
     * Lists compiled and downloaded: the enabled ones minus those contained in another enabled list
     * (Fanboy's Annoyance List already includes the Cookie and Social lists, as on Windows).
     */
    private fun activeIds(): List<String> {
        val on = enabledIds()
        return on.filter { FilterCatalog.includedIn(it, on) == null }
    }

    /** Code for the scriptlet rules that apply to [host], or null. */
    fun scriptletCode(host: String): String? {
        val lib = library ?: return null
        if (host.isEmpty() || Scriptlets.skipHost(host)) return null
        return Scriptlets.pageScript(host, engine.scriptletCalls(host), lib)
    }

    /** RESET_SETTINGS: list choices, automatic updates and interval back to their defaults; My Filters kept. */
    fun resetSettings() {
        synchronized(lock) {
            enabled.clear()
            enabled.addAll(DEFAULT_ENABLED)
            autoUpdate = true
            intervalDays = DEFAULT_INTERVAL
        }
        notice = ""
        saveSettings()
        applyChange()
    }

    fun shouldBlock(url: String, pageHost: String?): Boolean = engine.shouldBlock(url, pageHost)

    fun cosmeticCss(url: String, classes: List<String>, ids: List<String>): String {
        val host = Hosts.hostOf(url) ?: return ""
        return engine.cosmeticCss(host, classes, ids)
    }

    /** FiltersView JSON for the panel. */
    fun view(): JSONObject {
        val on = enabledIds()
        val (auto, days) = synchronized(lock) { autoUpdate to intervalDays }
        return JSONObject()
            .put(
                "lists",
                JSONArray().apply {
                    FilterCatalog.LISTS.forEach { l ->
                        val inside = FilterCatalog.includedIn(l.id, on)?.let { FilterCatalog.byId(it)?.name }
                        put(
                            JSONObject().put("id", l.id).put("name", l.name).put("group", l.group).put("on", l.id in on)
                                .put("have", listFile(l.id).exists()).put("included_in", inside ?: JSONObject.NULL),
                        )
                    }
                },
            )
            .put("auto_update", auto).put("interval_days", days).put("user_rules", userRuleCount)
            .put("status", status).put("notice", notice).put("busy", busy)
    }

    /** Counted when My Filters changes, not on every toolbar render (view() runs on the UI thread). */
    @Volatile private var userRuleCount = 0

    fun setList(id: String, on: Boolean): Boolean {
        if (FilterCatalog.byId(id) == null) return false
        val changed = synchronized(lock) { if (on) enabled.add(id) else enabled.remove(id) }
        if (changed) saveSettings()
        return changed
    }

    fun setAutoUpdate(on: Boolean) {
        synchronized(lock) { autoUpdate = on }
        saveSettings()
    }

    fun setInterval(days: Int) {
        if (days in FilterCatalog.UPDATE_INTERVALS_DAYS) {
            synchronized(lock) { intervalDays = days }
            saveSettings()
        }
    }

    private fun saveSettings() {
        val o = synchronized(lock) { JSONObject().put("enabled", JSONArray(enabled.toList())).put("auto_update", autoUpdate).put("interval_days", intervalDays) }
        writeAtomic(settingsFile, o.toString().toByteArray())
    }

    fun userText(): String = if (userFile.exists()) userFile.readText() else ""

    private fun ruleLines(text: String) = text.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("!") }

    /** Lines of [text] that Shunno cannot use, with their 1 based line numbers. */
    fun invalidRules(text: String): List<Pair<Int, String>> {
        val out = ArrayList<Pair<Int, String>>()
        text.lines().forEachIndexed { i, raw ->
            val l = raw.trim()
            if (l.isEmpty() || l.startsWith("!") || l.startsWith("[")) return@forEachIndexed
            val st = FilterStats()
            FilterParser.parseLine(l, FilterEngine.Builder(library), st)
            if (st.unsupported > 0 || st.total == 0) out.add(i + 1 to l)
        }
        return out
    }

    /** FILTERS_USER_SAVE: saves and returns the lines that were not understood. */
    fun saveUserRules(text: String): List<Pair<Int, String>> {
        val bytes = text.toByteArray()
        if (bytes.size > FilterCatalog.MAX_USER_BYTES) {
            notice = "My Filters is limited to 1 MB."
            return emptyList()
        }
        writeAtomic(userFile, bytes)
        userRuleCount = ruleLines(text).size
        return invalidRules(text)
    }

    /** Appends rules not already present; returns how many were added. */
    fun addUserRules(text: String): Int {
        val have = ruleLines(userText()).toHashSet()
        val add = ruleLines(text).filter { have.add(it) }
        if (add.isEmpty()) return 0
        val cur = userText()
        val joined = (if (cur.isEmpty() || cur.endsWith("\n")) cur else cur + "\n") + add.joinToString("\n") + "\n"
        if (joined.toByteArray().size > FilterCatalog.MAX_USER_BYTES) return 0
        writeAtomic(userFile, joined.toByteArray())
        userRuleCount = ruleLines(joined).size
        return add.size
    }

    /** Windows `picker_rule`: `site##selector` for the tab's own host, or null. */
    fun pickerRule(host: String, selector: String): String? {
        val h = host.trim().removePrefix("www.").lowercase()
        val sel = selector.trim()
        val hostOk = h.isNotEmpty() && h.length <= 253 && h.contains('.') && h.all { it.isLetterOrDigit() || it == '.' || it == '-' }
        val selOk = sel.isNotEmpty() && sel.length <= 600 && listOf("##", "#@#", "#?#", "#$#", "+js(").none { sel.contains(it) } &&
            !sel.startsWith('+') && FilterParser.isSafeSelector(sel)
        return if (hostOk && selOk) "$h##$sel" else null
    }

    /** After a list or My Filters change: fetch missing lists, then recompile. */
    fun applyChange() {
        work {
            refresh(onlyMissing = true, force = false)
            rebuild()
        }
    }

    fun updateNow() {
        status = "Updating filter lists..."
        notice = ""
        work { refresh(onlyMissing = false, force = true) }
    }

    /** Busy stays on until the last overlapping job ends. */
    private fun work(block: suspend () -> Unit) {
        busyCount.incrementAndGet()
        busy = true
        onChange()
        scope.launch(Dispatchers.IO) {
            try {
                block()
            } finally {
                busy = busyCount.decrementAndGet() > 0
                onChange()
            }
        }
    }

    private fun listFile(id: String) = File(dir, "list-$id.txt")

    private suspend fun rebuild() = mutex.withLock {
        val ids = activeIds()
        val key = buildKey(ids)
        val cached = runCatching { if (cacheFile.baseFile.exists()) cacheFile.openRead().use { FilterEngine.read(it.buffered(), key) } else null }.getOrNull()
        val built = cached ?: run {
            val b = FilterEngine.Builder(library)
            val st = FilterStats()
            context.assets.open("builtin_filters.txt").bufferedReader().useLines { s -> s.forEach { FilterParser.parseLine(it, b, st) } }
            for (id in ids) listFile(id).takeIf { it.exists() }?.bufferedReader()?.useLines { s -> s.forEach { FilterParser.parseLine(it, b, st) } }
            if (userFile.exists()) userFile.bufferedReader().useLines { s -> s.forEach { FilterParser.parseLine(it, b, st) } }
            val e = b.build()
            val out = cacheFile.startWrite()
            try {
                e.write(out.buffered(), key)
                cacheFile.finishWrite(out)
            } catch (x: IOException) {
                cacheFile.failWrite(out)
            }
            e
        }
        engine = built
        generation.incrementAndGet()
        status = summary(built.ruleCount)
        onChange()
    }

    private fun summary(rules: Int): String {
        val active = activeIds()
        val names = active.mapNotNull { FilterCatalog.byId(it)?.name }
        val lists = when (names.size) {
            0 -> "No lists"
            1, 2 -> names.joinToString(" + ")
            else -> "${names.size} lists"
        }
        val user = ruleLines(userText()).size
        val missing = active.filter { !listFile(it).exists() }
        return buildString {
            append(lists)
            if (user > 0) append(", $user of my filters")
            append(" (${"%,d".format(rules)} rules)")
            if (missing.isNotEmpty()) append("; waiting to download ${missing.size}")
        }
    }

    private fun buildKey(ids: List<String>): String {
        val md = MessageDigest.getInstance("SHA-256")
        md.update("format3;".toByteArray())
        for (id in ids) listFile(id).let { md.update("$id:${it.length()}:${it.lastModified()};".toByteArray()) }
        md.update("user:${userFile.length()}:${userFile.lastModified()}".toByteArray())
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private suspend fun refresh(onlyMissing: Boolean, force: Boolean) = refreshMutex.withLock {
        val now = System.currentTimeMillis()
        val intervalDays = synchronized(lock) { intervalDays }
        val due = activeIds().mapNotNull { FilterCatalog.byId(it) }.filter { l ->
            val f = listFile(l.id)
            !f.exists() || (!onlyMissing && (force || now - f.lastModified() > intervalDays * 86_400_000L))
        }
        if (due.isEmpty()) return@withLock
        val failed = ArrayList<String>()
        for (l in due) {
            try {
                val bytes = fetch(l.url)
                if (!looksLikeFilterList(bytes)) throw IOException("not a filter list")
                writeAtomic(listFile(l.id), bytes)
            } catch (e: IOException) {
                Log.w("ShunnoBlocker", "list ${l.id} failed: ${e.message}")
                failed.add(l.name)
            }
        }
        rebuild()
        if (failed.isNotEmpty()) status = "Could not update ${failed.joinToString(", ")}; current rules stay in use"
        onChange()
    }

    private fun fetch(url: String): ByteArray {
        require(url.startsWith("https://"))
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 20_000
        c.readTimeout = 30_000
        try {
            if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode}")
            if (!c.url.protocol.equals("https", true)) throw IOException("redirected off https")
            val out = ByteArrayOutputStream()
            c.inputStream.use { input ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    if (out.size() > FilterCatalog.MAX_LIST_BYTES) throw IOException("list too large")
                }
            }
            return out.toByteArray()
        } finally {
            c.disconnect()
        }
    }

    private fun looksLikeFilterList(bytes: ByteArray): Boolean {
        if (bytes.size < 64) return false
        val head = String(bytes, 0, minOf(bytes.size, 4096)).lowercase()
        if (head.contains("<html") || head.contains("<!doctype")) return false
        return head.contains("[adblock") || head.contains("! title") || head.contains("||") || head.contains("0.0.0.0 ") || head.contains("127.0.0.1 ")
    }

    private fun writeAtomic(target: File, bytes: ByteArray) {
        val af = AtomicFile(target)
        val out = af.startWrite()
        try {
            out.write(bytes)
            af.finishWrite(out)
        } catch (e: IOException) {
            af.failWrite(out)
        }
    }

    companion object {
        private val DEFAULT_ENABLED = FilterCatalog.LISTS.filter { it.defaultOn }.map { it.id }
        /** EasyList and EasyPrivacy declare "Expires: 4 days" (Windows v2.45.0); existing settings are kept. */
        private const val DEFAULT_INTERVAL = 4
    }
}

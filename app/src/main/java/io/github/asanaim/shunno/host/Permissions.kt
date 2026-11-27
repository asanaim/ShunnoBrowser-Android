package io.github.asanaim.shunno.host

import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Windows `permissions.rs`: per origin decisions, asked the first time, private tabs re-ask. */
class Permissions(filesDir: File) {
    data class Kind(val key: String, val label: String, val icon: String)

    class Pending(val id: Long, val tabId: Long, val origin: String, val kind: String, val private: Boolean, val answer: (Boolean) -> Unit)

    private val file = AtomicFile(File(filesDir, "permissions.json"))
    private val sites = sortedMapOf<String, java.util.TreeMap<String, String>>()
    private val pending = ArrayList<Pending>()
    private var nextId = 1L

    init {
        runCatching {
            val o = JSONObject(String(file.readFully())).getJSONObject("sites")
            for (origin in o.keys()) {
                val m = java.util.TreeMap<String, String>()
                val k = o.getJSONObject(origin)
                for (kind in k.keys()) k.optString(kind).takeIf { it == "allow" || it == "block" }?.let { m[kind] = it }
                sites[origin] = m
            }
        }
    }

    fun saved(origin: String, kind: String): String? = sites[origin]?.get(kind)

    /** "allow", "block" or null (ask). */
    fun resolve(origin: String, kind: String, private: Boolean): String? = when (saved(origin, kind)) {
        "block" -> "block"
        "allow" -> if (private) defaultDecision(kind) else "allow"
        else -> defaultDecision(kind)
    }

    fun ask(tabId: Long, origin: String, kind: String, private: Boolean, answer: (Boolean) -> Unit): Long = synchronized(this) {
        val p = Pending(nextId++, tabId, origin, kind, private, answer)
        pending.add(p)
        p.id
    }

    fun promptFor(tabId: Long?): JSONObject? = synchronized(this) {
        val p = pending.firstOrNull { it.tabId == tabId } ?: return null
        val k = kind(p.kind)
        JSONObject().put("id", p.id).put("origin", p.origin).put("host", io.github.asanaim.shunno.core.Hosts.hostOf(p.origin) ?: p.origin)
            .put("kind", p.kind).put("label", k.label).put("icon", k.icon).put("private", p.private)
    }

    fun take(id: Long): Pending? = synchronized(this) { pending.firstOrNull { it.id == id }?.also { pending.remove(it) } }

    fun dropTab(tabId: Long) = synchronized(this) {
        pending.filter { it.tabId == tabId }.forEach { it.answer(false) }
        pending.removeAll { it.tabId == tabId }
    }

    fun set(origin: String, kind: String, decision: String?) {
        if (decision == null) sites[origin]?.remove(kind) else sites.getOrPut(origin) { java.util.TreeMap() }[kind] = decision
        if (sites[origin]?.isEmpty() == true) sites.remove(origin)
        save()
    }

    fun resetSite(origin: String) {
        sites.remove(origin)
        save()
    }

    fun entries(): JSONArray = JSONArray().apply {
        sites.forEach { (origin, m) ->
            m.forEach { (kind, d) ->
                val k = kind(kind)
                put(JSONObject().put("origin", origin).put("kind", kind).put("label", k.label).put("icon", k.icon).put("decision", d))
            }
        }
    }

    private fun save() {
        val o = JSONObject().put("sites", JSONObject().apply { sites.forEach { (origin, m) -> put(origin, JSONObject(m as Map<*, *>)) } })
        val out = file.startWrite()
        try {
            out.write(o.toString().toByteArray())
            file.finishWrite(out)
        } catch (e: Exception) {
            file.failWrite(out)
        }
    }

    companion object {
        val KINDS = listOf(
            Kind("camera", "use your camera", "📷"), Kind("microphone", "use your microphone", "🎙️"),
            Kind("location", "know your location", "📍"), Kind("notifications", "show notifications", "🔔"),
            Kind("clipboard", "read your clipboard", "📋"), Kind("sensors", "use motion sensors", "🧭"),
            Kind("downloads", "download multiple files", "⬇️"), Kind("files", "edit files on your device", "📁"),
            Kind("fonts", "use your installed fonts", "🔤"), Kind("midi", "control MIDI devices", "🎹"),
            Kind("windows", "manage windows on your screens", "🪟"), Kind("autoplay", "play media automatically", "▶️"),
            Kind("protected_media", "play protected content", "🔐"), Kind("other", "use a device feature", "⚙️"),
        )

        fun kind(key: String) = KINDS.firstOrNull { it.key == key } ?: KINDS.last()
        fun defaultDecision(kind: String): String? = if (kind == "autoplay") "allow" else null
    }
}

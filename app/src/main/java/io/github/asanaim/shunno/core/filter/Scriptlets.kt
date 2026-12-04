package io.github.asanaim.shunno.core.filter

/**
 * Scriptlet filter rules, `example.com##+js(set-constant, ads.enabled, false)`, as in the Windows
 * edition (v2.45.0). The script bodies are the Windows implementations (assets/windows/scriptlets.json,
 * generated from scriptlets.rs by scripts/sync-windows-ui.py); this file parses rules and assembles
 * the code for one page.
 *
 * Supported: the 17 scriptlets in the library and their aliases, on named sites, with `~site`
 * exclusions and `site#@#+js(...)` / `site#@#+js()` exceptions. Not supported (counted as
 * unsupported and skipped): generic rules without a site, `example.*` sites, `trusted-*` and any
 * name not in the library.
 */
object Scriptlets {

    /** One scriptlet implementation: the function it defines and its source. */
    class Impl(val fn: String, val src: String, val name: String = fn)

    /** The helpers shared by all scriptlets and the implementations by every name and alias. */
    class Library(val helpers: String, val byName: Map<String, Impl>) {
        fun canonical(name: String): String? {
            val n = if (name.endsWith(".js")) name else "$name.js"
            // Aliases map to the canonical name, so `#@#+js(set, ...)` excepts `##+js(set-constant, ...)`.
            return byName[n]?.name
        }
    }

    private const val SEP = '\u0001'
    private const val MAX_ARGS = 10
    private const val MAX_ARG_LEN = 1000

    /**
     * Parses the `+js(...)` part of a rule (`+js(name, a, b)`) into a canonical call string, or null.
     * Arguments are separated by commas; `\,` is a literal comma; surrounding quotes are removed.
     */
    fun parseCall(selector: String, lib: Library): String? {
        if (!selector.startsWith("+js(") || !selector.endsWith(")")) return null
        val inner = selector.substring(4, selector.length - 1)
        val parts = splitArgs(inner) ?: return null
        if (parts.isEmpty()) return null
        val name = parts[0]
        if (name.isEmpty() || name.startsWith("trusted-")) return null
        val canon = lib.canonical(name) ?: return null
        val args = parts.drop(1)
        if (args.size > MAX_ARGS || args.any { it.length > MAX_ARG_LEN || it.any { c -> c == SEP } }) return null
        return (listOf(canon) + args).joinToString(SEP.toString())
    }

    /** `+js()` with nothing inside: an exception for every scriptlet on the site. */
    fun isEmptyCall(selector: String) = selector.replace(" ", "") == "+js()"

    private fun splitArgs(s: String): List<String>? {
        val out = ArrayList<String>()
        val cur = StringBuilder()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length && s[i + 1] == ',') {
                cur.append(',')
                i += 2
                continue
            }
            if (c == ',') {
                out.add(clean(cur.toString()))
                cur.setLength(0)
            } else {
                cur.append(c)
            }
            i++
        }
        out.add(clean(cur.toString()))
        if (out.size == 1 && out[0].isEmpty()) return emptyList()
        return out
    }

    private fun clean(a: String): String {
        val t = a.trim()
        if (t.length >= 2 && (t[0] == '\'' || t[0] == '"') && t.last() == t[0]) return t.substring(1, t.length - 1)
        return t
    }

    /**
     * Code for one page: the helpers, each scriptlet used once, then one call per rule. It runs only
     * in the top frame of [host] (registration happens per navigation and may race the next one).
     * Null when nothing applies.
     */
    fun pageScript(host: String, calls: List<String>, lib: Library): String? {
        if (host.isEmpty() || calls.isEmpty()) return null
        val used = LinkedHashMap<String, Impl>()
        val lines = ArrayList<String>()
        for (call in calls) {
            val parts = call.split(SEP)
            val impl = lib.byName[parts[0]] ?: continue
            used[impl.fn] = impl
            lines.add("try{" + impl.fn + "(" + parts.drop(1).joinToString(",") { jsString(it) } + ");}catch(e){}")
        }
        if (lines.isEmpty()) return null
        return buildString {
            append("(function(){try{if(window.top!==window||location.hostname!==").append(jsString(host)).append(")return;}catch(e){return;}\n")
            append(lib.helpers).append('\n')
            used.values.forEach { append(it.src).append('\n') }
            lines.forEach { append(it).append('\n') }
            append("})();")
        }
    }

    /** YouTube is handled by content_guard's own player code; scriptlets there would act twice. */
    fun skipHost(host: String): Boolean {
        val h = host.removePrefix("www.").removePrefix("m.")
        return h == "youtube.com" || h.endsWith(".youtube.com") || h == "youtube-nocookie.com" || h == "youtu.be"
    }

    /** A JavaScript string literal for any text (also safe for U+2028, U+2029 and `</script>`). */
    fun jsString(s: String): String = buildString(s.length + 2) {
        append('"')
        for (c in s) {
            when {
                c == '"' -> append("\\\"")
                c == '\\' -> append("\\\\")
                c == '<' -> append("\\u003c")
                c.code < 0x20 || c == ' ' || c == ' ' || c.code == 0x7f -> append(String.format("\\u%04x", c.code))
                else -> append(c)
            }
        }
        append('"')
    }
}

package io.github.asanaim.shunno.host

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * Windows `userscripts.rs`: scripts in a folder, each run only after the user approves its
 * SHA-256 (a changed file needs approval again), guarded by its @match hosts, top frame only.
 * Android adds scripts through the system file picker into app private storage.
 */
class UserScripts(filesDir: File) {
    val dir = File(filesDir, "scripts").apply { mkdirs() }

    private fun files() = dir.listFiles { f -> f.isFile && f.name.endsWith(".js") }.orEmpty().sortedBy { it.name }

    fun list(approved: List<String>): JSONArray = JSONArray().apply {
        files().forEach { f ->
            val bytes = f.readBytes()
            val sha = sha256(bytes)
            put(JSONObject().put("file_name", f.name).put("sha256", sha).put("match_pattern", parseMatch(String(bytes))).put("approved", sha in approved))
        }
    }

    fun add(name: String, bytes: ByteArray): Boolean {
        if (bytes.size > 2 * 1024 * 1024) return false
        val safe = name.filter { it.isLetterOrDigit() || it in "._- " }.ifBlank { "script" }.let { if (it.endsWith(".js")) it else "$it.js" }
        File(dir, safe).writeBytes(bytes)
        return true
    }

    fun approvedScript(approved: List<String>): String {
        val parts = files().mapNotNull { f ->
            val bytes = f.readBytes()
            if (sha256(bytes) !in approved) null else parseMatch(String(bytes)) to String(bytes)
        }
        if (parts.isEmpty()) return ""
        val sb = StringBuilder(
            "\n(function(){\n  if (window.top !== window) return;\n  const h = String(location.hostname || '').toLowerCase().replace(/\\.$/, '');\n" +
                "  const m = (list) => list.some(p => p === '*' || (h && (h === p || h.endsWith('.' + p))));\n",
        )
        for ((pat, code) in parts) {
            val list = JSONArray(pat.split(',').map(::normalize))
            sb.append("  if (m($list)) { try { (function(){\n$code\n})(); } catch (e) { console.error('Shunno UserScript:', e); } }\n")
        }
        sb.append("})();\n")
        return sb.toString()
    }

    companion object {
        fun sha256(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

        fun parseMatch(code: String): String {
            val pats = ArrayList<String>()
            for (line in code.lines()) {
                val l = line.trimStart()
                val rest = l.removePrefix("// @match").takeIf { it != l } ?: l.removePrefix("// @include").takeIf { it != l } ?: continue
                if (rest.isNotEmpty() && !rest[0].isWhitespace()) continue
                val p = normalize(rest)
                if (p.isNotEmpty() && p !in pats) pats.add(p)
            }
            return if (pats.isEmpty() || "*" in pats) "*" else pats.joinToString(",")
        }

        fun normalize(raw: String): String {
            var p = raw.trim().lowercase()
            p.indexOf("://").takeIf { it >= 0 }?.let { p = p.substring(it + 3) }
            p.indexOf('/').takeIf { it >= 0 }?.let { p = p.substring(0, it) }
            p.lastIndexOf(':').takeIf { it >= 0 && p.substring(it + 1).all { c -> c.isDigit() || c == '*' } }?.let { p = p.substring(0, it) }
            p = p.removePrefix("*.").trim('.')
            return if (p.isEmpty() || p == "*") "*" else p
        }
    }
}

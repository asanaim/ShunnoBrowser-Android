package io.github.asanaim.shunno.core.download

import java.net.URLDecoder

/** File name resolution and sanitizing for downloads. */
object FileNames {
    private const val MAX_LENGTH = 120
    private const val FALLBACK = "download"

    /** Characters that are unsafe in file names or can disguise an extension (bidi overrides). */
    private fun isForbidden(c: Char): Boolean =
        c.code < 0x20 || c.code == 0x7f || c in "\\/:*?\"<>|" ||
            c.code in 0x202a..0x202e || c.code in 0x2066..0x2069 || c.code == 0x200e || c.code == 0x200f

    /**
     * File name from a Content-Disposition header. RFC 6266 `filename*` (RFC 5987 encoding) wins
     * over `filename`. Returns null when neither is present or usable.
     */
    fun fromContentDisposition(header: String?): String? {
        if (header.isNullOrBlank()) return null
        val params = splitParams(header)
        params["filename*"]?.let { ext ->
            val parts = ext.split('\'', limit = 3)
            if (parts.size == 3) {
                val charset = when (parts[0].trim().lowercase()) {
                    "utf-8" -> Charsets.UTF_8
                    "iso-8859-1" -> Charsets.ISO_8859_1
                    else -> null
                }
                if (charset != null) {
                    decodePercent(parts[2], charset)?.let { if (it.isNotBlank()) return it }
                }
            }
        }
        params["filename"]?.let { if (it.isNotBlank()) return it }
        return null
    }

    private fun splitParams(header: String): Map<String, String> {
        val out = HashMap<String, String>()
        var i = header.indexOf(';')
        if (i < 0) return out
        i++
        val n = header.length
        while (i < n) {
            while (i < n && (header[i] == ' ' || header[i] == ';' || header[i] == '\t')) i++
            val keyStart = i
            while (i < n && header[i] != '=' && header[i] != ';') i++
            val key = header.substring(keyStart, i).trim().lowercase()
            if (i >= n || header[i] == ';') continue
            i++ // '='
            while (i < n && header[i] == ' ') i++
            val value: String
            if (i < n && header[i] == '"') {
                i++
                val sb = StringBuilder()
                while (i < n && header[i] != '"') {
                    if (header[i] == '\\' && i + 1 < n) i++
                    sb.append(header[i])
                    i++
                }
                i++ // closing quote
                value = sb.toString()
            } else {
                val vs = i
                while (i < n && header[i] != ';') i++
                value = header.substring(vs, i).trim()
            }
            if (key.isNotEmpty() && key !in out) out[key] = value
        }
        return out
    }

    private fun decodePercent(s: String, charset: java.nio.charset.Charset): String? = try {
        URLDecoder.decode(s.replace("+", "%2B"), charset.name())
    } catch (_: IllegalArgumentException) {
        null
    } catch (_: java.io.UnsupportedEncodingException) {
        null
    }

    /** Last path segment of the URL, percent decoded, or null. */
    fun fromUrl(url: String): String? {
        val noFrag = url.substringBefore('#').substringBefore('?')
        val schemeEnd = noFrag.indexOf("://")
        val path = if (schemeEnd >= 0) noFrag.substring(schemeEnd + 3).substringAfter('/', "") else noFrag
        val last = path.substringAfterLast('/')
        if (last.isBlank()) return null
        return decodePercent(last, Charsets.UTF_8)?.takeIf { it.isNotBlank() }
    }

    /**
     * Extension of the file that was expected when a response is an HTML page but the name or URL
     * names a non-page file (an error page, login wall or expired link); null when the page is fine.
     */
    fun webPageInsteadOf(contentType: String?, expectedName: String, finalUrl: String, expectFile: Boolean = false): String? {
        val type = contentType?.substringBefore(';')?.trim()?.lowercase() ?: return null
        if (type != "text/html" && type != "application/xhtml+xml") return null
        val ext = (extensionOf(expectedName) ?: extensionOf(finalUrl.substringBefore('#').substringBefore('?').substringAfterLast('/')))?.lowercase()
            ?: return if (expectFile) "" else null
        return ext.takeUnless { it in PAGE_EXTENSIONS }
    }

    private val PAGE_EXTENSIONS = setOf("html", "htm", "xhtml", "shtml", "php", "asp", "aspx", "jsp", "cgi")

    fun sanitize(name: String): String {
        val sb = StringBuilder(name.length)
        for (c in name) sb.append(if (isForbidden(c)) '_' else c)
        var s = sb.toString().trim().trim('.', ' ')
        s = s.replace(Regex("_{2,}"), "_")
        if (s.isEmpty() || s == "_") s = FALLBACK
        if (s.codePointCount(0, s.length) > MAX_LENGTH) {
            val ext = extensionOf(s)
            val keepExt = if (ext != null && ext.length <= 10) ".$ext" else ""
            val stem = s.removeSuffix(keepExt)
            val limit = MAX_LENGTH - keepExt.length
            val end = stem.offsetByCodePoints(0, minOf(limit, stem.codePointCount(0, stem.length)))
            s = stem.substring(0, end).trimEnd('.', ' ') + keepExt
        }
        return s
    }

    fun extensionOf(name: String): String? {
        val dot = name.lastIndexOf('.')
        if (dot <= 0 || dot == name.length - 1) return null
        val ext = name.substring(dot + 1)
        return if (ext.all { it.isLetterOrDigit() } && ext.length <= 10) ext.lowercase() else null
    }

    /**
     * Final name: Content-Disposition, else URL, else "download"; sanitized; an extension is
     * added from the MIME type when the name has none.
     */
    fun resolve(url: String, contentDisposition: String?, mimeType: String?, extensionForMime: (String) -> String?): String {
        val raw = fromContentDisposition(contentDisposition) ?: fromUrl(url) ?: FALLBACK
        var name = sanitize(raw)
        if (extensionOf(name) == null && !mimeType.isNullOrBlank()) {
            val mime = mimeType.substringBefore(';').trim().lowercase()
            if (mime != "application/octet-stream") {
                extensionForMime(mime)?.let { name = sanitize("$name.$it") }
            }
        }
        return name
    }
}

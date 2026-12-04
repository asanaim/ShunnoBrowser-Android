package io.github.asanaim.shunno.core

/** Turns what the user typed in the address field into a URL to load. */
object UrlResolver {

    private val schemeLike = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:")
    private val hostLabel = Regex("^[\\p{L}\\p{N}](?:[\\p{L}\\p{N}-]*[\\p{L}\\p{N}])?$")
    private val portSuffix = Regex(":(\\d{1,5})$")

    /**
     * Returns the URL for [input], or null when the input is blank. Only http, https and
     * about:blank are ever produced; any other scheme typed by the user (javascript:, file:,
     * content:, intent:, data:) becomes a search, which closes the self-XSS path through the
     * address field.
     */
    fun resolve(input: String, engine: SearchEngine): String? = resolve(input) { engine.searchUrl(it) }

    /** As above with any search function (the host's active engine template). */
    fun resolve(input: String, search: (String) -> String): String? {
        val text = input.trim()
        if (text.isEmpty()) return null
        if (text.equals("about:blank", ignoreCase = true)) return "about:blank"
        if (text.any { it.isWhitespace() }) return search(text)

        val scheme = Hosts.schemeOf(text)
        if (scheme == "http" || scheme == "https") {
            return if (Hosts.hostOf(text) != null) text else search(text)
        }
        if (scheme != null && schemeLike.containsMatchIn(text) && !looksLikeHostWithPort(text)) {
            return search(text)
        }

        val hostPart = text.substringBefore('/').substringBefore('?').substringBefore('#')
        val host = hostPart.substringAfterLast('@')
        return when {
            isLocalHost(host) -> "http://$text"
            isIpHost(host) -> "http://$text"
            isDomain(host) -> "https://$text"
            else -> search(text)
        }
    }

    private fun looksLikeHostWithPort(text: String): Boolean {
        val hostPart = text.substringBefore('/')
        val m = portSuffix.find(hostPart) ?: return false
        val port = m.groupValues[1].toInt()
        return port in 1..65535 && hostPart.substring(0, m.range.first).let { isLocalHost(it) || isDomain(it) || isIpHost(it) }
    }

    private fun stripPort(host: String): String =
        if (host.startsWith("[")) host else portSuffix.replace(host, "")

    private fun isLocalHost(host: String): Boolean {
        val h = stripPort(host).lowercase()
        return h == "localhost" || h.endsWith(".localhost")
    }

    private fun isIpHost(host: String): Boolean {
        if (host.startsWith("[") && host.contains("]")) return true
        return Hosts.parseIpv4(stripPort(host)) != null
    }

    private fun isDomain(host: String): Boolean {
        val h = stripPort(host)
        if (!h.contains('.') || h.startsWith('.') || h.endsWith('.')) return false
        val labels = h.split('.')
        if (labels.any { it.isEmpty() || it.length > 63 || !hostLabel.matches(it) }) return false
        val tld = labels.last()
        return (tld.length >= 2 && tld.all { it.isLetter() }) || tld.startsWith("xn--", ignoreCase = true)
    }
}

package io.github.asanaim.shunno.core

import java.net.URLDecoder

/** Removes tracking parameters and resolves AMP links on top level navigations. */
object UrlSanitizer {

    private val trackingParams = setOf(
        "fbclid", "gclid", "dclid", "gbraid", "wbraid", "msclkid", "yclid", "twclid", "ttclid",
        "igshid", "igsh", "mc_cid", "mc_eid", "ref_src", "ref_url", "_hsenc", "_hsmkt", "mkt_tok",
        "oly_anon_id", "oly_enc_id", "vero_id", "li_fat_id", "srsltid",
    )

    /** `si` is a tracking token on these sites only; elsewhere it can be a real parameter. */
    private val siHosts = listOf("youtube.com", "youtu.be", "spotify.com")

    fun sanitize(url: String): String {
        if (!Hosts.isHttpUrl(url)) return url
        val ampResolved = resolveAmp(url) ?: url
        return stripTrackingParams(ampResolved)
    }

    fun stripTrackingParams(url: String): String {
        val hashIdx = url.indexOf('#')
        val beforeHash = if (hashIdx >= 0) url.substring(0, hashIdx) else url
        val fragment = if (hashIdx >= 0) url.substring(hashIdx) else ""
        val q = beforeHash.indexOf('?')
        if (q < 0) return url
        val base = beforeHash.substring(0, q)
        val host = Hosts.hostOf(url) ?: return url
        val stripSi = siHosts.any { host == it || host.endsWith(".$it") }
        val pairs = beforeHash.substring(q + 1).split('&')
        val kept = pairs.filter { pair ->
            if (pair.isEmpty()) return@filter false
            val key = pair.substringBefore('=').lowercase()
            !(key.startsWith("utm_") || key in trackingParams || (stripSi && key == "si"))
        }
        if (kept.size == pairs.size) return url
        val query = if (kept.isEmpty()) "" else "?" + kept.joinToString("&")
        return base + query + fragment
    }

    private fun isGoogleHost(host: String): Boolean {
        val h = host.removePrefix("www.")
        val rest = h.removePrefix("google.")
        if (rest == h) return false
        val labels = rest.split('.')
        return when (labels.size) {
            1 -> labels[0].length in 2..3 && labels[0].all { it in 'a'..'z' }
            2 -> labels[0] in setOf("co", "com") && labels[1].length == 2 && labels[1].all { it in 'a'..'z' }
            else -> false
        }
    }

    private fun looksLikePublicSuffix(domain: String): Boolean {
        val labels = domain.split('.')
        return labels.size == 1 || (
            labels.size == 2 && labels[1].length == 2 &&
                labels[0] in setOf("co", "com", "net", "org", "gov", "edu", "ac", "or", "ne", "go", "gob", "nic", "mil")
            )
    }

    /** Google AMP viewer links and `amp.` subdomains to the canonical page, else null. */
    fun resolveAmp(url: String): String? {
        val host = Hosts.hostOf(url) ?: return null
        val schemeEnd = url.indexOf("://") + 3
        val pathStart = url.indexOfAny(charArrayOf('/', '?', '#'), schemeEnd).let { if (it < 0) url.length else it }
        val pathAndMore = url.substring(pathStart)
        if (isGoogleHost(host) && pathAndMore.startsWith("/amp/")) {
            val rest = pathAndMore.removePrefix("/amp/")
            val target = if (rest.startsWith("s/")) "https://" + rest.removePrefix("s/") else "http://$rest"
            val decodedHost = Hosts.hostOf(target) ?: return null
            if (!decodedHost.contains('.')) return null
            return try {
                URLDecoder.decode(target.substringBefore('?'), "UTF-8").let { decoded ->
                    if (decoded.any { it.isWhitespace() }) null else target
                }
            } catch (_: IllegalArgumentException) {
                null
            }
        }
        if (host.startsWith("amp.")) {
            val root = host.removePrefix("amp.")
            if (root.contains('.') && !looksLikePublicSuffix(root)) {
                val authorityStart = url.indexOf(host, schemeEnd, ignoreCase = true)
                if (authorityStart < 0) return null
                return url.substring(0, authorityStart) + root + url.substring(authorityStart + host.length)
            }
        }
        return null
    }
}

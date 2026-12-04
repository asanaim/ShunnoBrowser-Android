package io.github.asanaim.shunno.core

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress

/** Host name helpers. Pure Kotlin so they run in JVM unit tests. */
object Hosts {

    /**
     * Lower case host of an absolute URL, without brackets, port, user info or trailing dot.
     * Returns null for URLs without an authority (about:, data:, javascript:).
     */
    fun hostOf(url: String): String? {
        val schemeEnd = url.indexOf("://")
        if (schemeEnd <= 0) return null
        var start = schemeEnd + 3
        var end = url.length
        for (i in start until url.length) {
            val c = url[i]
            if (c == '/' || c == '?' || c == '#') {
                end = i
                break
            }
        }
        val at = url.lastIndexOf('@', end - 1)
        if (at >= start) start = at + 1
        if (start >= end) return null
        val authority = url.substring(start, end)
        val host = if (authority.startsWith("[")) {
            val close = authority.indexOf(']')
            if (close < 0) return null
            authority.substring(1, close)
        } else {
            val colon = authority.indexOf(':')
            if (colon >= 0) authority.substring(0, colon) else authority
        }
        val cleaned = host.trimEnd('.').lowercase()
        return cleaned.ifEmpty { null }
    }

    fun schemeOf(url: String): String? {
        val colon = url.indexOf(':')
        if (colon <= 0) return null
        val scheme = url.substring(0, colon)
        if (!scheme[0].isLetter()) return null
        if (!scheme.all { it.isLetterOrDigit() || it == '+' || it == '-' || it == '.' }) return null
        return scheme.lowercase()
    }

    /**
     * An absolute http or https URL with a host and no whitespace or control character. A URL from a
     * page that contains a line break could otherwise carry a second URL past host checks that look
     * only at the first host (`https://public/a\nhttp://192.168.1.1/x`).
     */
    fun isHttpUrl(url: String): Boolean {
        val s = schemeOf(url)
        return (s == "http" || s == "https") && !url.any { it.code <= 0x20 || it.code == 0x7f } && hostOf(url) != null
    }

    /**
     * May a download, probe or playlist fetch connect to [url]? Yes for a public host, when its name
     * is public and every address it resolves to is public (a public name pointing at the local
     * network is refused), and for [allowedLocalHost], the one local host the fetch started on (a
     * link the user opened, or a page on that host fetching its own file). Checked on every
     * redirect hop, so a public address cannot redirect into the local network. [resolve] returns
     * the addresses of a name, or an empty list when it cannot be resolved (the connection then
     * fails on its own).
     */
    fun mayConnect(url: String, allowedLocalHost: String?, resolve: (String) -> List<InetAddress> = ::resolveAll): Boolean {
        if (!isHttpUrl(url)) return false
        val host = hostOf(url) ?: return false
        if (allowedLocalHost != null && host == allowedLocalHost) return true
        if (!isPublicHost(host)) return false
        if (isIpLiteral(host)) return true
        return resolve(host).all { a ->
            when (a) {
                is Inet4Address -> isPublicV4(a.address)
                is Inet6Address -> isPublicV6(a.address)
                else -> false
            }
        }
    }

    fun resolveAll(host: String): List<InetAddress> = try {
        InetAddress.getAllByName(host).toList()
    } catch (_: Exception) {
        emptyList()
    }

    /** The host a fetch may stay on although it is not public: the start URL's own host, if local. */
    fun localStartHost(url: String): String? = hostOf(url)?.takeIf { !isPublicHost(it) }

    private val twoLevelSuffixes = setOf(
        "co", "com", "net", "org", "gov", "edu", "ac", "or", "ne", "go", "gob", "nic", "mil",
    )

    /**
     * Approximate registrable domain (eTLD+1) without a public suffix list: the last two labels, or
     * three when the second level is a common generic label under a two letter country code
     * (`example.com.bd`, `example.co.uk`). IP literals are returned unchanged.
     */
    fun registrableDomain(host: String): String {
        if (isIpLiteral(host)) return host
        val labels = host.split('.')
        if (labels.size <= 2) return host
        val tld = labels[labels.size - 1]
        val sld = labels[labels.size - 2]
        val take = if (tld.length == 2 && sld in twoLevelSuffixes) 3 else 2
        return labels.takeLast(take).joinToString(".")
    }

    fun isThirdParty(requestHost: String, pageHost: String?): Boolean? {
        if (pageHost == null) return null
        return registrableDomain(requestHost) != registrableDomain(pageHost)
    }

    /** Host and each parent domain: `a.b.example.com`, `b.example.com`, `example.com`, `com`. */
    inline fun forEachSuffix(host: String, action: (String) -> Boolean) {
        var h = host
        while (true) {
            if (action(h)) return
            val dot = h.indexOf('.')
            if (dot < 0) return
            h = h.substring(dot + 1)
        }
    }

    fun isIpLiteral(host: String): Boolean = parseIpv4(host) != null || host.contains(':')

    fun parseIpv4(host: String): ByteArray? {
        val parts = host.split('.')
        if (parts.size != 4) return null
        val out = ByteArray(4)
        for ((i, p) in parts.withIndex()) {
            // Leading zeros are refused: the system resolver reads "012" as octal (10), so a host
            // like 012.0.0.1 would pass as public 12.0.0.1 yet connect to 10.0.0.1.
            if (p.isEmpty() || p.length > 3 || !p.all { it in '0'..'9' } || (p.length > 1 && p[0] == '0')) return null
            val v = p.toInt()
            if (v > 255) return null
            out[i] = v.toByte()
        }
        return out
    }

    /** A name that should resolve on the public internet (not localhost, LAN or single label). */
    fun isPublicDomain(host: String): Boolean {
        val d = host.trimEnd('.').lowercase()
        return !(
            d.isEmpty() || d == "localhost" || d.endsWith(".localhost") || d.endsWith(".local") ||
                d.endsWith(".internal") || d.endsWith(".lan") || d.endsWith(".home.arpa") ||
                !d.contains('.') || looksNumeric(d)
            )
    }

    /**
     * A name the system resolver may read as an IPv4 address in another form: octal or hex parts
     * (0177.0.0.1, 0x7f.1), shortened forms (127.1) or a single number (2130706433). No real
     * domain ends in a number, so these are never public.
     */
    private fun looksNumeric(d: String): Boolean {
        val last = d.substringAfterLast('.')
        return last.isNotEmpty() && (last.all { it in '0'..'9' } || (last.startsWith("0x") && last.drop(2).all { it in '0'..'9' || it in 'a'..'f' }))
    }

    /** Public unicast IPv4 or IPv6 address, including IPv4 embedded in IPv6. */
    fun isPublicIp(host: String): Boolean {
        val v4 = parseIpv4(host)
        if (v4 != null) return isPublicV4(v4)
        if (!host.contains(':')) return false
        if (!host.all { it.isLetterOrDigit() || it == ':' || it == '.' || it == '%' }) return false
        val addr = try {
            InetAddress.getByName(host)
        } catch (_: Exception) {
            return false
        }
        return when (addr) {
            is Inet4Address -> isPublicV4(addr.address)
            is Inet6Address -> isPublicV6(addr.address)
            else -> false
        }
    }

    private fun isPublicV4(o: ByteArray): Boolean {
        val a = o[0].toInt() and 0xff
        val b = o[1].toInt() and 0xff
        val c = o[2].toInt() and 0xff
        return !(
            a == 0 || a == 10 || a == 127 || a >= 224 ||
                (a == 100 && b in 64..127) ||
                (a == 169 && b == 254) ||
                (a == 172 && b in 16..31) ||
                (a == 192 && b == 168) ||
                (a == 192 && b == 0 && (c == 0 || c == 2)) ||
                (a == 198 && (b == 18 || b == 19)) ||
                (a == 198 && b == 51 && c == 100) ||
                (a == 203 && b == 0 && c == 113)
            )
    }

    private fun isPublicV6(o: ByteArray): Boolean {
        val w0 = ((o[0].toInt() and 0xff) shl 8) or (o[1].toInt() and 0xff)
        val allZeroPrefix = (0 until 10).all { o[it].toInt() == 0 }
        // Loopback and unspecified.
        if ((0 until 15).all { o[it].toInt() == 0 }) return false
        // IPv4 mapped ::ffff:a.b.c.d and compatible ::a.b.c.d.
        if (allZeroPrefix && ((o[10].toInt() == -1 && o[11].toInt() == -1) || (o[10].toInt() == 0 && o[11].toInt() == 0))) {
            return isPublicV4(o.copyOfRange(12, 16))
        }
        // NAT64 64:ff9b::/96.
        if (w0 == 0x0064 && (o[2].toInt() and 0xff) == 0xff && (o[3].toInt() and 0xff) == 0x9b) {
            return isPublicV4(o.copyOfRange(12, 16))
        }
        // 6to4 2002::/16 embeds the IPv4 address in bytes 2..5.
        if (w0 == 0x2002) return isPublicV4(o.copyOfRange(2, 6))
        // Teredo 2001:0::/32 embeds the client IPv4 inverted in the last 4 bytes.
        if (w0 == 0x2001 && o[2].toInt() == 0 && o[3].toInt() == 0) {
            val inv = ByteArray(4) { (o[12 + it].toInt() xor 0xff).toByte() }
            return isPublicV4(inv)
        }
        return when {
            (w0 and 0xfe00) == 0xfc00 -> false // unique local fc00::/7
            (w0 and 0xffc0) == 0xfe80 -> false // link local fe80::/10
            (w0 and 0xff00) == 0xff00 -> false // multicast
            w0 == 0x2001 && ((o[2].toInt() and 0xff) shl 8 or (o[3].toInt() and 0xff)) == 0x0db8 -> false // documentation
            else -> true
        }
    }

    fun isPublicHost(host: String): Boolean =
        if (isIpLiteral(host)) isPublicIp(host) else isPublicDomain(host)
}

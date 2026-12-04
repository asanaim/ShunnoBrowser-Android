package io.github.asanaim.shunno.core.filter

/**
 * Parses Adblock Plus / uBlock Origin filter text into a [FilterEngine.Builder]. Only the subset
 * documented in docs/PRODUCT_DEFINITION.md section 5 is accepted; everything else is counted in
 * [FilterStats] and skipped, so an unsupported rule can never be half applied.
 */
object FilterParser {

    private val typeOptions = setOf(
        "script", "image", "stylesheet", "css", "object", "xmlhttprequest", "xhr", "subdocument",
        "frame", "ping", "media", "font", "other", "websocket", "webrtc", "beacon", "all",
    )

    private val narrowTypes = setOf("ping", "beacon", "websocket", "webrtc", "font", "media", "object", "other")

    private val proceduralMarkers = listOf(
        ":has-text(", ":-abp-", ":style(", ":remove(", ":matches-css", ":xpath(", ":upward(",
        ":min-text-length(", ":watch-attr(", ":matches-path(", ":matches-attr(", ":others(",
        ":contains(", ":nth-ancestor(", ":remove-attr(", ":remove-class(", ":if(", ":if-not(",
    )

    private val hostOnly = Regex("^[a-z0-9-]+(?:\\.[a-z0-9-]+)+$")

    fun parse(text: String, into: FilterEngine.Builder, stats: FilterStats) {
        text.lineSequence().forEach { parseLine(it, into, stats) }
    }

    fun parseLine(raw: String, into: FilterEngine.Builder, stats: FilterStats) {
        val line = raw.trim()
        val cosmeticStart = line.startsWith("##") || line.startsWith("#@#") || line.startsWith("#?#") || line.startsWith("#$#")
        if (line.isEmpty() || line.startsWith("!") || line.startsWith("[") || (line.startsWith("#") && !cosmeticStart)) return
        stats.total++
        if (parseHostsLine(line, into)) {
            stats.network++
            return
        }
        val cosmeticIdx = findCosmeticSeparator(line)
        if (cosmeticIdx >= 0) {
            if (parseCosmetic(line, cosmeticIdx, into)) stats.cosmetic++ else stats.unsupported++
            return
        }
        if (parseNetwork(line.lowercase(), into)) stats.network++ else stats.unsupported++
    }

    /** `0.0.0.0 host`, `127.0.0.1 host`, `::1 host` (hosts file format). */
    private fun parseHostsLine(line: String, into: FilterEngine.Builder): Boolean {
        val parts = line.split(Regex("\\s+"))
        if (parts.size < 2) return false
        if (parts[0] != "0.0.0.0" && parts[0] != "127.0.0.1" && parts[0] != "::1" && parts[0] != "::") return false
        val host = parts[1].lowercase().trimEnd('.')
        if (host == "localhost" || host == "0.0.0.0" || host.endsWith(".localdomain") || !hostOnly.matches(host)) return true
        into.addBlockedHost(host)
        return true
    }

    private fun findCosmeticSeparator(line: String): Int {
        val idx = line.indexOf('#')
        if (idx < 0) return -1
        // A network rule may legitimately contain '#' only after a path ('/page#x' is rare); the
        // cosmetic forms are ##, #@#, #?#, #$#, #%#.
        return if (idx + 1 < line.length && line[idx + 1] in "#@?$%") idx else -1
    }

    private fun parseCosmetic(line: String, idx: Int, into: FilterEngine.Builder): Boolean {
        val domainsPart = line.substring(0, idx)
        val rest = line.substring(idx)
        val exception = rest.startsWith("#@#")
        if (!rest.startsWith("##") && !exception) return false
        val selector = rest.substring(if (exception) 3 else 2).trim()
        if (selector.startsWith("+js(")) return parseScriptlet(domainsPart, selector, exception, into)
        if (selector.startsWith("^")) return false
        if (!isSafeSelector(selector)) return false
        if (exception) {
            // site#@#selector (or #@#selector everywhere): unhides what a hiding rule would hide.
            if (domainsPart.isEmpty()) {
                into.addCosmeticException("", selector)
                return true
            }
            val hosts = domainsPart.lowercase().split(',').map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("~") && hostOnly.matches(it) }
            if (hosts.isEmpty()) return false
            hosts.forEach { into.addCosmeticException(it, selector) }
            return true
        }
        if (domainsPart.isEmpty()) {
            // Generic hiding is indexed by the leading class or id, so a page only receives the
            // selectors for names it actually uses (the page reports its classes and ids).
            val key = genericKey(selector) ?: return false
            into.addGenericCosmetic(key, selector)
            return true
        }
        val domains = domainsPart.lowercase().split(',').map { it.trim() }
        val positive = domains.filter { it.isNotEmpty() && !it.startsWith("~") }
        if (positive.isEmpty()) return false
        // Wildcard TLD entries (example.*) are not supported.
        val usable = positive.filter { !it.contains('*') && hostOnly.matches(it) }
        if (usable.isEmpty()) return false
        usable.forEach { into.addCosmetic(it, selector) }
        // example.com,~shop.example.com##.ad: the excluded subdomain keeps the element.
        domains.filter { it.startsWith("~") }.map { it.substring(1) }.filter { hostOnly.matches(it) }.forEach { into.addCosmeticException(it, selector) }
        return true
    }

    /** `site##+js(...)`, `~site` exclusions and `site#@#+js(...)` exceptions. Generic rules are skipped. */
    private fun parseScriptlet(domainsPart: String, selector: String, exception: Boolean, into: FilterEngine.Builder): Boolean {
        val lib = into.scriptletLibrary ?: return false
        if (domainsPart.isEmpty()) return false
        val domains = domainsPart.lowercase().split(',').map { it.trim() }.filter { it.isNotEmpty() }
        if (domains.any { it.contains('*') || !hostOnly.matches(it.removePrefix("~")) }) return false
        val positive = domains.filter { !it.startsWith("~") }
        val negative = domains.filter { it.startsWith("~") }.map { it.substring(1) }
        if (exception) {
            val call = if (Scriptlets.isEmptyCall(selector)) "" else Scriptlets.parseCall(selector, lib) ?: return false
            if (positive.isEmpty()) return false
            positive.forEach { into.addScriptletException(it, call) }
            return true
        }
        val call = Scriptlets.parseCall(selector, lib) ?: return false
        if (positive.isEmpty()) return false
        positive.forEach { into.addScriptlet(it, call) }
        negative.forEach { into.addScriptletException(it, call) }
        return true
    }

    private val leadingName = Regex("^([.#])([A-Za-z_-][A-Za-z0-9_-]*)")

    /** `c:name` or `i:name` for a selector that starts with a class or id, else null. */
    fun genericKey(selector: String): String? {
        val m = leadingName.find(selector) ?: return null
        return (if (m.groupValues[1] == ".") "c:" else "i:") + m.groupValues[2]
    }

    /** A selector that can be placed in a style sheet as `selector{display:none!important}`. */
    fun isSafeSelector(selector: String): Boolean {
        if (selector.isEmpty() || selector.length > 1000) return false
        if (selector.any { it == '{' || it == '}' || it == '<' || it.code < 0x20 }) return false
        if (selector.contains("/*") || selector.contains("*/")) return false
        if (selector.startsWith("+js") || selector.startsWith("^")) return false
        val lower = selector.lowercase()
        if (proceduralMarkers.any { lower.contains(it) }) return false
        return true
    }

    private fun parseNetwork(line0: String, into: FilterEngine.Builder): Boolean {
        var line = line0
        val exception = line.startsWith("@@")
        if (exception) line = line.substring(2)
        if (line.startsWith("/") && line.endsWith("/") && line.length > 2) return false // regex rule
        var thirdParty: Boolean? = null
        val include = ArrayList<String>()
        val exclude = ArrayList<String>()
        var important = false
        var types = 0
        var negatedTypes = 0
        var unenforceable = 0
        val dollar = findOptionsSeparator(line)
        if (dollar >= 0) {
            val options = line.substring(dollar + 1).split(',')
            line = line.substring(0, dollar)
            for (opt in options) {
                val o = opt.trim()
                when {
                    o == "third-party" || o == "3p" -> thirdParty = true
                    o == "~third-party" || o == "1p" || o == "first-party" -> thirdParty = false
                    o == "important" -> important = true
                    o.startsWith("domain=") || o.startsWith("from=") -> {
                        val list = o.substringAfter('=').split('|')
                        for (d in list) {
                            if (d.isEmpty()) continue
                            if (d.contains('*')) return false
                            if (d.startsWith("~")) exclude.add(d.substring(1)) else include.add(d)
                        }
                    }
                    o.removePrefix("~") in typeOptions -> {
                        // The request type is not known here (WebView gives none), so a type option
                        // cannot be enforced exactly. See the decision after this loop.
                        if (o.startsWith("~")) negatedTypes++ else {
                            types++
                            if (o in narrowTypes) unenforceable++
                        }
                    }
                    else -> return false
                }
            }
        }
        if (line.isEmpty() || line == "*" || line == "|" || line == "||") return false
        // Type options: an exception limited to some types would allow every type, so it is skipped.
        // A block rule limited only to types that are rare and not ads (ping, beacon, websocket,
        // webrtc, font, media, object, other) would block every type of that address, so it is
        // skipped too. Other typed block rules (script, image, frame, xhr, css) apply to all types,
        // which over-blocks only resources of an address the list already treats as an ad server.
        if (exception && (types > 0 || negatedTypes > 0)) return false
        if (!exception && types > 0 && types == unenforceable) return false
        val rule = toRule(line, thirdParty, include, exclude, important)
        // Host anchored rules: ||host^ or ||host/path.
        if (line.startsWith("||")) {
            val body = line.substring(2)
            val hostEnd = body.indexOfFirst { it == '/' || it == '^' || it == '*' || it == '|' || it == ':' || it == '?' }
            val host = if (hostEnd < 0) body else body.substring(0, hostEnd)
            val tail = if (hostEnd < 0) "" else body.substring(hostEnd)
            val hostIsWhole = hostOnly.matches(host)
            if (hostIsWhole && (tail.isEmpty() || tail == "^" || tail == "^|")) {
                val simple = thirdParty == null && include.isEmpty() && exclude.isEmpty()
                if (simple) {
                    if (exception) into.addAllowedHost(host) else into.addBlockedHost(host, important)
                } else {
                    into.addHostRule(host, NetworkRule(null, thirdParty, include.toTypedArray(), exclude.toTypedArray(), important), exception)
                }
                return true
            }
            if (hostIsWhole && (tail.startsWith("/") || tail.startsWith("^"))) {
                into.addHostRule(host, rule, exception)
                return true
            }
        }
        into.addTokenRule(bestToken(line), rule, exception)
        return true
    }

    private fun findOptionsSeparator(line: String): Int {
        val idx = line.lastIndexOf('$')
        if (idx < 0) return -1
        val opts = line.substring(idx + 1)
        return if (opts.isNotEmpty() && opts.all { it.isLetterOrDigit() || it in "~=|.,-_*" }) idx else -1
    }

    private fun toRule(pattern: String, thirdParty: Boolean?, include: List<String>, exclude: List<String>, important: Boolean) =
        NetworkRule(toRegexSource(pattern), thirdParty, include.toTypedArray(), exclude.toTypedArray(), important)

    /** Adblock Plus pattern to a Java regex source. Input is already lower case. */
    fun toRegexSource(pattern: String): String {
        var p = pattern
        val sb = StringBuilder()
        when {
            p.startsWith("||") -> {
                sb.append("^[a-z][a-z0-9+.-]*://(?:[^/?#@]*@)?(?:[^/?#:]*\\.)?")
                p = p.substring(2)
            }
            p.startsWith("|") -> {
                sb.append('^')
                p = p.substring(1)
            }
        }
        val endAnchor = p.endsWith("|")
        if (endAnchor) p = p.dropLast(1)
        p = p.trimStart('*')
        if (!endAnchor) p = p.trimEnd('*')
        for (c in p) {
            when (c) {
                '*' -> sb.append(".*")
                '^' -> sb.append("(?:[^a-z0-9_.%-]|$)")
                '\\', '.', '+', '?', '(', ')', '[', ']', '{', '}', '$', '|' -> sb.append('\\').append(c)
                else -> sb.append(c)
            }
        }
        if (endAnchor) sb.append('$')
        return sb.toString()
    }

    private val commonTokens = setOf("http", "https", "www", "com", "net", "org", "html", "php", "js")

    /**
     * The longest literal token in the pattern that must appear as a complete token of any URL the
     * pattern matches, or "" when none is safe to use (the rule then goes to the scan bucket).
     */
    fun bestToken(pattern: String): String {
        val p = pattern.removePrefix("||").removePrefix("|")
        var best = ""
        var i = 0
        while (i < p.length) {
            if (!isTokenChar(p[i])) {
                i++
                continue
            }
            val start = i
            while (i < p.length && isTokenChar(p[i])) i++
            val token = p.substring(start, i)
            val before = if (start == 0) null else p[start - 1]
            val after = if (i >= p.length) null else p[i]
            val anchoredStart = start == 0 && pattern.startsWith("|")
            val boundedBefore = if (before == null) anchoredStart else before != '*'
            val boundedAfter = if (after == null) pattern.endsWith("|") else after != '*'
            if (boundedBefore && boundedAfter && token.length >= 2 && token !in commonTokens && token.length > best.length) {
                best = token
            }
        }
        return best
    }

    fun isTokenChar(c: Char): Boolean = c in 'a'..'z' || c in '0'..'9' || c == '%'
}

class FilterStats {
    var total = 0
    var network = 0
    var cosmetic = 0
    var unsupported = 0

    operator fun plusAssign(o: FilterStats) {
        total += o.total
        network += o.network
        cosmetic += o.cosmetic
        unsupported += o.unsupported
    }
}

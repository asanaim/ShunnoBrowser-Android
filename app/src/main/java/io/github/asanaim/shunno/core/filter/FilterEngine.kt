package io.github.asanaim.shunno.core.filter

import io.github.asanaim.shunno.core.Hosts
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.CRC32

/**
 * Immutable, thread safe network and cosmetic filter engine.
 *
 * Plain `||host^` rules (the large majority of EasyList and EasyPrivacy) are stored as sorted
 * 64 bit hashes, about 8 bytes per rule, and found by walking the request host's parent domains.
 * Other rules are indexed by host or by their longest literal token; only candidates whose index
 * key appears in the request are evaluated.
 */
class FilterEngine private constructor(
    private val blockedHosts: LongArray,
    private val importantHosts: LongArray,
    private val allowedHosts: LongArray,
    private val hostRules: Map<String, Array<NetworkRule>>,
    private val tokenRules: Map<String, Array<NetworkRule>>,
    private val scanRules: Array<NetworkRule>,
    private val exHostRules: Map<String, Array<NetworkRule>>,
    private val exTokenRules: Map<String, Array<NetworkRule>>,
    private val exScanRules: Array<NetworkRule>,
    private val cosmetic: Map<String, Array<String>>,
    private val genericCosmetic: Map<String, Array<String>>,
    private val cosmeticExceptions: Map<String, Array<String>>,
    private val scriptlets: Map<String, Array<String>>,
    private val scriptletExceptions: Map<String, Array<String>>,
    val ruleCount: Int,
) {

    /**
     * True when a subresource request to [url] must be blocked. [pageHost] is the host of the
     * top level document, or null when unknown.
     */
    fun shouldBlock(url: String, pageHost: String?): Boolean {
        val host = Hosts.hostOf(url) ?: return false
        val lower = url.lowercase()
        val thirdParty = Hosts.isThirdParty(host, pageHost)
        var important = false
        var blocked = false
        Hosts.forEachSuffix(host) { suffix ->
            val h = hash(suffix)
            if (importantHosts.binarySearch(h) >= 0) {
                important = true
                blocked = true
                return@forEachSuffix true
            }
            if (!blocked && blockedHosts.binarySearch(h) >= 0) blocked = true
            hostRules[suffix]?.forEach { r ->
                if (r.matches(lower, thirdParty, pageHost)) {
                    blocked = true
                    if (r.important) {
                        important = true
                        return@forEachSuffix true
                    }
                }
            }
            false
        }
        if (!blocked) blocked = matchTokens(lower, tokenRules, scanRules, thirdParty, pageHost)
        if (!blocked || important) return blocked
        return !isExcepted(lower, host, thirdParty, pageHost)
    }

    private fun isExcepted(lower: String, host: String, thirdParty: Boolean?, pageHost: String?): Boolean {
        var allowed = false
        Hosts.forEachSuffix(host) { suffix ->
            if (allowedHosts.binarySearch(hash(suffix)) >= 0) {
                allowed = true
                return@forEachSuffix true
            }
            if (exHostRules[suffix]?.any { it.matches(lower, thirdParty, pageHost) } == true) {
                allowed = true
                return@forEachSuffix true
            }
            false
        }
        return allowed || matchTokens(lower, exTokenRules, exScanRules, thirdParty, pageHost)
    }

    private fun matchTokens(
        lower: String,
        index: Map<String, Array<NetworkRule>>,
        scan: Array<NetworkRule>,
        thirdParty: Boolean?,
        pageHost: String?,
    ): Boolean {
        if (index.isNotEmpty()) {
            var i = 0
            val n = lower.length
            while (i < n) {
                if (!FilterParser.isTokenChar(lower[i])) {
                    i++
                    continue
                }
                val start = i
                while (i < n && FilterParser.isTokenChar(lower[i])) i++
                if (i - start >= 2) {
                    val rules = index[lower.substring(start, i)]
                    if (rules != null && rules.any { it.matches(lower, thirdParty, pageHost) }) return true
                }
            }
        }
        return scan.any { it.matches(lower, thirdParty, pageHost) }
    }

    /** Element hiding selectors for a page host, at most [limit]. */
    fun cosmeticSelectors(pageHost: String, limit: Int = 2000): List<String> {
        val out = ArrayList<String>()
        Hosts.forEachSuffix(pageHost) { suffix ->
            cosmetic[suffix]?.let { list ->
                for (s in list) {
                    if (out.size >= limit) return@forEachSuffix true
                    out.add(s)
                }
            }
            false
        }
        return out
    }

    /**
     * Style sheet text for a page: its site specific hiding rules plus the generic rules keyed by the
     * class and id names the page reports. Page input only narrows which list rules apply; at most
     * [limit] selectors.
     */
    fun cosmeticCss(pageHost: String, classes: Collection<String>, ids: Collection<String>, limit: Int = 4000): String {
        val out = LinkedHashSet<String>()
        for (s in cosmeticSelectors(pageHost, limit)) out.add(s)
        fun take(key: String) {
            genericCosmetic[key]?.forEach { if (out.size < limit) out.add(it) }
        }
        for (c in classes) if (out.size < limit) take("c:$c")
        for (i in ids) if (out.size < limit) take("i:$i")
        if (out.isNotEmpty() && cosmeticExceptions.isNotEmpty()) {
            cosmeticExceptions[""]?.forEach { out.remove(it) }
            Hosts.forEachSuffix(pageHost) { suffix ->
                cosmeticExceptions[suffix]?.forEach { out.remove(it) }
                false
            }
        }
        if (out.isEmpty()) return ""
        return out.joinToString("\n") { "$it{display:none!important}" }
    }

    /**
     * Scriptlet calls (see [Scriptlets.parseCall]) for a page host and its parent domains, minus the
     * exceptions of the same hosts (an empty exception removes all).
     */
    fun scriptletCalls(pageHost: String): List<String> {
        if (scriptlets.isEmpty()) return emptyList()
        val calls = LinkedHashSet<String>()
        val except = HashSet<String>()
        Hosts.forEachSuffix(pageHost) { suffix ->
            scriptlets[suffix]?.let { calls.addAll(it) }
            scriptletExceptions[suffix]?.let { except.addAll(it) }
            false
        }
        if ("" in except) return emptyList()
        calls.removeAll(except)
        return calls.toList()
    }

    class Builder(val scriptletLibrary: Scriptlets.Library? = null) {
        private val blocked = HashSet<Long>()
        private val important = HashSet<Long>()
        private val allowed = HashSet<Long>()
        private val hostRules = HashMap<String, MutableList<NetworkRule>>()
        private val tokenRules = HashMap<String, MutableList<NetworkRule>>()
        private val scanRules = ArrayList<NetworkRule>()
        private val exHostRules = HashMap<String, MutableList<NetworkRule>>()
        private val exTokenRules = HashMap<String, MutableList<NetworkRule>>()
        private val exScanRules = ArrayList<NetworkRule>()
        private val cosmetic = HashMap<String, LinkedHashSet<String>>()
        private val generic = HashMap<String, LinkedHashSet<String>>()
        private var count = 0

        fun addBlockedHost(host: String, isImportant: Boolean = false) {
            count++
            if (isImportant) important.add(hash(host)) else blocked.add(hash(host))
        }

        fun addAllowedHost(host: String) {
            count++
            allowed.add(hash(host))
        }

        fun addHostRule(host: String, rule: NetworkRule, exception: Boolean) {
            count++
            (if (exception) exHostRules else hostRules).getOrPut(host) { ArrayList(1) }.add(rule)
        }

        fun addTokenRule(token: String, rule: NetworkRule, exception: Boolean) {
            count++
            if (token.isEmpty()) {
                (if (exception) exScanRules else scanRules).add(rule)
            } else {
                (if (exception) exTokenRules else tokenRules).getOrPut(token) { ArrayList(1) }.add(rule)
            }
        }

        fun addCosmetic(host: String, selector: String) {
            count++
            cosmetic.getOrPut(host) { LinkedHashSet() }.add(selector)
        }

        private val cosmeticEx = HashMap<String, LinkedHashSet<String>>()
        private val scripts = HashMap<String, LinkedHashSet<String>>()
        private val scriptEx = HashMap<String, LinkedHashSet<String>>()

        fun addCosmeticException(host: String, selector: String) {
            count++
            cosmeticEx.getOrPut(host) { LinkedHashSet() }.add(selector)
        }

        fun addScriptlet(host: String, call: String) {
            count++
            scripts.getOrPut(host) { LinkedHashSet() }.add(call)
        }

        fun addScriptletException(host: String, call: String) {
            scriptEx.getOrPut(host) { LinkedHashSet() }.add(call)
        }

        fun addGenericCosmetic(key: String, selector: String) {
            count++
            generic.getOrPut(key) { LinkedHashSet() }.add(selector)
        }

        fun build(): FilterEngine = FilterEngine(
            blocked.toLongArray().also { it.sort() },
            important.toLongArray().also { it.sort() },
            allowed.toLongArray().also { it.sort() },
            hostRules.mapValues { it.value.toTypedArray() },
            tokenRules.mapValues { it.value.toTypedArray() },
            scanRules.toTypedArray(),
            exHostRules.mapValues { it.value.toTypedArray() },
            exTokenRules.mapValues { it.value.toTypedArray() },
            exScanRules.toTypedArray(),
            cosmetic.mapValues { it.value.toTypedArray() },
            generic.mapValues { it.value.toTypedArray() },
            cosmeticEx.mapValues { it.value.toTypedArray() },
            scripts.mapValues { it.value.toTypedArray() },
            scriptEx.mapValues { it.value.toTypedArray() },
            count,
        )
    }

    /**
     * Writes the engine as a compact binary cache: magic, format version, [key], CRC32 of the body,
     * body. [read] rejects a file whose key or checksum does not match, so a damaged or stale
     * cache is rebuilt from the list text instead of being trusted.
     */
    fun write(out: OutputStream, key: String) {
        val bodyBuf = java.io.ByteArrayOutputStream(1 shl 20)
        DataOutputStream(bodyBuf).use { d ->
            writeLongs(d, blockedHosts)
            writeLongs(d, importantHosts)
            writeLongs(d, allowedHosts)
            writeRuleMap(d, hostRules)
            writeRuleMap(d, tokenRules)
            writeRules(d, scanRules)
            writeRuleMap(d, exHostRules)
            writeRuleMap(d, exTokenRules)
            writeRules(d, exScanRules)
            writeSelectorMap(d, cosmetic)
            writeSelectorMap(d, genericCosmetic)
            writeSelectorMap(d, cosmeticExceptions)
            writeSelectorMap(d, scriptlets)
            writeSelectorMap(d, scriptletExceptions)
            d.writeInt(ruleCount)
        }
        val body = bodyBuf.toByteArray()
        val crc = CRC32().apply { update(body) }.value
        val d = DataOutputStream(out)
        d.writeInt(MAGIC)
        d.writeInt(FORMAT)
        d.writeUTF(key)
        d.writeLong(crc)
        d.writeInt(body.size)
        d.write(body)
        d.flush()
    }

    companion object {
        private const val MAGIC = 0x53484e46 // "SHNF"
        private const val FORMAT = 3
        private const val MAX_CACHE_BYTES = 64 * 1024 * 1024

        val EMPTY: FilterEngine = Builder().build()

        /** FNV-1a 64 over UTF-16 code units. Collisions at 10^5 entries: about 10^-9. */
        fun hash(s: String): Long {
            var h = -0x340d631b7bdddcdbL
            for (c in s) {
                h = h xor c.code.toLong()
                h *= 0x100000001b3L
            }
            return h
        }

        fun read(input: InputStream, expectedKey: String): FilterEngine? = try {
            val d = DataInputStream(input)
            if (d.readInt() != MAGIC || d.readInt() != FORMAT) {
                null
            } else if (d.readUTF() != expectedKey) {
                null
            } else {
                val crc = d.readLong()
                val size = d.readInt()
                if (size !in 0..MAX_CACHE_BYTES) throw IOException("cache size")
                val body = ByteArray(size).also { d.readFully(it) }
                if (CRC32().apply { update(body) }.value != crc) null else readBody(DataInputStream(body.inputStream()))
            }
        } catch (_: IOException) {
            null
        }

        private fun readBody(d: DataInputStream): FilterEngine {
            val blocked = readLongs(d)
            val important = readLongs(d)
            val allowed = readLongs(d)
            val hostRules = readRuleMap(d)
            val tokenRules = readRuleMap(d)
            val scan = readRules(d)
            val exHost = readRuleMap(d)
            val exToken = readRuleMap(d)
            val exScan = readRules(d)
            val cosmetic = readSelectorMap(d)
            val generic = readSelectorMap(d)
            val cosmeticEx = readSelectorMap(d)
            val scripts = readSelectorMap(d)
            val scriptEx = readSelectorMap(d)
            val count = d.readInt()
            return FilterEngine(blocked, important, allowed, hostRules, tokenRules, scan, exHost, exToken, exScan, cosmetic, generic, cosmeticEx, scripts, scriptEx, count)
        }

        private fun writeSelectorMap(d: DataOutputStream, m: Map<String, Array<String>>) {
            d.writeInt(m.size)
            for ((k, sels) in m) {
                d.writeUTF(k)
                d.writeInt(sels.size)
                sels.forEach { d.writeUTF(it) }
            }
        }

        private fun readSelectorMap(d: DataInputStream): Map<String, Array<String>> {
            val n = d.readInt()
            if (n < 0 || n > 10_000_000) throw IOException("bad length")
            val m = HashMap<String, Array<String>>(n * 2)
            repeat(n) {
                val k = d.readUTF()
                val c = d.readInt()
                if (c < 0 || c > 1_000_000) throw IOException("bad length")
                m[k] = Array(c) { d.readUTF() }
            }
            return m
        }

        private fun writeLongs(d: DataOutputStream, a: LongArray) {
            d.writeInt(a.size)
            a.forEach { d.writeLong(it) }
        }

        private fun readLongs(d: DataInputStream): LongArray {
            val n = d.readInt()
            if (n < 0 || n > 10_000_000) throw IOException("bad length")
            return LongArray(n) { d.readLong() }
        }

        private fun writeRuleMap(d: DataOutputStream, m: Map<String, Array<NetworkRule>>) {
            d.writeInt(m.size)
            for ((k, v) in m) {
                d.writeUTF(k)
                writeRules(d, v)
            }
        }

        private fun readRuleMap(d: DataInputStream): Map<String, Array<NetworkRule>> {
            val n = d.readInt()
            if (n < 0 || n > 10_000_000) throw IOException("bad length")
            val m = HashMap<String, Array<NetworkRule>>(n * 2)
            repeat(n) { m[d.readUTF()] = readRules(d) }
            return m
        }

        private fun writeRules(d: DataOutputStream, rules: Array<NetworkRule>) {
            d.writeInt(rules.size)
            for (r in rules) {
                d.writeBoolean(r.regexSource != null)
                r.regexSource?.let { d.writeUTF(it) }
                d.writeByte(
                    when (r.thirdParty) {
                        null -> 0
                        true -> 1
                        false -> 2
                    },
                )
                d.writeInt(r.includeDomains.size)
                r.includeDomains.forEach { d.writeUTF(it) }
                d.writeInt(r.excludeDomains.size)
                r.excludeDomains.forEach { d.writeUTF(it) }
                d.writeBoolean(r.important)
            }
        }

        private fun readRules(d: DataInputStream): Array<NetworkRule> {
            val n = d.readInt()
            if (n < 0 || n > 10_000_000) throw IOException("bad length")
            return Array(n) {
                val src = if (d.readBoolean()) d.readUTF() else null
                val tp = when (d.readByte().toInt()) {
                    1 -> true
                    2 -> false
                    else -> null
                }
                val inc = Array(d.readInt()) { d.readUTF() }
                val exc = Array(d.readInt()) { d.readUTF() }
                NetworkRule(src, tp, inc, exc, d.readBoolean())
            }
        }
    }
}

package io.github.asanaim.shunno.core.filter

/**
 * One network rule after parsing. [regexSource] is null for rules that match on the host alone
 * (the host index already proves the match). The regex is compiled on first use so building an
 * engine of 100 000 rules stays fast.
 */
class NetworkRule(
    val regexSource: String?,
    /** null: any party. true: only third party requests. false: only first party requests. */
    val thirdParty: Boolean?,
    val includeDomains: Array<String>,
    val excludeDomains: Array<String>,
    val important: Boolean,
) {
    @Volatile private var compiled: Regex? = null

    private fun regex(): Regex? {
        val src = regexSource ?: return null
        return compiled ?: Regex(src).also { compiled = it }
    }

    fun matches(url: String, thirdPartyRequest: Boolean?, pageHost: String?): Boolean {
        if (thirdParty != null) {
            if (thirdPartyRequest == null || thirdPartyRequest != thirdParty) return false
        }
        if (includeDomains.isNotEmpty() || excludeDomains.isNotEmpty()) {
            if (pageHost == null) {
                if (includeDomains.isNotEmpty()) return false
            } else {
                if (excludeDomains.any { domainMatches(pageHost, it) }) return false
                if (includeDomains.isNotEmpty() && includeDomains.none { domainMatches(pageHost, it) }) return false
            }
        }
        val r = regex() ?: return true
        return r.containsMatchIn(url)
    }

    companion object {
        fun domainMatches(host: String, domain: String): Boolean =
            host == domain || (host.length > domain.length && host.endsWith(domain) && host[host.length - domain.length - 1] == '.')
    }
}

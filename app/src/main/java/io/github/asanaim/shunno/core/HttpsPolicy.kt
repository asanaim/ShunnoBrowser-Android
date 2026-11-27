package io.github.asanaim.shunno.core

import java.security.SecureRandom

/**
 * HTTPS-Only mode. Top level http:// navigations to public hosts are upgraded to https://.
 * When the secure version fails, or redirects back to http within [loopWindowMs], the browser
 * shows a warning page instead. Continuing over http needs a one time nonce, so a page cannot
 * strip HTTPS for a host by linking to a crafted URL. Exceptions last until the app process ends.
 *
 * Loopback, LAN, link local and single label hosts are never upgraded.
 */
class HttpsPolicy(
    private val clock: () -> Long = System::currentTimeMillis,
    private val random: SecureRandom = SecureRandom(),
    private val loopWindowMs: Long = 20_000,
) {
    sealed interface Decision {
        data object Allow : Decision
        data class Upgrade(val httpsUrl: String) : Decision
        data class Warn(val httpUrl: String) : Decision
    }

    @Volatile var enabled: Boolean = true

    private val lock = Any()
    private val allowedHosts = HashSet<String>()
    private val nonces = HashMap<String, String>() // nonce -> http url
    private val upgradedAt = HashMap<String, Long>() // host -> time we upgraded it

    fun decide(url: String): Decision {
        if (!enabled) return Decision.Allow
        if (Hosts.schemeOf(url) != "http") return Decision.Allow
        val host = Hosts.hostOf(url) ?: return Decision.Allow
        if (!Hosts.isPublicHost(host)) return Decision.Allow
        synchronized(lock) {
            if (host in allowedHosts) return Decision.Allow
            val last = upgradedAt[host]
            if (last != null && clock() - last < loopWindowMs) {
                // We upgraded this host moments ago and are now being sent back to http.
                upgradedAt.remove(host)
                return Decision.Warn(url)
            }
            upgradedAt[host] = clock()
        }
        return Decision.Upgrade("https" + url.substring(4))
    }

    /** The https version of a navigation that we upgraded failed; the caller shows the warning. */
    fun upgradeFailed(httpsUrl: String): String? {
        if (Hosts.schemeOf(httpsUrl) != "https") return null
        val host = Hosts.hostOf(httpsUrl) ?: return null
        synchronized(lock) {
            if (upgradedAt.remove(host) == null) return null
        }
        return "http" + httpsUrl.substring(5)
    }

    /** A page committed successfully on https, so later http links to it are upgraded again. */
    fun committed(url: String) {
        val host = Hosts.hostOf(url) ?: return
        if (Hosts.schemeOf(url) == "https") synchronized(lock) { upgradedAt.remove(host) }
    }

    fun issueNonce(httpUrl: String): String {
        val bytes = ByteArray(16).also { random.nextBytes(it) }
        val nonce = bytes.joinToString("") { "%02x".format(it) }
        synchronized(lock) { nonces[nonce] = httpUrl }
        return nonce
    }

    /** Consumes [nonce]. Returns the http URL to load, now allowed for its host, or null. */
    fun redeemNonce(nonce: String): String? {
        val url = synchronized(lock) { nonces.remove(nonce) } ?: return null
        val host = Hosts.hostOf(url) ?: return null
        synchronized(lock) { allowedHosts.add(host) }
        return url
    }

    fun isAllowedOverHttp(host: String): Boolean = synchronized(lock) { host in allowedHosts }
}

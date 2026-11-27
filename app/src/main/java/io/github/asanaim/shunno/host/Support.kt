package io.github.asanaim.shunno.host

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import io.github.asanaim.shunno.core.Hosts
import io.github.asanaim.shunno.core.UrlSanitizer
import java.net.URISyntaxException
import java.net.URLEncoder
import java.util.Locale

object Support {
    /** Windows `sanitize_url`: New Tab, typed addresses, searches, then tracking removal and AMP. */
    fun sanitizeUrl(raw: String, g: GlobalSettings): String {
        val t = raw.trim()
        if (t.isEmpty() || t.equals(Store.NEWTAB, true) || t.equals("about:newtab", true)) return Store.NEWTAB
        val scheme = Hosts.schemeOf(t)
        val normalized = when {
            scheme == "http" || scheme == "https" -> if (Hosts.hostOf(t) != null) t else search(t, g)
            scheme != null && !looksLikeHostPort(t) -> search(t, g) // javascript:, file:, intent: typed in the field
            t.contains('.') && !t.contains(' ') -> "https://$t"
            t.startsWith("localhost") && !t.contains(' ') -> "http://$t"
            else -> search(t, g)
        }
        return if (g.stripTrackingParams) UrlSanitizer.sanitize(normalized) else normalized
    }

    private fun looksLikeHostPort(t: String) = Regex("^[a-z0-9.-]+:\\d{1,5}(/.*)?$", RegexOption.IGNORE_CASE).matches(t)

    fun search(q: String, g: GlobalSettings): String {
        val enc = URLEncoder.encode(q.trim(), "UTF-8")
        val tpl = g.activeEngine.queryUrl
        return if (tpl.contains("%s")) tpl.replace("%s", enc) else tpl + enc
    }

    /** Windows `format_size`. */
    fun size(bytes: Long): String {
        val b = bytes.toDouble()
        return when {
            b >= 1L shl 30 -> String.format(Locale.US, "%.2f GB", b / (1L shl 30))
            b >= 1L shl 20 -> String.format(Locale.US, "%.1f MB", b / (1L shl 20))
            b >= 1024 -> String.format(Locale.US, "%.0f KB", b / 1024)
            else -> "$bytes B"
        }
    }

    /**
     * Windows `page_may_target`: a page may only make the downloader reach public hosts, unless the
     * page itself is on that local host (the engine bypasses CORS and reports sizes back to pages).
     */
    fun pageMayTarget(pageUrl: String?, target: String): Boolean {
        val host = Hosts.hostOf(target) ?: return false
        if (Hosts.isPublicHost(host)) return true
        return pageUrl != null && Hosts.hostOf(pageUrl) == host
    }

    fun escape(s: String) = buildString(s.length) {
        for (c in s) when (c) {
            '&' -> append("&amp;"); '<' -> append("&lt;"); '>' -> append("&gt;"); '"' -> append("&quot;"); '\'' -> append("&#39;")
            else -> append(c)
        }
    }

    private const val CSS = ":root{color-scheme:light dark}html,body{height:100%;margin:0}body{display:flex;align-items:center;justify-content:center;" +
        "font-family:system-ui,sans-serif;background:#fff;color:#1d1d1f}@media(prefers-color-scheme:dark){body{background:#1c1c1e;color:#f5f5f7}.s{color:#98989d}a.b{background:#0a84ff}}" +
        ".c{max-width:420px;padding:24px}h1{font-size:22px;font-weight:600;margin:0 0 8px}.s{color:#6e6e73;font-size:15px;line-height:1.5;margin:0 0 20px;word-break:break-word}" +
        "a.b{display:inline-block;font-weight:600;border-radius:10px;padding:9px 18px;background:#007aff;color:#fff;text-decoration:none;margin-right:8px}a.l{color:#007aff;text-decoration:none}"

    private fun page(title: String, body: String) =
        "<!doctype html><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">" +
            "<meta http-equiv=\"Content-Security-Policy\" content=\"default-src 'none'; style-src 'unsafe-inline'\">" +
            "<title>${escape(title)}</title><style>$CSS</style><body><div class=\"c\">$body</div></body>"

    const val INTERNAL = "shunno-internal"

    /** Same text as the Windows offline page (offline_page.js). */
    fun offlinePage(url: String) = page(
        "No connection",
        "<h1>You are offline</h1><p class=\"s\">Shunno cannot reach <b>${escape(Hosts.hostOf(url) ?: "this page")}</b>. " +
            "Check the network connection, then try again.</p><a class=\"b\" href=\"$INTERNAL://retry\">Try again</a>",
    )

    /** Shown instead of reloading a page whose renderer died, so a page that crashes cannot loop. */
    fun crashPage(url: String) = page(
        "Page stopped",
        "<h1>This page stopped working</h1><p class=\"s\"><b>${escape(Hosts.hostOf(url) ?: "The page")}</b> used more memory than the system allowed or crashed the page engine. Your other tabs are fine.</p>" +
            "<a class=\"b\" href=\"$INTERNAL://retry\">Reload</a> <a class=\"l\" href=\"$INTERNAL://back\">Go back</a>",
    )

    /** Windows `https_guard::interstitial_html`. */
    fun httpsWarning(httpUrl: String, nonce: String) = page(
        "Not secure",
        "<h1>This site does not support a secure connection</h1><p class=\"s\">${escape(httpUrl)}</p>" +
            "<p class=\"s\">HTTPS-Only mode could not load a secure version of this page. Continue only if you trust this network and you will not enter anything private.</p>" +
            "<a class=\"b\" href=\"$INTERNAL://back\">Go back</a> <a class=\"l\" href=\"$INTERNAL://allow-http/$nonce\">Continue to HTTP site</a>",
    )

    fun certPage(url: String) = page(
        "Connection not private",
        "<h1>This connection is not private</h1><p class=\"s\">${escape(url)}</p><p class=\"s\">The certificate of this site could not be verified. Shunno does not offer a way to continue.</p>" +
            "<a class=\"b\" href=\"$INTERNAL://back\">Go back</a>",
    )

    // ---- Links to other apps (tel:, mailto:, intent:, market:) ----

    private val ignoredSchemes = setOf("javascript", "file", "content", "data", "blob", "about", "chrome", INTERNAL)
    private const val GRANTS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
        Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION

    /** Opens a non web link after a tap. Returns an http fallback URL to load instead, if any. */
    fun openExternal(context: Context, url: String, gesture: Boolean): String? {
        val scheme = Hosts.schemeOf(url) ?: return null
        if (scheme in ignoredSchemes || scheme == "http" || scheme == "https" || !gesture) return null
        val intent = if (scheme == "intent") {
            try {
                Intent.parseUri(url, Intent.URI_INTENT_SCHEME)
            } catch (_: URISyntaxException) {
                return null
            }
        } else {
            Intent(Intent.ACTION_VIEW, url.toUri())
        }
        val fallback = intent.getStringExtra("browser_fallback_url")?.takeIf { Hosts.isHttpUrl(it) }
        intent.addCategory(Intent.CATEGORY_BROWSABLE)
        intent.component = null
        intent.selector = null
        intent.flags = (intent.flags and GRANTS.inv()) or Intent.FLAG_ACTIVITY_NEW_TASK
        if (intent.`package` == context.packageName) return null
        return try {
            context.startActivity(intent)
            null
        } catch (_: ActivityNotFoundException) {
            fallback
        } catch (_: SecurityException) {
            null
        }
    }
}

/** String to Uri (kept local instead of pulling in androidx.core for one function). */
fun String.toUri(): android.net.Uri = android.net.Uri.parse(this)

package io.github.asanaim.shunno.host

import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.os.Bundle
import android.os.Message
import android.util.Base64
import android.view.View
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.ScriptHandler
import io.github.asanaim.shunno.core.Hosts
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/** Windows `BrowserTab`. */
/**
 * The toolbar WebView. It always covers the whole window, so opening a popover never resizes it
 * (resizing made the bar jump, most visibly at the bottom). While no popover is open, touches,
 * mouse and hover events outside the bar band fall through to the page beneath.
 */
@android.annotation.SuppressLint("ViewConstructor")
class ChromeWebView(context: android.content.Context) : WebView(context) {
    /** Bar height in px; 0 or less: the whole view takes input (popover, home page). */
    var passBar = 0
    var barAtBottom = false

    private fun outside(y: Float): Boolean {
        if (passBar <= 0) return false
        return if (barAtBottom) y < height - passBar else y > passBar
    }

    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        if (ev.actionMasked == android.view.MotionEvent.ACTION_DOWN && outside(ev.y)) return false
        return super.dispatchTouchEvent(ev)
    }

    override fun dispatchGenericMotionEvent(ev: android.view.MotionEvent): Boolean =
        if (ev.isFromSource(android.view.InputDevice.SOURCE_CLASS_POINTER) && outside(ev.y)) false else super.dispatchGenericMotionEvent(ev)

    override fun dispatchHoverEvent(ev: android.view.MotionEvent): Boolean =
        if (outside(ev.y)) false else super.dispatchHoverEvent(ev)
}

/**
 * Page WebView that can keep reporting itself visible to Chromium while its tab plays media with
 * Background Play on. Chromium otherwise treats a hidden window as a hidden page, and players
 * (YouTube included) pause. Only the window visibility is overridden; the view is never drawn more.
 */
@android.annotation.SuppressLint("ViewConstructor")
class PageWebView(context: android.content.Context) : WebView(context) {
    /** Set after construction: the View constructor may already call the visibility callbacks. */
    var keepAlive: (() -> Boolean)? = null

    private fun keep() = keepAlive?.invoke() == true

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(if (visibility != View.VISIBLE && keep()) View.VISIBLE else visibility)
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        // An ancestor hidden by Android when the app goes to the background must not hide the page.
        super.onVisibilityChanged(changedView, if (changedView !== this && visibility != View.VISIBLE && keep()) View.VISIBLE else visibility)
    }
}

class PageTab(val id: Long, var url: String, var title: String, val incognito: Boolean) {
    var pinned = false
    var playingAudio = false
    var muted = false
    var readerActive = false
    var readerAvailable = false
    var sleeping = false
    var lastActive = System.currentTimeMillis()
    /** Playing media is audible (not muted, volume above 0): only then background play and its notification apply. */
    var audible = false
    /** A video (not only audio) is playing: auto Picture-in-Picture applies. */
    var playingVideo = false
    /** When playback last stopped ([android.os.SystemClock.elapsedRealtime]); 0 if never. */
    var stoppedAt = 0L
    var videoRatio: android.util.Rational? = null
    var zoom = 1.0
    var group: Int? = null
    var favicon = ""
    var webView: WebView? = null
    var savedState: Bundle? = null
    var scripts = ArrayList<ScriptHandler>()
    /** Scriptlet scripts by origin ([NoScript] when the site has none), for the engine [scriptletGen] in [scriptletView]. */
    val scriptletHandlers = HashMap<String, ScriptHandler>()
    var scriptletGen = -1
    var scriptletView: WebView? = null
    /** URL of a Shunno page shown instead of [url] (HTTPS warning, offline, certificate). */
    var internalFor: String? = null
    /** The internal page is the offline page (retried when the network returns). */
    var offline = false
    @Volatile var pageHost: String? = null
    @Volatile var adblock = true

    val isHome get() = url == Store.NEWTAB

    fun summary(): org.json.JSONObject = org.json.JSONObject().put("id", id).put("title", title).put("url", url)
        .put("incognito", incognito).put("pinned", pinned).put("playing_audio", playingAudio).put("muted", muted)
        .put("sleeping", sleeping).put("group", group ?: org.json.JSONObject.NULL).put("favicon", favicon)

    companion object {
        fun faviconData(b: Bitmap?): String {
            if (b == null) return ""
            val s = Bitmap.createScaledBitmap(b, 32, 32, true)
            val out = ByteArrayOutputStream()
            s.compress(Bitmap.CompressFormat.PNG, 100, out)
            return "data:image/png;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        }

        private val MEDIA_EXT = Regex("\\.(m3u8|mpd|mp4|webm|m4s|mp3|m4a|flac|ogg|opus|mov|mkv)(\\?|$)", RegexOption.IGNORE_CASE)

        fun isMediaUrl(url: String): Boolean = MEDIA_EXT.containsMatchIn(url.substringBefore('#'))
    }
}

class PageClient(private val h: MainActivity, private val tab: PageTab) : WebViewClient() {

    /** Network thread. Windows `WebResourceRequested`: ad and tracker blocking plus the stream sniffer. */
    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? = try {
        intercept(request)
    } catch (e: Exception) {
        Diag.error("intercept", e) // network thread: an exception here would end the app
        null
    }

    private fun intercept(request: WebResourceRequest): WebResourceResponse? {
        val url = request.url.toString()
        val scheme = request.url.scheme
        if (scheme != "http" && scheme != "https") return null
        if (!request.isForMainFrame && tab.adblock && h.app.blocker.shouldBlock(url, tab.pageHost)) {
            h.runOnUiThread { h.onAdBlocked(tab) }
            return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
        }
        if (!request.isForMainFrame && PageTab.isMediaUrl(url)) h.runOnUiThread { h.onNativeStream(tab, url) }
        if (request.url.host?.endsWith(".googlevideo.com") == true) {
            val method = request.method.orEmpty()
            h.runOnUiThread { h.onPlayerStream(tab, url, method) }
        }
        return null
    }

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = try {
        overrideUrl(view, request)
    } catch (e: Exception) {
        Diag.error("navigation", e)
        false
    }

    private fun overrideUrl(view: WebView, request: WebResourceRequest): Boolean {
        val url = request.url.toString()
        return when (request.url.scheme?.lowercase()) {
            Support.INTERNAL -> {
                if (tab.internalFor != null && request.isForMainFrame) h.internalAction(tab, url)
                true
            }
            "http", "https" -> {
                if (!request.isForMainFrame) return false
                val target = h.prepareNavigation(tab, url) ?: return true
                if (target != url) {
                    view.loadUrl(target)
                    true
                } else {
                    false
                }
            }
            // A page may not open a data: address as a whole page (phishing pages built in the
            // address itself); Chromium blocks these too. In frames they stay allowed.
            "data" -> request.isForMainFrame
            "about", "blob", "javascript" -> false
            else -> {
                Support.openExternal(h, url, request.hasGesture())?.let { view.loadUrl(it) }
                true
            }
        }
    }

    override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) = guard("pageStarted") {
        if (url == null || url == "about:blank" && tab.internalFor != null) return@guard
        tab.internalFor = null
        h.onPageStarted(tab, url)
    }

    override fun onPageFinished(view: WebView, url: String?) = guard("pageFinished") {
        if (url != null && tab.internalFor == null && url != "about:blank") h.onPageFinished(tab, url, view.title.orEmpty())
    }

    override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) = guard("history") {
        if (url != null && tab.internalFor == null && Hosts.isHttpUrl(url)) h.onUrlChanged(tab, url)
    }

    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) = guard("error") {
        if (request.isForMainFrame) h.onMainFrameError(tab, request.url.toString())
    }

    /** Certificate errors are never bypassable. */
    override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
        handler.cancel()
        guard("ssl") { h.onCertificateError(tab, error.url ?: tab.url) }
    }

    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
        guard("renderer") {
            Diag.log("renderer", "${Hosts.hostOf(tab.url)}: ${if (detail.didCrash()) "crashed" else "killed by the system (memory)"}", tab.incognito)
            h.onRenderGone(tab)
        }
        return true
    }
}

/** A page callback that throws is logged; it must never close the browser. */
internal inline fun guard(area: String, block: () -> Unit) {
    try {
        block()
    } catch (e: Exception) {
        Diag.error(area, e)
    }
}

class PageChrome(private val h: MainActivity, private val tab: PageTab) : WebChromeClient() {
    override fun onReceivedTitle(view: WebView, title: String?) = guard("title") {
        if (tab.internalFor == null && !title.isNullOrBlank() && !title.startsWith("data:")) {
            tab.title = title
            h.requestRender()
        }
    }

    override fun onReceivedIcon(view: WebView, icon: Bitmap?) = guard("icon") {
        tab.favicon = PageTab.faviconData(icon)
        h.requestRender()
    }

    /** Pop ups open as tabs; without a tap they are blocked when Block Pop-Ups is on. */
    override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
        Diag.log("popup", "from ${Hosts.hostOf(tab.url)} gesture=$isUserGesture", tab.incognito)
        if (!isUserGesture && h.app.store.global.blockPopups) {
            guard("popup") { h.onAdBlocked(tab) }
            return false
        }
        return try {
            h.openPopup(tab, resultMsg)
        } catch (e: Exception) {
            Diag.error("popup", e)
            false
        }
    }

    /** window.close(): closes the tab, but a page never closes the browser (unlike the last tab on Windows). */
    override fun onCloseWindow(window: WebView) = guard("closeWindow") {
        Diag.log("popup", "window.close() from ${Hosts.hostOf(tab.url)}", tab.incognito)
        h.closeTabFromPage(tab.id)
    }

    override fun onShowCustomView(view: View, callback: CustomViewCallback) = guard("fullscreen") { h.showCustomView(view, callback) }
    override fun onHideCustomView() = guard("fullscreen") { h.hideCustomView() }

    override fun onShowFileChooser(webView: WebView, cb: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean = try {
        h.showFileChooser(cb, params)
    } catch (e: Exception) {
        Diag.error("fileChooser", e)
        false
    }

    override fun onPermissionRequest(request: PermissionRequest) = try {
        h.onSitePermission(tab, request)
    } catch (e: Exception) {
        Diag.error("permission", e)
        request.deny()
    }

    override fun onPermissionRequestCanceled(request: PermissionRequest) = guard("permission") {
        h.app.permissions.dropTab(tab.id)
    }

    override fun onGeolocationPermissionsShowPrompt(origin: String?, callback: GeolocationPermissions.Callback) = try {
        if (origin == null) callback.invoke(null, false, false) else h.onGeolocation(tab, origin, callback)
    } catch (e: Exception) {
        Diag.error("geolocation", e)
        callback.invoke(origin, false, false)
    }
}

/** Placeholder for an origin checked and found without scriptlets. */
object NoScript : ScriptHandler {
    override fun remove() = Unit
}

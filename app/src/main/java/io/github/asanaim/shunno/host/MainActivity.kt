package io.github.asanaim.shunno.host

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityManager
import android.app.KeyguardManager
import android.app.PictureInPictureParams
import android.app.role.RoleManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.PersistableBundle
import android.print.PrintManager
import android.provider.MediaStore
import android.util.Rational
import android.view.ContextThemeWrapper
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.window.OnBackInvokedDispatcher
import androidx.webkit.ProfileStore
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import io.github.asanaim.shunno.BuildConfig
import io.github.asanaim.shunno.R
import io.github.asanaim.shunno.core.Hosts
import io.github.asanaim.shunno.core.HttpsPolicy
import io.github.asanaim.shunno.core.download.FileNames
import io.github.asanaim.shunno.core.youtube.YouTube
import io.github.asanaim.shunno.core.youtube.PlayerCapture
import io.github.asanaim.shunno.core.media.Hls
import io.github.asanaim.shunno.core.media.Vimeo
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt

/**
 * The Android host for the Windows interface. One instance per window. It plays the role of the
 * Windows `main.rs` event loop: it owns the toolbar view (windows/chrome.html) and the page
 * views, answers the toolbar's commands and the page script's messages with the same protocol,
 * and pushes the same `ChromeSnapshot` JSON to `window.renderChromeState`.
 */
open class MainActivity : Activity() {
    lateinit var app: App
    private val ui = Handler(Looper.getMainLooper())
    private var windowKey = 0L
    /** The launcher window owns the saved session; extra windows (WindowActivity) do not. */
    private val isPrimary get() = this !is WindowActivity

    // ---- views ----
    private lateinit var root: FrameLayout
    private lateinit var pageArea: FrameLayout
    private lateinit var peekBox: FrameLayout
    private lateinit var fsBox: FrameLayout
    private lateinit var chrome: WebView
    private var chromeReady = false
    private val assetLoader by lazy { WebViewAssetLoader.Builder().addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this)).build() }

    // ---- browser state (Windows main.rs locals) ----
    val tabs = ArrayList<PageTab>()
    private var active = 0
    private var splitTab: Int? = null
    private var drawerOpen = false
    private var engineMenuOpen = false
    private var paletteOpen = false
    private var sheetOpen = false
    /** The tab overview (android/tabgrid.js) covers the page; the toolbar takes all input. */
    private var tabGridOpen = false
    private var isFullscreen = false
    private var blockedCount = 0
    private var findCurrent = 0
    private var findTotal = 0
    private var siteDataCleared = false
    private var menuNote = ""
    private var importStatus = ""
    private var extNotice: String? = null
    private var nameGroup: Int? = null
    private var chromeBarDp = 85
    private val streams = ArrayList<JSONObject>()
    private val closedTabs = ArrayList<SavedTab>()
    private val pendingOffline = HashSet<Long>()
    private val pendingGrabs = HashSet<Long>()
    private val pendingPicks = HashSet<Long>()
    private var peek: PageTab? = null
    private var customView: View? = null
    private var customCallback: WebChromeClient.CustomViewCallback? = null
    private var fileCallback: ValueCallback<Array<Uri>>? = null
    private var lastJson = ""
    private var renderQueued = false
    private var pwLastCsv: Uri? = null
    private val pendingRuntime = HashMap<Int, (Map<String, Boolean>) -> Unit>()
    private var runtimeCode = 100

    private val g get() = app.store.global
    val activeTab: PageTab? get() = tabs.getOrNull(active)

    // =====================================================================================
    // Lifecycle
    // =====================================================================================

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        app = application as App
        windowKey = app.register(this)
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) || !WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            setContentView(TextView(this).apply {
                setText(R.string.webview_too_old)
                setPadding(48, 160, 48, 48)
                textSize = 18f
            })
            return
        }
        if (isPrimary) wipePrivateProfile()
        buildViews()
        app.downloads.privateCookies = { privateCookies() }
        app.downloads.queueFinished = { ui.post { onQueueFinished() } }
        restoreTabs(intent)
        registerNetwork()
        registerPipReceiver()
        registerBack()
        ui.postDelayed(::archiveTick, ARCHIVE_TICK_MS)
        if (isPrimary && Diag.takeCrashNotice()) toast("Shunno closed unexpectedly last time. To report it: Settings, Diagnostics, Share.")
        if (isPrimary) ui.postDelayed(::checkWebViewVersion, 1500)
    }

    private fun toast(text: String) = android.widget.Toast.makeText(this, text, android.widget.Toast.LENGTH_LONG).show()

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun onStop() {
        super.onStop()
        saveSession()
        CookieManager.getInstance().flush()
        inForeground = false
        if (!g.backgroundMediaPlay) tabs.forEach { it.webView?.evaluateJavascript("(function(){$HOLD_OFF$PAUSE_ALL})()", null) }
    }

    override fun onPause() {
        super.onPause()
        // Android 12+ auto-enter: the window is already going into PiP here, before
        // onPictureInPictureModeChanged; the page is held playing from this moment (see holdForPip).
        if (isInPictureInPictureMode) holdForPip(activeTab)
    }

    override fun onStart() {
        super.onStart()
        inForeground = true
        // Paused from the lock screen, then the app was opened: the controls are no longer needed.
        mediaTab?.let { if (!it.playingAudio) stopMedia() }
    }

    // ---- Background play: media service with lock screen controls ---------------------------
    private var inForeground = true
    private var mediaTab: PageTab? = null

    private fun onMediaState(t: PageTab, playing: Boolean, audible: Boolean, video: Boolean, ratio: Rational?) {
        val changed = t.playingAudio != playing || t.audible != audible || t.playingVideo != video
        if (t.playingAudio && !playing) t.stoppedAt = android.os.SystemClock.elapsedRealtime()
        t.playingAudio = playing
        t.audible = playing && audible
        t.playingVideo = playing && video
        if (video && ratio != null) t.videoRatio = ratio
        if (!changed) return
        if (inPip && t === activeTab) runCatching { setPictureInPictureParams(pipParams(t.videoRatio).build()) } // play/pause icon
        Diag.log("media", "${Hosts.hostOf(t.url)} playing=$playing audible=$audible video=$video foreground=$inForeground", t.incognito)
        onAudioState(t)
        updateAutoPip()
        requestRender()
    }

    private fun onAudioState(t: PageTab) {
        val i = tabs.indexOf(t)
        if (i != active && i != splitTab) layoutViews() // keep or release a background tab
        if (!g.backgroundMediaPlay) return
        val host = t.pageHost ?: Hosts.hostOf(t.url) ?: ""
        val title = if (t.incognito) "Private tab" else t.title
        when {
            t.playingAudio && t.audible -> {
                mediaTab = t
                MediaService.update(this, this, ::mediaControl, title, if (t.incognito) "" else host, true)
                refreshMediaDetails(t)
            }
            // In PiP the app is still in the foreground, but the notification stays: it is the way back to
            // the controls, and stopping it on every pause restarted the service on every Play.
            t === mediaTab && inForeground && !inPip -> stopMedia()
            t === mediaTab -> {
                MediaService.update(this, this, ::mediaControl, title, if (t.incognito) "" else host, false)
                refreshMediaDetails(t)
            }
        }
    }

    private fun mediaControl(cmd: String) = ui.post {
        val t = mediaTab ?: return@post
        val js = when {
            cmd == "play" -> "(function(){${if (inPip) HOLD_ON else ""}const m=[...document.querySelectorAll('video,audio')];const p=m.find(x=>!x.paused)||m.find(x=>x.currentTime>0&&!x.ended)||m[0];if(p){const r=p.play();if(r&&r.catch)r.catch(()=>{});}})()"
            cmd == "next" -> MEDIA_SKIP_JS.replace("ACTION", "nexttrack").replace("SELECTOR", NEXT_BUTTONS).replace("STEP", "10")
            cmd == "prev" -> MEDIA_SKIP_JS.replace("ACTION", "previoustrack").replace("SELECTOR", PREV_BUTTONS).replace("STEP", "-10")
            cmd.startsWith("seek:") -> cmd.substringAfter(':').toLongOrNull()?.let { ms ->
                val sec = ms / 1000.0
                "(function(){if(window.__shunnoMediaAction&&window.__shunnoMediaAction('seekto',{seekTime:$sec}))return;$MEDIA_MAIN if(v)v.currentTime=$sec;})()"
            } ?: return@post
            else -> "(function(){$HOLD_OFF$PAUSE_ALL})()"
        }
        t.webView?.evaluateJavascript(js, null)
        if (cmd == "stop") stopMedia() else ui.postDelayed({ refreshMediaDetails(t) }, 800)
    }

    private var mediaArtUrl: String? = null
    private var mediaArt: android.graphics.Bitmap? = null

    /**
     * Title, artist, artwork, length and position for the notification, from the page's media
     * session and its media element. Artwork is fetched like a download (public addresses only,
     * 2 MB at most) and kept while the address stays the same. Nothing is fetched for private tabs.
     */
    private fun refreshMediaDetails(t: PageTab) {
        if (t !== mediaTab) return
        t.webView?.evaluateJavascript(MEDIA_INFO_JS) { raw ->
            val o = runCatching { JSONObject(JSONArray("[$raw]").getString(0)) }.getOrNull() ?: return@evaluateJavascript
            val title = if (t.incognito) "Private tab" else o.optString("title")
            val artist = if (t.incognito) "" else o.optString("artist")
            val dur = (o.optDouble("dur", 0.0) * 1000).toLong().takeIf { it in 1..(24L * 3600_000) } ?: 0L
            val pos = (o.optDouble("pos", 0.0) * 1000).toLong()
            val rate = o.optDouble("rate", 1.0).toFloat()
            val artUrl = if (t.incognito) null else o.optString("art").takeIf { Hosts.isHttpUrl(it) && it.startsWith("https:") }
            val push = { bmp: android.graphics.Bitmap? -> if (t === mediaTab) MediaService.details(this, this, title, artist, bmp, dur, pos, rate) }
            if (artUrl == null) return@evaluateJavascript push(null)
            if (artUrl == mediaArtUrl) return@evaluateJavascript push(mediaArt)
            push(null)
            app.scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                val bmp = runCatching { fetchArtwork(artUrl) }.getOrNull()
                ui.post {
                    mediaArtUrl = artUrl
                    mediaArt = bmp
                    push(bmp)
                }
            }
        }
    }

    private fun fetchArtwork(start: String): android.graphics.Bitmap? {
        var url = start
        repeat(4) {
            if (!Hosts.mayConnect(url, null)) return null
            val c = java.net.URL(url).openConnection() as java.net.HttpURLConnection
            try {
                c.instanceFollowRedirects = false
                c.connectTimeout = 10_000
                c.readTimeout = 15_000
                val code = c.responseCode
                if (code in 300..399) {
                    url = java.net.URI(url).resolve(c.getHeaderField("Location") ?: return null).toString()
                    return@repeat
                }
                if (code != 200) return null
                val out = java.io.ByteArrayOutputStream()
                c.inputStream.use { input ->
                    val buf = ByteArray(32 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        if (out.size() > 2 * 1024 * 1024) return null
                    }
                }
                val bytes = out.toByteArray()
                val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                var sample = 1
                while (bounds.outWidth / sample > 1024 || bounds.outHeight / sample > 1024) sample *= 2
                return android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample })
            } finally {
                c.disconnect()
            }
        }
        return null
    }

    private fun stopMedia() {
        mediaTab = null
        MediaService.stop(this, this)
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(pipReceiver) }
        if (mediaTab != null) stopMedia()
        app.unregister(this)
        runCatching { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(netCallback) }
        tabs.forEach { t -> t.webView?.let(::destroyWebView) }
        peek?.webView?.let(::destroyWebView)
        if (::chrome.isInitialized) chrome.destroy()
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (g.themeMode == "system") applyTheme()
        layoutViews()
        if (::chrome.isInitialized) evalChrome("window.__androidKeyboard && window.__androidKeyboard(${hasKeyboard()});")
    }

    /** A hardware keyboard is attached (BlueStacks, tablets, DeX): the menu then lists the shortcuts. */
    private fun hasKeyboard(): Boolean = resources.configuration.keyboard == Configuration.KEYBOARD_QWERTY &&
        resources.configuration.hardKeyboardHidden != Configuration.HARDKEYBOARDHIDDEN_YES

    private fun dp(v: Int) = (v * resources.displayMetrics.density).roundToInt()

    /** Feature support is checked in onCreate before this runs. */
    @SuppressLint("SetJavaScriptEnabled", "RequiresFeature")
    private fun buildViews() {
        root = FrameLayout(this)
        SystemBars.edgeToEdge(window)
        root.setOnApplyWindowInsetsListener { v, insets ->
            val p = SystemBars.padding(insets)
            if (isFullscreen || customView != null) v.setPadding(0, 0, 0, 0) else v.setPadding(p[0], p[1], p[2], p[3])
            SystemBars.consumed(insets)
        }
        pageArea = FrameLayout(this)
        peekBox = FrameLayout(this).apply { visibility = View.GONE; elevation = dp(8).toFloat() }
        // Above the Peek box (8 dp), so a video made full screen inside Peek is not covered by it.
        fsBox = FrameLayout(this).apply { setBackgroundColor(0xFF000000.toInt()); visibility = View.GONE; elevation = dp(16).toFloat() }
        chrome = createChrome()
        root.addView(pageArea, FrameLayout.LayoutParams(-1, -1))
        root.addView(peekBox, FrameLayout.LayoutParams(-1, -1))
        root.addView(chrome, FrameLayout.LayoutParams(-1, dp(chromeBarDp)))
        root.addView(fsBox, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        applyTheme()
        chrome.loadUrl("$CHROME_ORIGIN/assets/windows/chrome.html")
    }

    @SuppressLint("SetJavaScriptEnabled", "RequiresFeature")
    private fun createChrome(): WebView {
        val c = ChromeWebView(this).apply {
            setBackgroundColor(0)
            overScrollMode = View.OVER_SCROLL_NEVER
            isVerticalScrollBarEnabled = false
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.setSupportZoom(false)
            settings.textZoom = 100
            settings.mediaPlaybackRequiresUserGesture = true
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                    if (request.url.toString().startsWith(CHROME_ORIGIN)) assetLoader.shouldInterceptRequest(request.url) else null

                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val u = request.url.toString()
                    if (Hosts.isHttpUrl(u) && !u.startsWith(CHROME_ORIGIN)) newTab(u)
                    return true
                }

                override fun onPageFinished(view: WebView, url: String) {
                    view.evaluateJavascript("window.__androidBar && window.__androidBar(${g.addressBarBottom});window.__androidKeyboard && window.__androidKeyboard(${hasKeyboard()});", null)
                    chromeReady = true
                    lastJson = ""
                    // A reloaded toolbar has no tab overview open.
                    if (tabGridOpen) { tabGridOpen = false; layoutViews() }
                    render()
                }

                override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                    // All WebViews of the app share one renderer process: a page that kills it takes the
                    // toolbar down too. Only the toolbar is rebuilt (recreating the activity reopened the
                    // same page, which crashed again: a restart loop).
                    Diag.log("renderer", "toolbar renderer gone (${if (detail.didCrash()) "crash" else "system"})")
                    ui.post(::rebuildChrome)
                    return true
                }
            }
        }
        WebViewCompat.addDocumentStartJavaScript(c, assetText("android/adapter.js"), setOf(CHROME_ORIGIN))
        WebViewCompat.addDocumentStartJavaScript(c, assetText("android/tabgrid.js"), setOf(CHROME_ORIGIN))
        WebViewCompat.addWebMessageListener(c, "shunnoUi", setOf(CHROME_ORIGIN)) { _, message, origin, isMainFrame, _ ->
            if (isMainFrame && origin.toString() == CHROME_ORIGIN) message.data?.let(::onChromeMessage)
        }
        return c
    }

    /** The toolbar's renderer died (shared with the pages): a new toolbar, same tabs. */
    private fun rebuildChrome() {
        val old = chrome
        val idx = root.indexOfChild(old)
        val lp = old.layoutParams
        root.removeView(old)
        runCatching { old.destroy() }
        chromeReady = false
        lastJson = ""
        tabGridOpen = false
        chrome = createChrome()
        root.addView(chrome, idx.coerceAtLeast(0), lp)
        chrome.loadUrl("$CHROME_ORIGIN/assets/windows/chrome.html")
        layoutViews()
    }

    private val assetCache = HashMap<String, String>()
    fun assetText(path: String): String = assetCache.getOrPut(path) { assets.open(path).bufferedReader().use { it.readText() } }

    // =====================================================================================
    // Layout (Windows layout_webviews)
    // =====================================================================================

    private fun isDark(): Boolean = when (g.themeMode) {
        "dark" -> true
        "light" -> false
        else -> (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    }

    private var appliedDark: Boolean? = null

    private fun applyTheme() {
        val dark = isDark()
        g.fullDarkMode = dark
        root.setBackgroundColor(if (dark) 0xFF1C1C1E.toInt() else 0xFFE8E8ED.toInt())
        SystemBars.lightIcons(window, !dark)
        if (appliedDark != null && appliedDark != dark) {
            // Pages report prefers-color-scheme from the theme they were created with: rebuild them.
            tabs.filter { it.webView != null }.forEach { freeze(it, sleep = false) }
            activeTab?.let { ensureWebView(it) }
            layoutViews()
        }
        appliedDark = dark
        requestRender()
    }

    fun layoutViews() {
        if (!::chrome.isInitialized) return
        val t = activeTab
        val split = splitTab?.takeIf { it != active && it in tabs.indices }
        val home = split == null && (t == null || t.isHome)
        val overlay = drawerOpen || engineMenuOpen || paletteOpen || sheetOpen || tabGridOpen || peek != null
        val bar = if (isFullscreen || inPip) 0 else dp(chromeBarDp)
        // Full window whenever shown (never resized for popovers); input outside the bar passes through.
        val chromeH = when {
            // A panel opened in full screen (Ctrl+F, Ctrl+J with a keyboard) is shown, not hidden.
            overlay -> ViewGroup.LayoutParams.MATCH_PARENT
            isFullscreen && !home -> 0
            home -> ViewGroup.LayoutParams.MATCH_PARENT
            bar == 0 -> 0
            else -> ViewGroup.LayoutParams.MATCH_PARENT
        }
        val bottom = g.addressBarBottom
        (chrome as? ChromeWebView)?.let { it.passBar = if (overlay || home) 0 else bar; it.barAtBottom = bottom }
        (chrome.layoutParams as FrameLayout.LayoutParams).let { lp ->
            val gravity = if (bottom) android.view.Gravity.BOTTOM else android.view.Gravity.TOP
            if (lp.height != chromeH || lp.gravity != gravity) {
                lp.height = chromeH
                lp.gravity = gravity
                chrome.layoutParams = lp
            }
        }
        chrome.visibility = if (chromeH == 0) View.GONE else View.VISIBLE
        (pageArea.layoutParams as FrameLayout.LayoutParams).let { lp ->
            val top = if (bottom) 0 else bar
            val below = if (bottom) bar else 0
            if (lp.topMargin != top || lp.bottomMargin != below) {
                lp.topMargin = top
                lp.bottomMargin = below
                pageArea.layoutParams = lp
            }
        }
        val wanted = buildList {
            if (!home && t != null) add(ensureWebView(t))
            if (split != null && !inPip) add(ensureWebView(tabs[split]))
        }
        showPages(wanted)
        peek?.let { p ->
            peekBox.visibility = View.VISIBLE
            val wv = p.webView ?: return@let
            if (wv.parent !== peekBox) {
                (wv.parent as? ViewGroup)?.removeView(wv)
                peekBox.addView(wv)
            }
            val r = peekRect()
            wv.layoutParams = FrameLayout.LayoutParams(dp(r[2]), dp(r[3])).apply { leftMargin = dp(r[0]); topMargin = dp(r[1]) }
        } ?: run { peekBox.visibility = View.GONE; peekBox.removeAllViews() }
        chrome.bringToFront() // the Peek box draws above it by its elevation
        fsBox.bringToFront()
    }

    private var shownPages: List<WebView> = emptyList()
    private var keptPages: List<WebView> = emptyList()

    private fun showPages(views: List<WebView>) {
        // Background tabs that are playing stay attached (a detached WebView is a hidden page and its
        // media pauses) behind the visible page at alpha 0, which Android's renderer skips drawing.
        // Views are moved only when their container changes: even a brief detach can pause media.
        val keep = if (g.backgroundMediaPlay) tabs.mapNotNull { tb -> tb.webView?.takeIf { tb.playingAudio && tb.audible && it !in views } }.take(MAX_KEPT_PLAYING) else emptyList()
        if (views == shownPages && keep == keptPages) return
        val single = views.singleOrNull()
        for (i in pageArea.childCount - 1 downTo 0) {
            val c = pageArea.getChildAt(i)
            if (c is WebView && (c in keep || c === single)) continue
            pageArea.removeViewAt(i)
            (c as? ViewGroup)?.takeIf { it !is WebView }?.removeAllViews() // the split box
        }
        fun attach(v: WebView, front: Boolean) {
            if (v.parent !== pageArea) {
                (v.parent as? ViewGroup)?.removeView(v)
                if (front) pageArea.addView(v, FrameLayout.LayoutParams(-1, -1)) else pageArea.addView(v, 0, FrameLayout.LayoutParams(-1, -1))
            } else if (front) v.bringToFront()
        }
        keep.forEach { k ->
            attach(k, front = false)
            k.alpha = 0f
            k.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            k.isFocusable = false
        }
        views.forEach { v ->
            v.alpha = 1f
            v.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
            v.isFocusable = true
        }
        if (single != null) {
            attach(single, front = true)
        } else if (views.size > 1) {
            val wide = resources.configuration.screenWidthDp >= 600
            val box = LinearLayout(this).apply { orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL }
            views.forEach { (it.parent as? ViewGroup)?.removeView(it); box.addView(it, LinearLayout.LayoutParams(if (wide) 0 else -1, if (wide) -1 else 0, 1f)) }
            pageArea.addView(box, FrameLayout.LayoutParams(-1, -1))
        }
        keptPages = keep
        shownPages = views
    }

    private fun peekRect(): IntArray {
        val w = resources.configuration.screenWidthDp
        val h = resources.configuration.screenHeightDp
        val top = chromeBarDp + 16
        return intArrayOf(12, top, w - 24, (h - top - 28).coerceAtLeast(200))
    }

    // =====================================================================================
    // Toolbar state (Windows push_chrome_state / ChromeSnapshot)
    // =====================================================================================

    fun requestRender() {
        if (renderQueued) return
        renderQueued = true
        ui.post {
            renderQueued = false
            render()
        }
    }

    private fun render() {
        if (!chromeReady || isFinishing) return
        val json = snapshot().toString()
        if (json == lastJson) return
        lastJson = json
        chrome.evaluateJavascript("if (window.renderChromeState) window.renderChromeState($json);", null)
    }

    private fun snapshot(): JSONObject {
        val t = activeTab
        val url = t?.url ?: ""
        val host = Hosts.hostOf(url) ?: ""
        val site = app.store.policy(host)
        val p = app.passwords
        val windows = app.liveWindows().filter { it !== this }.map { w ->
            JSONObject().put("key", w.windowKey).put("title", w.activeTab?.title ?: "Shunno")
        }
        return JSONObject()
            .put("version", BuildConfig.VERSION_NAME)
            .put("ffmpeg_available", true).put("ffmpeg_status", "Built in (Android MediaMuxer)")
            .put("ytdlp_status", "Not available on Android")
            .put("adblock_status", app.blocker.status).put("filters", app.blocker.view())
            .put("update_kind", app.updater.kind).put("update_label", app.updater.label)
            .put("is_fullscreen", isFullscreen).put("is_maximized", true)
            .put("import_sources", JSONArray()).put("menu_note", menuNote)
            .put("peek", peek?.let { JSONObject().put("url", it.url).put("rect", JSONArray(peekRect().map { v -> v.toDouble() })) } ?: JSONObject.NULL)
            .put("pw_offer", p.offerJson()).put("passwords", p.views()).put("pw_status", p.status).put("pw_csv_pending", p.csvPending)
            .put("force_dark_active", g.forceDarkPages).put("snap_native", false)
            .put("perm_prompt", app.permissions.promptFor(t?.id) ?: JSONObject.NULL)
            .put("permissions", app.permissions.entries())
            .put("tab_groups", JSONArray().apply { app.store.groups.filter { gr -> tabs.any { it.group == gr.id } }.forEach { put(it.json()) } })
            .put("window_key", windowKey).put("extensions", JSONArray()).put("ext_notice", extNotice ?: JSONObject.NULL)
            .put("other_windows", JSONArray(windows)).put("name_group", nameGroup ?: JSONObject.NULL)
            .put("active_reader_available", t?.readerAvailable == true).put("import_status", importStatus)
            .put("has_closed_tabs", closedTabs.isNotEmpty()).put("find_current", findCurrent).put("find_total", findTotal)
            .put("tabs", JSONArray().apply { tabs.forEach { put(it.summary()) } })
            .put("active_tab", active).put("split_tab", splitTab ?: JSONObject.NULL)
            .put("active_url", url).put("active_host", host).put("active_zoom", t?.zoom ?: 1.0).put("active_reader", t?.readerActive == true)
            .put("site_data_cleared", siteDataCleared).put("site", site.json()).put("global", g.json())
            .put("blocked_count", blockedCount).put("streams", JSONArray(streams))
            .put("bookmarks", JSONArray().apply { app.store.bookmarks.forEach { put(it.json()) } })
            .put("history", JSONArray().apply { app.store.history.forEach { put(it.json()) } })
            .put("userscripts", app.scripts.list(g.approvedScriptHashes))
            .put("duplicate_alert", app.downloads.duplicateAlert?.uiJson() ?: JSONObject.NULL)
            .put("downloads", app.downloads.uiJson())
    }

    private fun evalChrome(js: String) = chrome.evaluateJavascript(js, null)

    // =====================================================================================
    // Tabs
    // =====================================================================================

    private val ids = AtomicLong(System.currentTimeMillis() % 1_000_000 * 1000)

    private fun restoreTabs(intent: Intent?) {
        if (isPrimary) {
            app.store.loadSession().forEach { s ->
                tabs.add(PageTab(ids.incrementAndGet(), s.url, s.title.ifBlank { Hosts.hostOf(s.url) ?: "New Tab" }, false).also { it.group = s.group })
            }
        }
        if (!handleIntent(intent) && tabs.isEmpty()) newTab(Store.NEWTAB)
        if (tabs.isEmpty()) newTab(Store.NEWTAB)
        active = active.coerceIn(0, tabs.size - 1)
        layoutViews()
    }

    private fun handleIntent(intent: Intent?): Boolean {
        intent ?: return false
        intent.getStringExtra(EXTRA_URL)?.let { u ->
            newTab(if (Hosts.isHttpUrl(u)) u else Store.NEWTAB)
            return true
        }
        when (intent.action) {
            Intent.ACTION_VIEW -> {
                val u = intent.dataString ?: return false
                if (!Hosts.isHttpUrl(u)) return false
                newTab(Support.sanitizeUrl(u, g))
                return true
            }
            Intent.ACTION_WEB_SEARCH, Intent.ACTION_SEARCH, Intent.ACTION_SEND -> {
                val text = (intent.getStringExtra(android.app.SearchManager.QUERY) ?: intent.getStringExtra(Intent.EXTRA_TEXT))?.trim()?.take(2000)
                if (text.isNullOrEmpty()) return false
                newTab(Regex("https?://\\S+").find(text)?.value?.takeIf { Hosts.isHttpUrl(it) } ?: Support.search(text, g))
                return true
            }
            ACTION_DOWNLOADS -> {
                ui.postDelayed({ evalChrome("if (window.openDrawer) window.openDrawer('downloads');") }, 400)
                return false
            }
        }
        return false
    }

    fun newTab(url: String = Store.NEWTAB, incognito: Boolean = false, at: Int? = null): PageTab {
        val priv = incognito && WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)
        val t = PageTab(ids.incrementAndGet(), url, if (url == Store.NEWTAB) (if (priv) "Private Tab" else "New Tab") else (Hosts.hostOf(url) ?: url), priv)
        t.zoom = app.store.policy(Hosts.hostOf(url) ?: "").zoom
        val idx = (at ?: tabs.size).coerceIn(0, tabs.size)
        tabs.add(idx, t)
        active = idx
        splitTab = null
        if (!t.isHome) navigate(t, url)
        layoutViews()
        requestRender()
        return t
    }

    private fun ensureWebView(t: PageTab): WebView {
        t.webView?.let { return it }
        val wv = createWebView(t)
        t.webView = wv
        val state = t.savedState
        t.savedState = null
        if (state != null && wv.restoreState(state) != null) Unit else if (!t.isHome) navigate(t, t.url)
        return wv
    }

    /** Feature support is checked in onCreate; no page view exists without it. */
    @SuppressLint("SetJavaScriptEnabled", "RequiresFeature")
    private fun createWebView(t: PageTab): WebView {
        val themed = ContextThemeWrapper(this, if (isDark()) R.style.Theme_Shunno_WebDark else R.style.Theme_Shunno_WebLight)
        val wv = PageWebView(themed)
        wv.keepAlive = { g.backgroundMediaPlay && t.playingAudio && t.audible }
        if (t.incognito && WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) WebViewCompat.setProfile(wv, PRIVATE_PROFILE)
        val s = wv.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.allowFileAccess = false
        s.allowContentAccess = false
        s.setSupportMultipleWindows(true)
        s.javaScriptCanOpenWindowsAutomatically = false
        s.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        s.mediaPlaybackRequiresUserGesture = true
        s.setGeolocationEnabled(true) // every request still goes through the site permission prompt
        s.builtInZoomControls = true
        s.displayZoomControls = false
        s.loadWithOverviewMode = true
        s.useWideViewPort = true
        s.safeBrowsingEnabled = true
        s.textZoom = (t.zoom * 100).roundToInt()
        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) WebSettingsCompat.setAlgorithmicDarkeningAllowed(s, g.forceDarkPages)
        if (app.downloads.userAgent == null) app.downloads.userAgent = s.userAgentString
        cookieManagerFor(t)?.setAcceptThirdPartyCookies(wv, !g.strictTracking)
        wv.webViewClient = PageClient(this, t)
        wv.webChromeClient = PageChrome(this, t)
        WebViewCompat.addWebMessageListener(wv, "shunnoNative", setOf("*")) { _, message, sourceOrigin, isMainFrame, _ ->
            // Frames get the channel object too, but only the top frame is listened to (as on Windows),
            // except Vimeo's own player frame handing over its config.
            val data = message.data ?: return@addWebMessageListener
            val prefix = app.ipcToken + "|"
            if (!data.startsWith(prefix)) return@addWebMessageListener
            val msg = data.substring(prefix.length)
            if (!isMainFrame) {
                if (sourceOrigin.toString() == "https://player.vimeo.com" && msg.startsWith("VIMEO_CONFIG:")) safely("vimeo") { onVimeoConfig(t, msg.substringAfter(':')) }
                return@addWebMessageListener
            }
            // A vimeo.com page in the tab itself (not in a frame) hands over its config too.
            if (msg.startsWith("VIMEO_CONFIG:")) {
                if (isVimeoPage(t)) safely("vimeo") { onVimeoConfig(t, msg.substringAfter(':')) }
                return@addWebMessageListener
            }
            safely("page ${msg.substringBefore(':').take(20)}") { onPageMessage(t, msg) }
        }
        t.scripts.forEach { it.remove() }
        t.scripts = arrayListOf(
            WebViewCompat.addDocumentStartJavaScript(wv, pageShim() + "\n" + contentScript(), setOf("*")),
        )
        // Approved user scripts after Shunno's own script, each registered separately.
        app.scripts.approvedScripts(g.approvedScriptHashes).forEach { t.scripts.add(WebViewCompat.addDocumentStartJavaScript(wv, it, setOf("*"))) }
        // The site's switches (JavaScript, images, desktop site) apply before a restored or first load
        // starts, not after it (rebuild after TOGGLE_SITE restored the page with default settings).
        applySitePolicy(t, Hosts.hostOf(t.url) ?: "", wv)
        wv.setDownloadListener { url, ua, cd, mime, len -> onEngineDownload(t, url, ua, cd, mime, len) }
        wv.setOnCreateContextMenuListener { menu, _, _ -> pageContextMenu(t, wv, menu) }
        return wv
    }

    private fun pageShim(): String = assetText("android/page_shim.js")
        .replace("__SHUNNO_IPC_TOKEN__", app.ipcToken)
        .replace("__SHUNNO_NET_FN__", netFn)
        .replace("__SHUNNO_BG__", g.backgroundMediaPlay.toString())

    /** Random per window: the page cannot guess the request helper's name before the shim defines it. */
    private val netFn = "__shunnoNet" + java.util.UUID.randomUUID().toString().replace("-", "").take(12)

    /** A failing command or page message is logged, never allowed to close the app. */
    private inline fun safely(area: String, block: () -> Unit) {
        try {
            block()
        } catch (e: Exception) {
            Diag.error(area, e)
        }
    }

    /** Windows `build_content_init_script`. */
    private fun contentScript(): String = assetText("windows/content_guard.min.js")
        .replace("__SHUNNO_IPC_TOKEN__", app.ipcToken)
        .replace("__SHUNNO_POLICY_TABLE__", app.store.policyTableJson())
        .replace("__SHUNNO_POLICY_DEFAULT__", JSONArray(SitePolicy().pageFlags()).toString())
        .replace("__SHUNNO_BG_MEDIA__", g.backgroundMediaPlay.toString())
        .replace("__SHUNNO_FULL_DARK__", g.fullDarkMode.toString())
        .replace("__SHUNNO_PEEK__", g.peekLinks.toString())
        .replace("__SHUNNO_FP_SESSION__", app.fpSession)

    private fun destroyWebView(wv: WebView) {
        (wv.parent as? ViewGroup)?.removeView(wv)
        wv.stopLoading()
        wv.setDownloadListener(null)
        wv.destroy()
    }

    /** Sleeping tab (Windows TrySuspend): history kept in a Bundle, WebView released. */
    private fun freeze(t: PageTab, sleep: Boolean) {
        val wv = t.webView ?: return
        val b = Bundle()
        t.savedState = if (t.internalFor == null && wv.saveState(b) != null) b else null
        t.scripts.forEach { it.remove() }
        t.scripts.clear()
        t.scriptletHandlers.clear()
        t.scriptletView = null
        destroyWebView(wv)
        t.webView = null
        t.sleeping = sleep
        if (shownPages.contains(wv)) shownPages = emptyList()
    }

    private fun rebuild(t: PageTab) {
        freeze(t, sleep = false)
        if (tabs.indexOf(t) == active || tabs.indexOf(t) == splitTab) ensureWebView(t)
    }

    private fun select(idx: Int) {
        if (idx !in tabs.indices) return
        // The page being left keeps a thumbnail for the tab overview (unless the overview covers it).
        if (idx != active && !tabGridOpen) activeTab?.let(::captureThumb)
        active = idx
        if (splitTab == idx) splitTab = null
        val t = tabs[idx]
        t.sleeping = false
        t.lastActive = System.currentTimeMillis()
        t.group?.let { gid -> app.store.groups.firstOrNull { it.id == gid }?.takeIf { it.collapsed }?.let { it.collapsed = false; app.store.saveGroups() } }
        streams.clear()
        ytCache[t.id]?.let { e -> if (YouTube.videoId(t.url) == e.id) addYtStreams(t, e) }
        layoutViews()
    }

    private fun closeTab(idx: Int) {
        if (idx !in tabs.indices) return
        if (tabs.size <= 1) {
            saveSession(empty = true)
            val t = tabs[0]
            if (!t.incognito && !t.isHome) closedTabs.add(SavedTab(t.title, t.url, null))
            t.webView?.let(::destroyWebView)
            if (mediaTab != null) stopMedia()
            tabs.clear()
            // A private last tab: its cookies and storage go now, not at the next start.
            if (t.incognito) ui.postDelayed(::wipePrivateProfile, 500)
            // As on Windows: closing the final tab closes the window (the next start opens a New Tab).
            finishAndRemoveTask()
            return
        }
        val t = tabs.removeAt(idx)
        thumbs.remove(t.id)
        if (t === mediaTab) stopMedia()
        ytCache.remove(t.id)
        vimeoCache.remove(t.id)
        ytScheduled.remove(t.id)?.let(ui::removeCallbacks)
        app.permissions.dropTab(t.id)
        if (!t.incognito && !t.isHome) {
            closedTabs.add(SavedTab(t.title, t.url, null))
            while (closedTabs.size > 50) closedTabs.removeAt(0)
        }
        t.webView?.let(::destroyWebView)
        t.webView = null
        if (t.incognito && tabs.none { it.incognito }) ui.postDelayed(::wipePrivateProfile, 500)
        if (idx < active) active--
        splitTab = when (val sp = splitTab) {
            null -> null
            idx -> null
            else -> if (sp > idx) sp - 1 else sp
        }
        active = active.coerceIn(0, tabs.size - 1)
        layoutViews()
    }

    fun closeTabById(id: Long) {
        val i = tabs.indexOfFirst { it.id == id }
        if (i >= 0) closeTab(i)
        requestRender()
    }

    /**
     * window.close(): deferred (destroying a WebView inside its own callback can crash the engine),
     * and the last tab is replaced by the start page instead of closing the browser.
     */
    fun closeTabFromPage(id: Long) = ui.post {
        val i = tabs.indexOfFirst { it.id == id }
        if (i < 0) return@post
        if (tabs.size == 1) newTab()
        closeTab(tabs.indexOfFirst { it.id == id })
        requestRender()
    }

    /**
     * New windows (target=_blank links, window.open). Chromium is handed a bare, never shown WebView
     * only to learn the address; the address then opens as an ordinary new tab. Handing it a fully
     * set up page WebView (document start scripts, message channels, profile) ended the app on
     * Android System WebView 131 when a Bing result opened in a new window (owner's recording).
     * Trade off: the new tab has no window.opener link to the page that opened it.
     */
    fun openPopup(opener: PageTab, msg: Message): Boolean {
        val transport = msg.obj as? WebView.WebViewTransport ?: return false
        val probe = WebView(this)
        // Same profile as the opener: Chromium requires it for a new window.
        if (opener.incognito && WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) WebViewCompat.setProfile(probe, PRIVATE_PROFILE)
        var done = false
        fun finish(url: String?) {
            if (done) return
            done = true
            ui.post { runCatching { probe.stopLoading(); probe.destroy() } }
            if (url == null || url == "about:blank") return
            Diag.log("popup", "opens as a tab: ${Hosts.hostOf(url) ?: url.substringBefore(':')}", opener.incognito)
            ui.post {
                if (Hosts.isHttpUrl(url)) {
                    newTab(url, opener.incognito, at = tabs.indexOf(opener) + 1)
                } else {
                    // intent:, market: and other app links from a tap
                    guard("popup external") { Support.openExternal(this, url, true)?.let { u -> if (Hosts.isHttpUrl(u)) newTab(u, opener.incognito, at = tabs.indexOf(opener) + 1) } }
                }
            }
        }
        probe.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                finish(request.url.toString())
                return true
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                if (url != null && url != "about:blank") finish(url)
            }

            // When the first load skips shouldOverrideUrlLoading, the probe would fetch the popup's
            // address itself (unfiltered, and a second time once the tab opens): nothing leaves it.
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): android.webkit.WebResourceResponse {
                val u = request.url.toString()
                if (request.isForMainFrame && u != "about:blank") ui.post { finish(u) }
                return android.webkit.WebResourceResponse("text/plain", "utf-8", java.io.ByteArrayInputStream(ByteArray(0)))
            }

            override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                finish(null)
                return true
            }
        }
        transport.webView = probe
        msg.sendToTarget()
        ui.postDelayed({ finish(null) }, 5000) // window.open() that never navigates
        return true
    }

    private fun moveIntoGroup(i: Int, gid: Int) {
        val activeId = activeTab?.id
        val t = tabs.removeAt(i)
        t.group = gid
        val at = tabs.indexOfLast { it.group == gid }.let { if (it < 0) i.coerceAtMost(tabs.size) else it + 1 }
        tabs.add(at, t)
        active = tabs.indexOfFirst { it.id == activeId }.coerceAtLeast(0)
        splitTab = null
    }

    private fun saveSession(empty: Boolean = false) {
        // A window that never started (WebView too old: onCreate returned early) has no tabs; saving
        // then would replace the saved tabs with an empty list.
        if (!isPrimary || !::chrome.isInitialized) return
        app.store.saveSession(if (empty) emptyList() else tabs.filter { !it.incognito && (it.isHome || Hosts.isHttpUrl(it.url)) }.map { SavedTab(it.title, it.url, it.group) })
        app.store.saveGroups()
    }

    /** "Close unused tabs after": Windows auto_archive_hours. */
    private fun archiveTick() {
        val hours = g.autoArchiveHours
        if (hours > 0) {
            val cutoff = System.currentTimeMillis() - hours * 3_600_000L
            tabs.withIndex().filter { (i, t) -> i != active && i != splitTab && !t.pinned && !t.playingAudio && t.lastActive < cutoff }
                .map { it.value.id }.forEach(::closeTabById)
        }
        ui.postDelayed(::archiveTick, ARCHIVE_TICK_MS)
    }

    // =====================================================================================
    // Navigation and page events
    // =====================================================================================

    fun navigate(t: PageTab, url: String) {
        val target = prepareNavigation(t, url) ?: return
        t.url = target
        t.internalFor = null
        val wv = t.webView ?: if (tabs.indexOf(t) == active || tabs.indexOf(t) == splitTab) ensureWebView(t) else return
        if (t.webView === wv) {
            installScriptlets(t, target)
            wv.loadUrl(target)
        }
    }

    /** Tracking removal and HTTPS-Only for top level navigations; applies the site's flags. */
    fun prepareNavigation(t: PageTab, url: String): String? {
        val clean = if (g.stripTrackingParams) io.github.asanaim.shunno.core.UrlSanitizer.sanitize(url) else url
        app.https.enabled = g.httpsOnly
        val target = when (val d = app.https.decide(clean)) {
            HttpsPolicy.Decision.Allow -> clean
            is HttpsPolicy.Decision.Upgrade -> d.httpsUrl
            is HttpsPolicy.Decision.Warn -> {
                showInternal(t, d.httpUrl, Support.httpsWarning(d.httpUrl, app.https.issueNonce(d.httpUrl)))
                return null
            }
        }
        applySitePolicy(t, Hosts.hostOf(target) ?: "")
        installScriptlets(t, target)
        return target
    }

    /**
     * Registers the site's scriptlet rules (`site##+js(...)`) as a document start script of the tab,
     * limited to that origin, before the navigation commits (Windows v2.45.0 does the same per
     * navigation). Returns the code when it was registered now, so a caller that is already past the
     * document start can run it once. Handlers are kept per origin until the filter engine changes.
     */
    private fun installScriptlets(t: PageTab, url: String): String? {
        val wv = t.webView ?: return null
        if (!t.adblock) {
            // Ad blocking off for this site (also when switched off in another tab): no scriptlets.
            t.scriptletHandlers.values.forEach { it.remove() }
            t.scriptletHandlers.clear()
            return null
        }
        if (!Hosts.isHttpUrl(url) || !WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return null
        val host = Hosts.hostOf(url) ?: return null
        val gen = app.blocker.generation.get()
        if (t.scriptletGen != gen || t.scriptletView !== wv) {
            t.scriptletHandlers.values.forEach { it.remove() }
            t.scriptletHandlers.clear()
            t.scriptletGen = gen
            t.scriptletView = wv
        }
        val origin = (Hosts.schemeOf(url) ?: "https") + "://" + host
        if (t.scriptletHandlers.containsKey(origin)) return null
        val code = app.blocker.scriptletCode(host)
        if (code == null) {
            t.scriptletHandlers[origin] = NoScript
            return null
        }
        return try {
            t.scriptletHandlers[origin] = WebViewCompat.addDocumentStartJavaScript(wv, code, setOf(origin))
            code
        } catch (e: IllegalArgumentException) {
            null
        }
    }

    private fun applySitePolicy(t: PageTab, host: String, view: WebView? = null) {
        val p = app.store.policy(host)
        t.adblock = p.adblock
        val wv = view ?: t.webView ?: return
        val s = wv.settings
        s.javaScriptEnabled = p.jsEnabled
        s.loadsImagesAutomatically = p.imagesEnabled
        s.blockNetworkImage = !p.imagesEnabled
        // Assign only when it changes: WebView restarts a load whenever the user agent changes, and this
        // runs on every navigation and page start (setting it twice per start was an endless reload loop).
        val wanted = if (p.mobileUa) null else desktopUa
        if (s.userAgentString != (wanted ?: defaultUa)) s.userAgentString = wanted
        s.useWideViewPort = true
        s.loadWithOverviewMode = !p.mobileUa
    }

    private val defaultUa: String by lazy { WebSettings.getDefaultUserAgent(this) }
    private val desktopUa: String by lazy {
        val chromeVer = Regex("Chrome/([\\d.]+)").find(defaultUa)?.groupValues?.get(1) ?: "142.0.0.0"
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$chromeVer Safari/537.36"
    }

    private fun showInternal(t: PageTab, forUrl: String, html: String) {
        val wv = t.webView ?: ensureWebView(t)
        t.internalFor = forUrl
        t.url = forUrl
        wv.stopLoading()
        wv.loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
        requestRender()
    }

    fun internalAction(t: PageTab, url: String) {
        val target = t.internalFor ?: return
        when {
            url == "${Support.INTERNAL}://retry" -> navigate(t, target)
            url == "${Support.INTERNAL}://back" -> {
                t.internalFor = null
                val wv = t.webView
                if (wv != null && wv.canGoBack()) wv.goBack() else {
                    wv?.let(::destroyWebView)
                    t.webView = null
                    t.url = Store.NEWTAB
                    t.title = "New Tab"
                    layoutViews()
                }
            }
            url.startsWith("${Support.INTERNAL}://allow-http/") -> app.https.redeemNonce(url.substringAfterLast('/'))?.let {
                t.internalFor = null
                t.webView?.loadUrl(it)
            }
        }
        requestRender()
    }

    fun onPageStarted(t: PageTab, url: String) {
        if (url == "about:blank" && t.url == "about:blank") return
        t.offline = false
        // Requests to the previous page (save, grab links, element picker) end with it.
        pendingOffline.remove(t.id)
        pendingGrabs.remove(t.id)
        pendingPicks.remove(t.id)
        t.url = url
        t.pageHost = Hosts.hostOf(url)
        t.title = t.pageHost ?: url
        t.readerAvailable = false
        t.readerActive = false
        t.playingAudio = false
        t.favicon = ""
        if (t === activeTab) {
            streams.clear()
            blockedCount = 0
            siteDataCleared = false
        }
        applySitePolicy(t, t.pageHost ?: "")
        // A navigation the host did not see first (history, form post, reload): the start of this
        // document has passed, so the scriptlets run now, once; later loads get them at the start.
        installScriptlets(t, url)?.let { t.webView?.evaluateJavascript(it, null) }
        if (t.muted) t.webView?.evaluateJavascript("window.__shunnoSetMuted && window.__shunnoSetMuted(true)", null)
        requestRender()
    }

    fun onUrlChanged(t: PageTab, url: String) {
        t.url = url
        t.pageHost = Hosts.hostOf(url)
        scheduleYouTube(t)
        requestRender()
    }

    fun onPageFinished(t: PageTab, url: String, title: String) {
        app.https.committed(url)
        if (title.isNotBlank()) t.title = title
        if (!t.incognito && Hosts.isHttpUrl(url)) app.store.recordVisit(t.title, url)
        scheduleYouTube(t)
        requestRender()
    }

    fun onMainFrameError(t: PageTab, url: String) {
        val httpUrl = app.https.upgradeFailed(url)
        when {
            httpUrl != null -> showInternal(t, httpUrl, Support.httpsWarning(httpUrl, app.https.issueNonce(httpUrl)))
            !online() -> {
                showInternal(t, url, Support.offlinePage(url))
                t.offline = true
            }
        }
    }

    fun onCertificateError(t: PageTab, url: String) {
        val httpUrl = app.https.upgradeFailed(url)
        if (httpUrl != null) showInternal(t, httpUrl, Support.httpsWarning(httpUrl, app.https.issueNonce(httpUrl)))
        else showInternal(t, url, Support.certPage(url))
    }

    fun onRenderGone(t: PageTab) {
        t.webView?.let { (it.parent as? ViewGroup)?.removeView(it); it.destroy() }
        t.webView = null
        t.savedState = null
        t.playingAudio = false
        shownPages = emptyList()
        keptPages = emptyList()
        if (t === mediaTab) stopMedia()
        // No automatic reload: the page that crashed would crash again.
        val i = tabs.indexOf(t)
        if (i == active || i == splitTab) ui.post { showInternal(t, t.url, Support.crashPage(t.url)); layoutViews() }
    }

    fun onAdBlocked(t: PageTab) {
        if (t === activeTab) {
            blockedCount++
            requestRender()
        }
    }

    /** Windows `WebResourceRequested` stream hook → Streams list and the page's floating pill. */
    fun onNativeStream(t: PageTab, url: String) {
        if (isYtChunk(t, url)) return
        if (t !== activeTab || streams.any { it.optString("url") == url } || !Support.pageMayTarget(t.url, url)) return
        val name = url.substringBefore('?').substringAfterLast('/').ifBlank { "Media Stream" }
        streams.add(0, JSONObject().put("url", url).put("name", name).put("size_label", "Stream"))
        while (streams.size > 25) streams.removeAt(streams.size - 1)
        val ext = "." + name.substringAfterLast('.', "MP4").uppercase()
        val payload = JSONObject().put("url", url).put("ext", ext).put("name", t.title).put("size_label", "Stream")
        t.webView?.evaluateJavascript("if (window.__shunnoOnNativeStream) window.__shunnoOnNativeStream($payload);", null)
        requestRender()
    }

    // =====================================================================================
    // YouTube, TubeMate style: quality list in the page pill and the Streams drawer
    // =====================================================================================

    private class YtEntry(val id: String, val title: String, val options: List<YouTube.Option>)
    private val ytCache = HashMap<Long, YtEntry>()
    private val ytScheduled = HashMap<Long, Runnable>()

    /** The YouTube player's own media requests (SABR or range chunks): not downloadable on their own. */
    private fun isYtChunk(t: PageTab, url: String) =
        YouTube.videoId(t.url) != null && Hosts.hostOf(url)?.endsWith("googlevideo.com") == true

    private fun scheduleYouTube(t: PageTab) {
        val id = YouTube.videoId(t.url) ?: return
        if (ytCache[t.id]?.id == id) return
        ytScheduled.remove(t.id)?.let(ui::removeCallbacks)
        val r = Runnable { ytScheduled.remove(t.id); youtubeFor(t, null) }
        ytScheduled[t.id] = r
        ui.postDelayed(r, 1500) // ytcfg (visitor id) is ready by then; rapid navigation is coalesced
    }

    /** Resolves the current video's qualities, then runs [then] on the UI thread. */
    private fun youtubeFor(t: PageTab, then: ((YtEntry) -> Unit)?, videoId: String? = null, onError: ((String) -> Unit)? = null) {
        val id = videoId ?: YouTube.videoId(t.url) ?: return
        val wv = t.webView?.takeIf { YouTube.videoId(t.url) != null }
        if (wv == null) {
            resolveYt(t, id, null, then, onError)
            return
        }
        wv.evaluateJavascript(YT_PAGE_JS) { raw ->
            val o = runCatching { JSONObject(JSONArray("[$raw]").getString(0)) }.getOrNull()
            val visitor = o?.optString("v")?.takeIf { it.matches(Regex("[A-Za-z0-9%_=-]{8,256}")) }
            val playerUrl = o?.optString("p")?.takeIf { it.startsWith("/s/player/") }
            // The page switches videos without reloading: use its answer only when it is for this video.
            val resp = o?.optJSONObject("r")?.takeIf { it.optJSONObject("videoDetails")?.optString("videoId") == id }
            val state = resp?.let { YouTubeResolver.PageState(it.toString(), playerUrl, synchronized(ytPot) { ytPot[potKey(t, id)] }, wv.settings.userAgentString) }
            resolveYt(t, id, visitor, then, onError, playerUrl, state)
        }
    }

    private fun resolveYt(t: PageTab, id: String, visitor: String?, then: ((YtEntry) -> Unit)?, onError: ((String) -> Unit)? = null, playerUrl: String? = null, state: YouTubeResolver.PageState? = null) {
        app.scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val r = runCatching { YouTubeResolver.resolve(id, visitor, fresh = false, incognito = t.incognito, page = pageTransport(t), pagePlayerUrl = playerUrl, pageState = state) }
            ui.post {
                r.onSuccess { p ->
                    val e = YtEntry(id, p.title, YouTube.options(p))
                    if (YouTube.videoId(t.url) == id) {
                        ytCache[t.id] = e
                        addYtStreams(t, e)
                    }
                    then?.invoke(e)
                }.onFailure { err ->
                    Diag.log("youtube", "$id resolve failed: ${err.javaClass.simpleName}: ${err.message}", t.incognito)
                    val m = (err as? YouTube.UnavailableException)?.message ?: "Could not read this YouTube video (${err.message ?: err.javaClass.simpleName}). Check the connection and try again."
                    if (onError != null) {
                        onError(m)
                    } else if (then != null) {
                        menuNote = m
                        app.downloads.addFailed("YouTube $id", YouTube.specUrl(id, "0"), m, t.incognito)
                        openDownloads()
                    }
                }
            }
        }
    }

    private fun addYtStreams(t: PageTab, e: YtEntry) {
        for (o in e.options.asReversed()) {
            val url = YouTube.specUrl(e.id, o.itags.joinToString("+"))
            val size = if (o.bytes > 0) Support.size(o.bytes) else "YouTube"
            val payload = JSONObject().put("url", url).put("ext", "." + o.ext.uppercase()).put("name", o.label).put("size_label", size)
            t.webView?.evaluateJavascript("if (window.__shunnoOnNativeStream) window.__shunnoOnNativeStream($payload);", null)
            if (t === activeTab && streams.none { it.optString("url") == url }) streams.add(0, JSONObject().put("url", url).put("name", "${o.label} · ${e.title}").put("size_label", size))
        }
        while (streams.size > 40) streams.removeAt(streams.size - 1)
        requestRender()
    }

    /**
     * Downloads started on a YouTube page. Windows hands "Best quality", "Audio" and "FLAC" to yt-dlp;
     * here they pick from the resolved list. A captured player chunk is mapped to its itag's quality.
     * Returns true when handled.
     */
    private fun youtubeRoute(t: PageTab, url: String, via: String, threads: Int, dup: String = "CHECK", delay: Long? = null): Boolean {
        YouTube.parseSpec(url)?.let { (id, itags) ->
            val e = ytCache[t.id]?.takeIf { it.id == id }
            val o = e?.options?.firstOrNull { it.itags == itags }
            if (e != null && o != null) {
                askNotificationPermission()
                app.downloads.enqueue(url, threads, "https://www.youtube.com/", cookiesFor(t), dup, delay, t.incognito, YouTube.fileName(e.title, o), null)
                openDownloads()
                return true
            }
            return false // not in this tab's list: the generic path enqueues it with a default name
        }
        // A watch, shorts or youtu.be link added as a download: best quality, as TubeMate does with a pasted link.
        YouTube.videoId(url)?.let { pasted ->
            // The page pill's "this video" row (the page's own URL): the TubeMate quality list.
            if (via == "page" && pasted == YouTube.videoId(t.url)) {
                showVideoChooser(t)
                return true
            }
            if (via.isEmpty() || via == "page" || via == "page-audio" || via == "page-flac") {
                youtubeFor(t, { e -> pickAndEnqueue(t, e, null, via, threads, delay) }, videoId = pasted)
                return true
            }
        }
        if (YouTube.videoId(t.url) == null) return false
        val chunk = Hosts.hostOf(url)?.endsWith("googlevideo.com") == true
        val pageRow = via == "page" || via == "page-audio" || via == "page-flac"
        if (!chunk && !pageRow) return false
        val itag = if (chunk) Regex("[?&]itag=(\\d+)").find(url)?.groupValues?.get(1)?.toIntOrNull() else null
        if (via == "page" && itag == null) {
            showVideoChooser(t) // TubeMate: pick the quality
            return true
        }
        youtubeFor(t, { e -> pickAndEnqueue(t, e, itag, via, threads, delay) })
        return true
    }

    // ---- TubeMate style quality chooser (YouTube and Vimeo) -----------------------------------
    private var chooser: android.app.AlertDialog? = null

    private fun dialogBuilder() = android.app.AlertDialog.Builder(this, if (isDark()) android.R.style.Theme_DeviceDefault_Dialog_Alert else android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)

    /** Download button on a video page: the list of qualities, or the reason there is none. */
    private fun showVideoChooser(t: PageTab) {
        chooser?.dismiss()
        val ytId = YouTube.videoId(t.url)
        if (ytId != null) {
            ytCache[t.id]?.takeIf { it.id == ytId }?.let { e -> listYouTube(t, e); return }
            val wait = dialogBuilder().setTitle("YouTube").setMessage("Reading the available qualities…").setNegativeButton(android.R.string.cancel, null).show()
            chooser = wait
            if (ytBlocked.contains(potKey(t, ytId))) {
                wait.dismiss()
                captureChooser(t, ytId)
                return
            }
            youtubeFor(t, { e -> if (wait.isShowing) { wait.dismiss(); listYouTube(t, e) } }, onError = { m ->
                if (wait.isShowing) wait.dismiss()
                // YouTube refused the separate request ("not a bot"): download what the page's own player gets.
                Diag.log("youtube", "$ytId: separate request refused, using the page player's streams", t.incognito)
                ytBlocked.add(potKey(t, ytId))
                captureChooser(t, ytId)
            })
            return
        }
        if (isVimeoPage(t)) {
            val e = vimeoCache[t.id]
            when {
                e == null -> errorDialog("Vimeo", "Start the video once so Shunno can read it, then tap download again.")
                e.options.isEmpty() -> errorDialog("Can't download this video", e.error ?: "Vimeo offered no downloadable stream for this video.")
                else -> chooser = dialogBuilder().setTitle(e.title.take(80))
                    .setItems(e.options.map { it.label }.toTypedArray()) { _, i ->
                        val o = e.options[i]
                        askNotificationPermission()
                        app.downloads.enqueue(o.url, g.defaultThreads, "https://vimeo.com/", cookiesFor(t), "CHECK", null, t.incognito, "${e.title} (${o.label.replace(' ', '_')}).mp4", o.mime, true)
                        toast("Downloading ${o.label}")
                    }.setNegativeButton(android.R.string.cancel, null).show()
            }
            return
        }
        openStreamsPanel(t)
    }

    // ---- IDM style YouTube: the page player's own streams ----------------------------------------
    private val ytBlocked = HashSet<String>()
    private val ytStreams = HashMap<String, LinkedHashMap<Int, PlayerCapture.Stream>>()
    private val ytStreamLogged = HashSet<String>()
    private val ytSabr = HashSet<String>()
    private val ytPot = LinkedHashMap<String, String>()

    private val MAX_PLAYLIST_TEXT = 4 * 1024 * 1024

    /** Proof of origin tokens of private tabs are kept apart from normal ones. */
    private fun potKey(t: PageTab, id: String) = if (t.incognito) "p|$id" else id

    /** Network thread hop: every googlevideo.com request of a YouTube tab. */
    fun onPlayerStream(t: PageTab, url: String, method: String) {
        val id = YouTube.videoId(t.url) ?: return
        val st = PlayerCapture.parse(url, method)
        if (!url.substringBefore('?').endsWith("/videoplayback")) return // pings (generate_204) and the like
        // TubeMate's method: the page player's proof of origin token, added to the page's own addresses.
        PlayerCapture.potOf(url)?.let { p -> synchronized(ytPot) { ytPot[potKey(t, id)] = p; if (ytPot.size > 20) ytPot.remove(ytPot.keys.first()) } }
        if (ytStreamLogged.add(potKey(t, id))) {
            val q = url.substringAfter('?', "")
            Diag.log(
                "youtube",
                "$id player stream: method=$method path=${url.substringBefore('?').substringAfter(".com")} itag=${st?.itag ?: "none"} sabr=${st?.sabr ?: q.contains("sabr=1")} " +
                    "mime=${st?.mime} range=${st?.hadRange} pot=${q.contains("pot=")} n=${q.contains("&n=")}",
                t.incognito,
            )
        }
        if (st == null) {
            // A media request without a format id is SABR: the format is chosen in the request body.
            if (method.equals("POST", true) || url.contains("sabr=1")) ytSabr.add(potKey(t, id))
            return
        }
        if (st.sabr) {
            ytSabr.add(potKey(t, id))
            return
        }
        val m = ytStreams.getOrPut(potKey(t, id)) { LinkedHashMap() }
        m[st.itag] = st
        if (ytStreams.size > 20) ytStreams.remove(ytStreams.keys.first())
    }

    private fun captureChooser(t: PageTab, id: String) {
        t.webView?.evaluateJavascript(YT_META_JS) { raw ->
            val o = runCatching { JSONObject(JSONArray("[$raw]").getString(0)) }.getOrNull()
            val meta = o?.optJSONArray("f")?.let { runCatching { PlayerCapture.parseMeta(it.toString()) }.getOrNull() }.orEmpty()
            Diag.log("youtube", "$id page player: status=${o?.optString("s")} formats=${meta.size} sabrUrl=${o?.optBoolean("sabr")} levels=${o?.optJSONArray("levels")}", t.incognito)
            if (potKey(t, id) in ytSabr) {
                errorDialog("Can't download this video here", "On your connection YouTube streams this video with its newer protocol (SABR), which has no file addresses to save. Sign in to YouTube in Shunno (open youtube.com, tap Sign in) and try again: Shunno can then ask YouTube with your own session.")
                return@evaluateJavascript
            }
            val heights = PlayerCapture.heights(meta).ifEmpty { listOf(1080, 720, 480, 360) }
            val title = o?.optString("t").orEmpty().ifBlank { t.title }.removeSuffix(" - YouTube")
            val labels = heights.map { "${it}p video" } + "Audio only"
            chooser = dialogBuilder().setTitle(title.take(80))
                .setItems(labels.toTypedArray()) { _, i -> captureDownload(t, id, title, meta, heights.getOrNull(i)) }
                .setNegativeButton(android.R.string.cancel, null).show()
        }
    }

    /** Switches the page player to [height] (null: audio only), waits for its file requests, downloads them. */
    private fun captureDownload(t: PageTab, id: String, title: String, meta: List<PlayerCapture.Meta>, height: Int?) {
        val q = PlayerCapture.qualityName(height ?: 144)
        t.webView?.evaluateJavascript(YT_QUALITY_JS.replace("__Q__", q), null)
        toast(if (height != null) "Preparing ${height}p…" else "Preparing audio…")
        val heightOf = meta.associate { it.itag to it.height }
        val started = System.currentTimeMillis()
        fun attempt() {
            val got = ytStreams[potKey(t, id)].orEmpty().values
            val audio = got.lastOrNull { it.isAudio }
            val videos = got.filter { it.isVideo }
            val exact = videos.lastOrNull { heightOf[it.itag] == height }
            val waited = System.currentTimeMillis() - started
            if (potKey(t, id) in ytSabr) {
                errorDialog("Can't download this video here", "On your connection YouTube streams this video with its newer protocol (SABR), which has no file addresses to save. Sign in to YouTube in Shunno (open youtube.com, tap Sign in) and try again: Shunno can then ask YouTube with your own session.")
                return
            }
            val video = exact ?: if (waited > CAPTURE_WAIT_MS) videos.maxByOrNull { heightOf[it.itag] ?: 0 } else null
            val ready = if (height == null) audio != null else video != null && audio != null
            if (!ready) {
                if (waited < CAPTURE_WAIT_MS + 3000) ui.postDelayed(::attempt, 500)
                else {
                    Diag.log("youtube", "$id capture timed out: streams=${got.map { "${it.itag}:${it.mime}" }}", t.incognito)
                    errorDialog("Couldn't prepare the download", "The player did not load this quality. Let the video play for a few seconds, then try again.")
                }
                return
            }
            askNotificationPermission()
            val safeTitle = title.ifBlank { "YouTube $id" }
            if (height == null) {
                val ext = if (audio!!.mime.contains("webm")) "webm" else "m4a"
                app.downloads.enqueue(audio.url, g.defaultThreads, "https://m.youtube.com/", cookiesFor(t), "CHECK", null, t.incognito, "$safeTitle (audio).$ext", audio.mime, true)
                toast("Downloading audio")
            } else {
                val h = heightOf[video!!.itag] ?: height
                if (h != height) toast("${height}p was not offered by the player; saving ${h}p")
                app.downloads.enqueueDash(video.url, audio!!.url, "$safeTitle (${h}p)", "https://m.youtube.com/", cookiesFor(t), t.incognito)
                toast("Downloading ${h}p")
            }
            Diag.log("youtube", "$id capture download: video=${video?.itag} audio=${audio?.itag}", t.incognito)
        }
        ui.postDelayed(::attempt, 800)
    }

    private fun listYouTube(t: PageTab, e: YtEntry) {
        if (e.options.isEmpty()) {
            errorDialog("Can't download this video", "YouTube offered no downloadable formats for this video.")
            return
        }
        val labels = e.options.map { o -> if (o.bytes > 0) "${o.label}   ${Support.size(o.bytes)}" else o.label }
        // Only the combined file (video with sound, usually 360p): the separate quality files are
        // streamed with SABR on this connection and have no address to save.
        if (e.options.none { !it.audioOnly && it.itags.size == 2 }) {
            Diag.log("youtube", "${e.id} only combined formats offered: ${e.options.map { it.label }}", t.incognito)
            toast("YouTube offers only this quality to download here. Signing in to YouTube in Shunno may unlock the others.")
        }
        chooser = dialogBuilder().setTitle(e.title.take(80))
            .setItems(labels.toTypedArray()) { _, i ->
                val o = e.options[i]
                askNotificationPermission()
                app.downloads.enqueue(YouTube.specUrl(e.id, o.itags.joinToString("+")), g.defaultThreads, "https://www.youtube.com/", cookiesFor(t), "CHECK", null, t.incognito, YouTube.fileName(e.title, o), null)
                toast("Downloading ${o.label}")
            }.setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun errorDialog(title: String, message: String) {
        val b = dialogBuilder().setTitle(title).setMessage(message)
            .setNeutralButton("Share diagnostics") { _, _ -> onChromeMessage("ANDROID_DIAG") }
        // YouTube's "confirm you're not a bot": signing in is what YouTube asks for (and what yt-dlp does).
        if (message.contains("Sign in to YouTube") && activeTab?.incognito == false) {
            b.setPositiveButton("Sign in to YouTube") { _, _ ->
                activeTab?.let { navigate(it, "https://accounts.google.com/ServiceLogin?service=youtube&continue=" + java.net.URLEncoder.encode("https://m.youtube.com/", "UTF-8")) }
            }.setNegativeButton(android.R.string.cancel, null)
        } else {
            b.setPositiveButton(android.R.string.ok, null)
        }
        chooser = b.show()
    }

    /**
     * An Android System WebView far behind current Chrome misses crash and security fixes (the owner's
     * phone ran 131, from November 2024, two years old). Asked once per installed WebView version.
     */
    /** Private tabs keep their cookies and storage in a separate WebView profile; older WebViews have none. */
    private fun privateUnsupported() {
        val pkg = WebView.getCurrentWebViewPackage()
        Diag.log("private", "no WebView profile support: ${pkg?.packageName} ${pkg?.versionName}")
        drawerOpen = false; layoutViews()
        dialogBuilder().setTitle("Private tabs are not available")
            .setMessage("A private tab keeps its cookies, logins and site data apart from your other tabs and deletes them when it closes. Android System WebView ${pkg?.versionName ?: ""} on this device cannot keep them apart, so Shunno does not open a tab that only looks private. Update Android System WebView in Google Play, then try again.")
            .setPositiveButton("Open Google Play") { _, _ ->
                val id = pkg?.packageName ?: "com.google.android.webview"
                runCatching { startActivity(Intent(Intent.ACTION_VIEW, "market://details?id=$id".toUri())) }
                    .onFailure { activeTab?.let { navigate(it, "https://play.google.com/store/apps/details?id=$id") } }
            }
            .setNegativeButton("OK", null).show()
    }

    private fun checkWebViewVersion() {
        val pkg = WebView.getCurrentWebViewPackage() ?: return
        val major = pkg.versionName?.substringBefore('.')?.toIntOrNull() ?: return
        if (major >= MIN_WEBVIEW_MAJOR) return
        val mark = java.io.File(filesDir, "webview.warned")
        if (runCatching { mark.readText() }.getOrNull() == pkg.versionName) return
        mark.writeText(pkg.versionName.orEmpty())
        Diag.log("webview", "out of date: ${pkg.packageName} ${pkg.versionName}")
        dialogBuilder().setTitle("Update Android System WebView")
            .setMessage("Shunno shows pages with Android System WebView ${pkg.versionName}, which is about two years out of date. Old versions crash on some sites and miss security fixes. Update it in Google Play (it is free and updates in the background).")
            .setPositiveButton("Open Google Play") { _, _ ->
                runCatching { startActivity(Intent(Intent.ACTION_VIEW, "market://details?id=${pkg.packageName}".toUri())) }
                    .onFailure { activeTab?.let { navigate(it, "https://play.google.com/store/apps/details?id=${pkg.packageName}") } }
            }
            .setNegativeButton("Later", null).show()
    }

    private fun pickAndEnqueue(t: PageTab, e: YtEntry, itag: Int?, via: String, threads: Int, delay: Long?) {
        val o = when {
            itag != null -> e.options.firstOrNull { itag in it.itags } ?: YouTube.best(e.options)
            via == "page-audio" || via == "page-flac" -> YouTube.bestAudio(e.options)
            else -> YouTube.best(e.options)
        }
        if (o == null) {
            menuNote = "YouTube offered no downloadable formats for this video."
            app.downloads.addFailed(e.title, YouTube.specUrl(e.id, "0"), menuNote, t.incognito)
            openDownloads()
            return
        }
        if (via == "page-flac") menuNote = "FLAC conversion needs FFmpeg, which Android cannot run. Saved the original audio track instead (no quality loss, no conversion)."
        askNotificationPermission()
        app.downloads.enqueue(YouTube.specUrl(e.id, o.itags.joinToString("+")), threads, "https://www.youtube.com/", cookiesFor(t), "CHECK", delay, t.incognito, YouTube.fileName(e.title, o), null)
        openDownloads()
    }

    // ---- Page transport for the YouTube resolver ----------------------------------------------
    private val netWaits = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.CompletableFuture<Pair<Int, String>>>()

    /** Runs on a background thread; the request itself is made by the YouTube page (see page_shim.js). */
    private fun pageTransport(t: PageTab): YouTubeResolver.PageTransport? {
        if (Hosts.hostOf(t.url)?.let { it == "youtube.com" || it.endsWith(".youtube.com") } != true) return null
        return YouTubeResolver.PageTransport { path, body, headers, auth ->
            val id = java.util.UUID.randomUUID().toString()
            val f = java.util.concurrent.CompletableFuture<Pair<Int, String>>()
            netWaits[id] = f
            val js = "window.$netFn && window.$netFn(${JSONObject.quote(id)}, ${JSONObject.quote(path)}, ${JSONObject.quote(body)}, ${JSONObject(headers.toMap())}, $auth)"
            ui.post { t.webView?.evaluateJavascript(js, null) ?: f.complete(null) }
            try {
                f.get(15, java.util.concurrent.TimeUnit.SECONDS)
            } catch (_: Exception) {
                null
            } finally {
                netWaits.remove(id)
            }
        }
    }

    // ---- Vimeo ---------------------------------------------------------------------------------
    private class VmOption(val label: String, val url: String, val mime: String?, val height: Int)
    private class VmEntry(val id: String, val title: String, val options: List<VmOption>, val error: String?)
    private val vimeoCache = HashMap<Long, VmEntry>()

    /** The player config the page loaded: progressive MP4 files, or HLS qualities; DRM is reported. */
    private fun onVimeoConfig(t: PageTab, json: String) {
        val cfg = runCatching { Vimeo.parseConfig(json) }.getOrElse { Diag.error("vimeo", it); return }
        if (vimeoCache[t.id]?.id == cfg.id && vimeoCache[t.id]?.options?.isNotEmpty() == true) return
        app.scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val entry = try {
                val opts = ArrayList<VmOption>()
                cfg.progressive.forEach { opts += VmOption("${it.label} MP4", it.url, "video/mp4", it.height) }
                var error: String? = null
                if (opts.isEmpty() && cfg.hls != null) {
                    val master = httpText(cfg.hls, "https://vimeo.com/")
                    val m = if (Hls.isMaster(master)) Hls.parseMaster(cfg.hls, master) else null
                    val first = m?.let { Hls.pick(it, null) }
                    // A DRM stream is refused here, before anything is downloaded.
                    try {
                        first?.let { Hls.parseMedia(it.uri, httpText(it.uri, "https://vimeo.com/")) }
                        m?.variants?.map { it.height }?.distinct()?.sortedDescending()?.forEach { h ->
                            opts += VmOption(if (h > 0) "${h}p MP4" else "Best MP4", Hls.withHeight(cfg.hls, h.takeIf { it > 0 }), "application/vnd.apple.mpegurl", h)
                        }
                    } catch (e: Hls.DrmException) {
                        error = e.message
                    }
                } else if (opts.isEmpty()) {
                    error = if (cfg.drm) Hls.DRM_MESSAGE else "Vimeo offered no downloadable stream for this video."
                }
                Diag.log("vimeo", "${cfg.id}: ${opts.size} options${error?.let { ", $it" } ?: ""}", t.incognito)
                VmEntry(cfg.id, cfg.title, opts, error)
            } catch (e: Exception) {
                Diag.error("vimeo", e)
                VmEntry(cfg.id, cfg.title, emptyList(), "Could not read this Vimeo video (${e.message}).")
            }
            ui.post {
                vimeoCache[t.id] = entry
                for (o in entry.options.asReversed()) {
                    val payload = JSONObject().put("url", o.url).put("ext", ".MP4").put("name", o.label).put("size_label", "Vimeo")
                    t.webView?.evaluateJavascript("if (window.__shunnoOnNativeStream) window.__shunnoOnNativeStream($payload);", null)
                    if (t === activeTab && streams.none { it.optString("url") == o.url }) streams.add(0, JSONObject().put("url", o.url).put("name", "${o.label} · ${entry.title}").put("size_label", "Vimeo"))
                }
                requestRender()
            }
        }
    }

    private fun isVimeoPage(t: PageTab) = Vimeo.videoId(t.url) != null || Hosts.hostOf(t.url)?.let { it == "vimeo.com" || it.endsWith(".vimeo.com") } == true

    /** Vimeo page rows ("This video", "Audio") and pasted Vimeo links. Returns true when handled. */
    private fun vimeoRoute(t: PageTab, url: String, via: String, threads: Int): Boolean {
        val pageRow = via.startsWith("page") && isVimeoPage(t)
        val pasted = Vimeo.videoId(url)
        // The player's own stream requests (not thumbnails or other files on vimeocdn.com).
        val path = url.substringBefore('?').lowercase()
        val streamLike = path.endsWith(".m3u8") || path.endsWith(".m4s") || path.endsWith(".mp4") || path.contains("/playlist") || path.contains("/range/")
        val vimeoCdn = streamLike && Hosts.hostOf(url)?.endsWith("vimeocdn.com") == true && isVimeoPage(t) && vimeoCache[t.id]?.options?.none { it.url == url } != false
        if (!pageRow && pasted == null && !vimeoCdn) return false
        val e = vimeoCache[t.id]
        when {
            e != null && (pasted == null || pasted == e.id) -> {
                val o = e.options.firstOrNull()
                if (o == null) {
                    app.downloads.addFailed(e.title, url, e.error ?: "Vimeo offered no downloadable stream for this video.", t.incognito)
                } else {
                    askNotificationPermission()
                    app.downloads.enqueue(o.url, threads, "https://vimeo.com/", cookiesFor(t), "CHECK", null, t.incognito, "${e.title} (${o.label.replace(' ', '_')}).mp4", o.mime, true)
                }
                openDownloads()
            }
            pasted != null && Vimeo.videoId(t.url) != pasted -> {
                app.downloads.addFailed("Vimeo $pasted", url, "Open this Vimeo video in Shunno and start it, then use its download button (Vimeo only gives the video to its own page).", t.incognito)
                openDownloads()
            }
            else -> toast("Start the video once so Shunno can read it, then tap download again.")
        }
        return true
    }

    /**
     * A Vimeo playlist: redirects followed by hand, each address checked like a download
     * ([Hosts.mayConnect]), and at most 4 MB read.
     */
    private fun httpText(start: String, referer: String): String {
        var url = start
        repeat(6) {
            if (!Hosts.mayConnect(url, null)) throw IOException("blocked: the address leads to the local network")
            val c = java.net.URL(url).openConnection() as java.net.HttpURLConnection
            try {
                c.instanceFollowRedirects = false
                c.connectTimeout = 15_000
                c.readTimeout = 20_000
                app.downloads.userAgent?.let { c.setRequestProperty("User-Agent", it) }
                c.setRequestProperty("Referer", referer)
                val code = c.responseCode
                if (code in 300..399) {
                    url = java.net.URI(url).resolve(c.getHeaderField("Location")?.trim() ?: throw IOException("Redirect without an address")).toString()
                    return@repeat
                }
                if (code !in 200..299) throw IOException("HTTP $code")
                val out = java.io.ByteArrayOutputStream()
                c.inputStream.use { input ->
                    val buf = ByteArray(32 * 1024)
                    while (out.size() < MAX_PLAYLIST_TEXT) {
                        val n = input.read(buf, 0, minOf(buf.size, MAX_PLAYLIST_TEXT - out.size()))
                        if (n < 0) break
                        out.write(buf, 0, n)
                    }
                }
                return out.toString("UTF-8")
            } finally {
                c.disconnect()
            }
        }
        throw IOException("Too many redirects")
    }

    /** Streams panel rows: files and media, and video pages Shunno can resolve; not every link on the page. */
    private fun looksDownloadable(u: String): Boolean {
        if (YouTube.videoId(u) != null || Vimeo.videoId(u) != null) return true
        val ext = FileNames.extensionOf(u.substringBefore('#').substringBefore('?').substringAfterLast('/')) ?: return false
        return ext in DOWNLOADABLE_EXT
    }

    /** Streams panel with the page's media (pages that are not YouTube or Vimeo). */
    private fun openStreamsPanel(t: PageTab) {
        if (YouTube.videoId(t.url) != null && ytCache[t.id]?.id != YouTube.videoId(t.url)) youtubeFor(t, { _ -> requestRender() })
        drawerOpen = true
        layoutViews()
        evalChrome("if (window.openDrawer) window.openDrawer('streams'); else toggleDrawer('streams');")
        if (streams.isEmpty() && YouTube.videoId(t.url) == null) send("GRAB_PAGE_LINKS")
        requestRender()
    }

    private fun send(cmd: String) = onChromeMessage(cmd)


    private fun openDownloads() {
        drawerOpen = true
        layoutViews()
        evalChrome("if (window.openDrawer) window.openDrawer('downloads');")
        requestRender()
    }

    // =====================================================================================
    // Messages from the page script (content_guard), Windows main.rs ~5600-6100
    // =====================================================================================

    private fun onPageMessage(t: PageTab, msg: String) {
        val pageUrl = t.url
        when {
            msg == "AD_BLOCKED" -> onAdBlocked(t)
            msg.startsWith("FIND_COUNT:") -> msg.substringAfter(':').split('|').let {
                findCurrent = it.getOrNull(0)?.toIntOrNull() ?: 0
                findTotal = it.getOrNull(1)?.toIntOrNull() ?: 0
            }
            msg.startsWith("SITE_DATA_CLEARED:") -> siteDataCleared = true
            msg.startsWith("READER_AVAILABLE:") -> t.readerAvailable = msg.endsWith("1")
            msg.startsWith("READER_PREFS:") -> GlobalSettings.validReaderPrefs(msg.substringAfter(':'))?.let { g.readerPrefs = it; app.store.saveGlobal() }
            msg.startsWith("READER_STATE:") -> t.readerActive = msg.endsWith("1")
            // Windows page script: speaker icon only. Background play uses MEDIA_STATE (page_shim),
            // which also follows unmuting (m.youtube.com starts muted).
            msg.startsWith("AUDIO_STATE:") -> {
                t.playingAudio = msg.endsWith("1")
                if (!t.playingAudio) onMediaState(t, false, false, false, null)
                requestRender()
            }
            msg.startsWith("MEDIA_STATE:") -> {
                val o = JSONObject(msg.substringAfter(':'))
                val ratio = Rational(o.optInt("w", 16).coerceAtLeast(1), o.optInt("h", 9).coerceAtLeast(1))
                onMediaState(t, o.optBoolean("p"), o.optBoolean("a"), o.optBoolean("v"), ratio)
            }
            msg.startsWith("PIP_HOLD:") -> Diag.log("pip", "${Hosts.hostOf(t.url)} paused itself in PiP; refused (${msg.substringAfter(':')})", t.incognito)
            msg.startsWith("PIP_REQ:") -> if (msg.endsWith("none")) toast("No video on this page.") else startPip(fromPage = true)
            msg.startsWith("NET:") -> msg.substringAfter(':').split('|', limit = 4).takeIf { it.size == 4 }?.let { (id, code, session, body) ->
                if (netWaits.containsKey(id)) Diag.log("youtube", "page request: HTTP $code, YouTube sign in used=${session == "1"}", t.incognito)
                netWaits.remove(id)?.complete((code.toIntOrNull() ?: 0) to body)
            }
            msg.startsWith("PROBE_STREAM:") -> json(msg)?.let { v ->
                val target = v.optString("url")
                if (Hosts.isHttpUrl(target) && Support.pageMayTarget(pageUrl, target) && !isYtChunk(t, target)) probeStream(t, target)
            }
            msg.startsWith("FLOAT_DL:") -> json(msg)?.let { v ->
                val url = v.optString("url")
                val via = v.optString("via")
                if (Hosts.isHttpUrl(url) && Support.pageMayTarget(pageUrl, url) && !youtubeRoute(t, url, via, v.optInt("threads", g.defaultThreads)) && !vimeoRoute(t, url, via, v.optInt("threads", g.defaultThreads))) {
                    val routed = when (via) { "page" -> "ytdlp:$url"; "page-audio" -> "ytdlp-audio:$url"; "page-flac" -> "ytdlp-flac:$url"; else -> url }
                    enqueueFor(t, routed, v.optInt("threads", g.defaultThreads), "CHECK", null, openDrawer = true, expectFile = true)
                }
            }
            msg.startsWith("KEY:") -> when (val k = msg.substringAfter(':')) {
                "zoom_in" -> setZoom(t, t.zoom + 0.1)
                "zoom_out" -> setZoom(t, t.zoom - 0.1)
                "zoom_reset" -> setZoom(t, 1.0)
                "f11" -> toggleFullscreen()
                "t" -> shortcut("new-tab")
                "w" -> shortcut("close-tab")
                "j" -> shortcut("downloads")
                "k" -> shortcut("palette")
                "next_tab" -> shortcut("next-tab")
                "prev_tab" -> shortcut("prev-tab")
                else -> if (k.isEmpty()) Unit
            }
            msg.startsWith("OFFLINE_HTML:") -> if (pendingOffline.remove(t.id)) json(msg)?.let { v ->
                val title = v.optString("title").ifBlank { "snapshot" }
                val uri = app.downloads.saveGenerated(FileNames.sanitize(title.replace(' ', '_') + ".html"), "text/html", v.optString("html").toByteArray())
                menuNote = if (uri != null) "Page saved to Download/Shunno." else "Could not save the page."
            }
            msg.startsWith("GRAB_RESULTS:") -> if (pendingGrabs.remove(t.id)) {
                runCatching { JSONArray(msg.substringAfter(':')) }.getOrNull()?.let { a ->
                    for (i in a.length() - 1 downTo 0) {
                        val it = a.optJSONObject(i) ?: continue
                        val u = it.optString("url")
                        if (Hosts.isHttpUrl(u) && Support.pageMayTarget(pageUrl, u) && !isYtChunk(t, u) && looksDownloadable(u) && streams.none { s -> s.optString("url") == u }) {
                            streams.add(0, JSONObject().put("url", u).put("name", it.optString("name", "Media Stream")).put("size_label", "Probing..."))
                            probeStream(t, u)
                        }
                    }
                    while (streams.size > 40) streams.removeAt(streams.size - 1)
                }
                drawerOpen = true
                layoutViews()
                evalChrome("toggleDrawer('streams');")
            }
            msg.startsWith("STREAM:") -> onNativeStream(t, msg.substringAfter(':'))
            msg.startsWith("PICK_FILTER:") -> if (pendingPicks.remove(t.id)) {
                val sel = json(msg)?.optString("selector").orEmpty()
                val rule = app.blocker.pickerRule(Hosts.hostOf(pageUrl) ?: "", sel)
                if (rule != null) {
                    val added = app.blocker.addUserRules(rule)
                    app.blocker.notice = if (added > 0) "Added to My Filters: $rule" else "Already in My Filters: $rule"
                    app.blocker.applyChange()
                } else {
                    app.blocker.notice = "That element cannot be hidden with a rule."
                }
            }
            msg == "PICK_DONE" -> pendingPicks.remove(t.id)
            msg.startsWith("COSMETIC:") -> if (t.adblock && Hosts.isHttpUrl(pageUrl)) json(msg)?.let { v ->
                fun take(k: String) = v.optJSONArray(k)?.let { a -> (0 until minOf(a.length(), 2000)).map { a.optString(it) }.filter { it.length <= 120 } } ?: emptyList()
                val claimed = v.optString("url")
                val matchUrl = if (Hosts.hostOf(claimed) == Hosts.hostOf(pageUrl)) claimed else pageUrl
                val css = app.blocker.cosmeticCss(matchUrl, take("classes"), take("ids"))
                if (css.isNotEmpty()) t.webView?.evaluateJavascript("window.__shunnoApplyCosmetic && window.__shunnoApplyCosmetic(${JSONObject.quote(css)});", null)
            }
            msg.startsWith("META:") -> json(msg)?.let { v ->
                v.optString("title").takeIf { it.isNotBlank() }?.let { t.title = it }
                v.optString("ua").takeIf { it.isNotBlank() }?.let { app.downloads.userAgent = it }
            }
            msg.startsWith("PEEK:") -> {
                val target = msg.substringAfter(':').trim()
                if (g.peekLinks && Hosts.isHttpUrl(target)) openPeek(t, Support.sanitizeUrl(target, g))
            }
            msg == "KEY_ESC" -> if (peek != null) closePeek()
            msg.startsWith("PERM:") -> msg.substringAfter(':').split('|').let { answerPermission(it[0].toLongOrNull() ?: 0, it.getOrNull(1) == "allow") }
            msg.startsWith("PW_OFFER:") -> if (g.savePasswords && !t.incognito) {
                val origin = Passwords.originOf(pageUrl)
                json(msg)?.let { v ->
                    val user = v.optString("u").take(256)
                    val pass = v.optString("p")
                    if (origin != null && pass.length <= 1024) app.passwords.offerKind(origin, user, pass)?.let { kind ->
                        app.passwords.offer = Passwords.Offer(origin, user, pass, kind)
                    }
                }
            }
            msg == "PW_QUERY" -> if (g.savePasswords) Passwords.originOf(pageUrl)?.let { origin ->
                val list = app.passwords.accountsFor(origin)
                if (list.length() > 0) t.webView?.evaluateJavascript("window.__shunnoPwAccounts && window.__shunnoPwAccounts($list);", null)
            }
            msg.startsWith("PW_FILL:") -> {
                val id = msg.substringAfter(':').toLongOrNull()
                val origin = Passwords.originOf(pageUrl)
                val c = id?.let { app.passwords.get(it) }
                if (c != null && origin != null && Passwords.sameSite(c.origin, origin)) {
                    t.webView?.evaluateJavascript("window.__shunnoPwFill && window.__shunnoPwFill(${JSONObject.quote(c.username)}, ${JSONObject.quote(c.password)});", null)
                }
                return
            }
            else -> return
        }
        requestRender()
    }

    private fun json(msg: String): JSONObject? = runCatching { JSONObject(msg.substringAfter(':')) }.getOrNull()

    private fun probeStream(t: PageTab, url: String) {
        app.scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val label = try {
                // The size goes back to the page, so the probe never follows a redirect and checks the
                // address (and what its name resolves to) like a download does.
                if (!Hosts.mayConnect(url, Hosts.localStartHost(t.url)?.takeIf { it == Hosts.hostOf(url) })) throw java.io.IOException("not public")
                val c = java.net.URL(url).openConnection() as java.net.HttpURLConnection
                c.instanceFollowRedirects = false
                c.connectTimeout = 10_000
                c.readTimeout = 10_000
                c.setRequestProperty("Range", "bytes=0-0")
                app.downloads.userAgent?.let { c.setRequestProperty("User-Agent", it) }
                c.setRequestProperty("Referer", t.url)
                cookieManagerFor(t)?.getCookie(url)?.let { c.setRequestProperty("Cookie", it) }
                try {
                    val total = io.github.asanaim.shunno.core.download.DownloadEngine.parseContentRangeTotal(c.getHeaderField("Content-Range"), 0)
                        .takeIf { it > 0 } ?: c.contentLengthLong.takeIf { c.responseCode == 200 && it > 0 }
                    if (total != null) Support.size(total) else "Stream"
                } finally {
                    c.disconnect()
                }
            } catch (_: Exception) {
                "Stream"
            }
            ui.post {
                streams.firstOrNull { it.optString("url") == url }?.put("size_label", label)
                val js = JSONObject().put("url", url).put("size_label", label)
                tabs.firstOrNull { it.id == t.id }?.webView?.evaluateJavascript("if (window.__shunnoOnStreamProbed) window.__shunnoOnStreamProbed($js);", null)
                requestRender()
            }
        }
    }

    // =====================================================================================
    // Toolbar commands (Windows ChromeIpc handler)
    // =====================================================================================

    private fun arg(cmd: String) = cmd.substringAfter(':')

    private fun onChromeMessage(cmd: String) = safely("ui ${cmd.substringBefore(':').take(24)}") { handleChromeMessage(cmd) }

    private fun handleChromeMessage(cmd: String) {
        val t = activeTab
        when {
            cmd.startsWith("CHROME_H:") -> {
                val h = arg(cmd).toDoubleOrNull()?.coerceIn(40.0, 200.0)?.roundToInt() ?: return
                if (h != chromeBarDp) {
                    chromeBarDp = h
                    layoutViews()
                }
                return
            }
            cmd.startsWith("NAV:") -> {
                siteDataCleared = false
                drawerOpen = false; engineMenuOpen = false; paletteOpen = false
                val clean = Support.sanitizeUrl(arg(cmd), g)
                streams.clear()
                t?.let {
                    if (clean == Store.NEWTAB) {
                        it.webView?.let(::destroyWebView)
                        it.webView = null
                        it.url = Store.NEWTAB
                        it.title = "New Tab"
                    } else {
                        it.title = Hosts.hostOf(clean) ?: clean
                        it.playingAudio = false
                        navigate(it, clean)
                    }
                }
                layoutViews()
            }
            cmd.startsWith("NAV_NEW_TAB:") -> {
                drawerOpen = false; engineMenuOpen = false; paletteOpen = false
                if (t?.isHome == true) onChromeMessage("NAV:" + arg(cmd)) else newTab(Support.sanitizeUrl(arg(cmd), g), false, active + 1)
                return
            }
            cmd == "NEW_INCOGNITO" && !WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE) ->
                // Never fall back to a normal tab: the user would believe they are private.
                privateUnsupported()
            cmd == "NEW_TAB" || cmd == "NEW_INCOGNITO" -> {
                evalChrome("window.__showHomeNow && window.__showHomeNow()")
                newTab(Store.NEWTAB, cmd == "NEW_INCOGNITO")
                evalChrome("window.__focusHomeSearch && window.__focusHomeSearch()")
            }
            cmd == "NEXT_TAB" || cmd == "PREV_TAB" -> if (tabs.isNotEmpty()) select(if (cmd == "NEXT_TAB") (active + 1) % tabs.size else (active + tabs.size - 1) % tabs.size)
            cmd.startsWith("REORDER_TAB:") -> arg(cmd).split('|').mapNotNull { it.toIntOrNull() }.takeIf { it.size == 2 }?.let { (from, to) ->
                if (from in tabs.indices && to in tabs.indices && from != to) {
                    val activeId = t?.id
                    tabs.add(to, tabs.removeAt(from))
                    active = tabs.indexOfFirst { it.id == activeId }.coerceAtLeast(0)
                    splitTab = null
                }
            }
            cmd.startsWith("SWITCH_TAB:") -> arg(cmd).toIntOrNull()?.let { drawerOpen = false; engineMenuOpen = false; paletteOpen = false; select(it) }
            cmd.startsWith("TOGGLE_MUTE_TAB:") -> arg(cmd).toIntOrNull()?.let { tabs.getOrNull(it) }?.let { tb ->
                tb.muted = !tb.muted
                tb.webView?.evaluateJavascript("window.__shunnoSetMuted && window.__shunnoSetMuted(${tb.muted})", null)
            }
            cmd == "CLOSE_ACTIVE_TAB" -> closeTab(active)
            cmd.startsWith("CLOSE_TAB:") -> arg(cmd).toIntOrNull()?.let(::closeTab)
            cmd == "CLOSED_TABS_GET" -> {
                val list = JSONArray().apply { closedTabs.reversed().take(15).forEach { put(JSONObject().put("title", it.title).put("url", it.url)) } }
                evalChrome("window.__setClosedTabs && window.__setClosedTabs($list);")
            }
            cmd == "REOPEN_CLOSED_TAB" || cmd.startsWith("REOPEN_CLOSED_TAB:") -> {
                val sel = if (cmd == "REOPEN_CLOSED_TAB") 0 else arg(cmd).toIntOrNull() ?: 0
                if (sel < closedTabs.size) closedTabs.removeAt(closedTabs.size - 1 - sel).let { newTab(it.url) }
            }
            cmd.startsWith("TOGGLE_PIN_TAB:") -> arg(cmd).toIntOrNull()?.takeIf { it in tabs.indices }?.let { i ->
                val activeId = t?.id
                val tb = tabs.removeAt(i)
                tb.pinned = !tb.pinned
                if (tb.pinned) tb.group = null
                tabs.add(if (tb.pinned) tabs.takeWhile { it.pinned }.size else tabs.size, tb)
                active = tabs.indexOfFirst { it.id == activeId }.coerceAtLeast(0)
                splitTab = null
            }
            cmd == "DUPLICATE_TAB" -> t?.let { src -> newTab(src.url, src.incognito, active + 1).group = src.group }
            cmd.startsWith("SET_SEARCH_ENGINE:") -> arg(cmd).toIntOrNull()?.takeIf { it in g.searchEngines.indices }?.let { g.activeSearchEngine = it; app.store.saveGlobal() }
            cmd.startsWith("ADD_SEARCH_ENGINE:") -> arg(cmd).split('|', limit = 2).takeIf { it.size == 2 }?.let { (n, u) ->
                // The result is shown as a toast: the menu note sits at the top of the menu, out of
                // sight of the Search Engines form, so a refused address looked like nothing happened.
                val name = n.trim().take(40)
                val q = SearchEngineEntry.normalizeTemplate(u)
                val message = when {
                    name.isEmpty() -> "Give the search engine a name."
                    q == null -> "Put %s where the search words go, for example https://duckduckgo.com/?q=%s"
                    SearchEngineEntry.isBlocked(q) -> "Bing is not available in Shunno."
                    g.searchEngines.any { it.queryUrl == q } -> "That search engine is already in the list."
                    else -> {
                        g.searchEngines.add(SearchEngineEntry(name, q))
                        g.activeSearchEngine = g.searchEngines.size - 1
                        app.store.saveGlobal()
                        evalChrome("(function(){var a=document.getElementById('new-se-name'),b=document.getElementById('new-se-url');if(a)a.value='';if(b)b.value='';})()")
                        "Added $name and made it the search engine."
                    }
                }
                toast(message)
            }
            cmd.startsWith("DEL_SEARCH_ENGINE:") -> arg(cmd).toIntOrNull()?.let { i ->
                if (g.searchEngines.size > 1 && i in g.searchEngines.indices) {
                    g.searchEngines.removeAt(i)
                    if (g.activeSearchEngine >= g.searchEngines.size) g.activeSearchEngine = 0
                    app.store.saveGlobal()
                }
            }
            cmd.startsWith("TOGGLE_SCRIPT:") -> {
                val sha = arg(cmd)
                if (!g.approvedScriptHashes.remove(sha)) g.approvedScriptHashes.add(sha)
                app.store.saveGlobal()
                tabs.filter { it.webView != null }.forEach(::rebuild)
            }
            cmd.startsWith("TOGGLE_GLOBAL:") -> toggleGlobal(arg(cmd))
            cmd == "CHECK_UPDATES" -> app.updater.check()
            cmd == "OPEN_RELEASES" -> newTab(Updater.RELEASES_PAGE)
            cmd == "RESTART_FOR_UPDATE" -> {
                saveSession()
                app.updater.install()
            }
            cmd == "UPDATE_FILTERS" -> app.blocker.updateNow()
            cmd.startsWith("FILTER_LIST:") -> arg(cmd).split('|').takeIf { it.size == 2 }?.let { (id, on) ->
                if (app.blocker.setList(id, on == "1")) {
                    app.blocker.notice = ""
                    app.blocker.applyChange()
                }
            }
            cmd.startsWith("FILTER_AUTO:") -> app.blocker.setAutoUpdate(arg(cmd) == "1")
            cmd.startsWith("FILTER_INTERVAL:") -> arg(cmd).toIntOrNull()?.let(app.blocker::setInterval)
            cmd == "FILTERS_USER_GET" -> evalChrome("window.__setUserFilters && window.__setUserFilters(${JSONObject.quote(app.blocker.userText())});")
            cmd.startsWith("FILTERS_USER_SAVE:") -> {
                val text = cmd.substringAfter(':')
                val bad = app.blocker.saveUserRules(text)
                val n = text.lines().count { it.isNotBlank() && !it.trim().startsWith("!") }
                app.blocker.notice = if (bad.isEmpty()) "Saved $n rule${if (n == 1) "" else "s"}." else
                    "Saved. ${bad.size} line${if (bad.size == 1) " was" else "s were"} not understood and skipped, first on line ${bad[0].first}: ${bad[0].second.take(80)}"
                app.blocker.applyChange()
            }
            cmd == "FILTERS_IMPORT" -> pickFile(RC_FILTERS_IMPORT, "text/*")
            cmd == "FILTERS_EXPORT" -> createFile(RC_FILTERS_EXPORT, "my-filters.txt", "text/plain")
            cmd == "PICK_ELEMENT" -> t?.takeIf { Hosts.isHttpUrl(it.url) }?.let {
                pendingPicks.add(it.id)
                it.webView?.evaluateJavascript("window.__shunnoPicker && window.__shunnoPicker(false)", null)
            }
            cmd == "PW_SAVE" || cmd == "PW_NEVER" || cmd == "PW_DISMISS" -> app.passwords.offer?.let { o ->
                app.passwords.offer = null
                if (cmd == "PW_SAVE") app.passwords.upsert(o.origin, o.username, o.password)
                if (cmd == "PW_NEVER") app.passwords.addNever(o.origin)
            }
            cmd.startsWith("PW_DELETE:") -> arg(cmd).toLongOrNull()?.let(app.passwords::remove)
            cmd.startsWith("PW_EDIT:") -> arg(cmd).split('|', limit = 2).takeIf { it.size == 2 }?.let { (id, js) ->
                val v = runCatching { JSONObject(js) }.getOrNull() ?: return@let
                val ok = id.toLongOrNull()?.let { app.passwords.edit(it, v.optString("u"), v.optString("p")) } == true
                app.passwords.status = if (ok) "Saved." else "Not saved: empty password, or that username already exists for this site."
            }
            cmd.startsWith("PW_COPY_USER:") -> arg(cmd).toLongOrNull()?.let(app.passwords::get)?.let {
                copy(it.username, sensitive = false)
                app.passwords.status = "Username copied."
            }
            cmd.startsWith("PW_REVEAL:") || cmd.startsWith("PW_COPY:") -> {
                val id = arg(cmd).toLongOrNull() ?: return
                val reveal = cmd.startsWith("PW_REVEAL:")
                authorize { ok ->
                    val c = app.passwords.get(id)
                    if (!ok || c == null) {
                        app.passwords.status = "Not verified."
                    } else if (reveal) {
                        evalChrome("window.__pwReveal && window.__pwReveal($id, ${JSONObject.quote(c.password)});")
                    } else {
                        copy(c.password, sensitive = true)
                        app.passwords.status = "Password copied."
                    }
                    requestRender()
                }
            }
            cmd == "PW_IMPORT" -> pickFile(RC_PW_IMPORT, "text/*")
            cmd == "PW_DELETE_CSV" -> {
                app.passwords.csvPending = false
                pwLastCsv?.let { u ->
                    app.passwords.status = if (runCatching { android.provider.DocumentsContract.deleteDocument(contentResolver, u) }.getOrDefault(false)) "Deleted the CSV file." else "Could not delete the CSV: delete it in Files."
                }
                pwLastCsv = null
            }
            cmd == "CLEAR_PASSWORDS" -> app.passwords.status = "Android System WebView keeps no passwords of its own; saved passwords are in the list above."
            cmd.startsWith("TOGGLE_SITE:") -> t?.let { tb ->
                val host = Hosts.hostOf(tb.url) ?: return@let
                val p = app.store.sitePolicies.getOrPut(host) { SitePolicy() }
                when (arg(cmd)) {
                    "adblock" -> p.adblock = !p.adblock
                    "js_enabled" -> p.jsEnabled = !p.jsEnabled
                    "images_enabled" -> p.imagesEnabled = !p.imagesEnabled
                    "mobile_ua" -> p.mobileUa = !p.mobileUa
                    "sponsorblock" -> p.sponsorblock = !p.sponsorblock
                    "auto_reject_cookies" -> p.autoRejectCookies = !p.autoRejectCookies
                    "fp_protect" -> p.fpProtect = !p.fpProtect
                }
                app.store.savePolicies()
                // As on Windows, the tab gets a new web view with the updated page flags.
                rebuild(tb)
                tb.webView?.let { if (tb.savedState == null) Unit }
                layoutViews()
            }
            cmd.startsWith("SET_PLAYBACK_SPEED:") -> arg(cmd).trim().toDoubleOrNull()?.takeIf { it in 0.0625..16.0 }?.let { spd ->
                t?.webView?.evaluateJavascript("document.querySelectorAll('video,audio').forEach(m => m.playbackRate = $spd);", null)
            }
            cmd == "CLEAR_SITE_DATA" -> t?.let(::clearSiteData)
            cmd == "READER_MODE" -> t?.webView?.evaluateJavascript(readerScript(), null)
            cmd.startsWith("ENGINE_MENU:") -> { engineMenuOpen = arg(cmd) == "1"; layoutViews() }
            cmd.startsWith("SHEET:") -> { sheetOpen = arg(cmd) == "1"; layoutViews() }
            cmd.startsWith("TAB_GRID:") -> {
                tabGridOpen = arg(cmd) == "1"
                if (tabGridOpen) {
                    pushThumbs(null)
                    activeTab?.let(::captureThumb)
                    splitTab?.let { tabs.getOrNull(it) }?.let(::captureThumb)
                }
                layoutViews()
            }
            cmd.startsWith("PALETTE:") -> { paletteOpen = arg(cmd) == "1"; layoutViews() }
            cmd.startsWith("DRAWER_OPEN:") -> { drawerOpen = true; layoutViews() }
            cmd == "DRAWER_CLOSE" -> { drawerOpen = false; siteDataCleared = false; layoutViews() }
            cmd == "TOGGLE_SPLIT_VIEW" -> {
                splitTab = if (splitTab != null || tabs.size < 2) null else (if (active + 1 < tabs.size) active + 1 else active - 1)
                drawerOpen = false
                layoutViews()
            }
            cmd == "SLEEP_INACTIVE_TABS" -> tabs.forEachIndexed { i, tb ->
                if (i != active && i != splitTab && !tb.pinned && !tb.playingAudio && !tb.sleeping && !tb.isHome) freeze(tb, sleep = true)
            }
            cmd == "INSTALL_FFMPEG" || cmd == "INSTALL_YTDLP" ->
                menuNote = "Android does not allow running downloaded programs. Merging and HLS are built into Shunno for Android."
            cmd == "RESET_SETTINGS" -> resetSettings()
            cmd == "SET_DEFAULT_BROWSER" -> {
                val rm = getSystemService(RoleManager::class.java)
                if (rm.isRoleAvailable(RoleManager.ROLE_BROWSER) && !rm.isRoleHeld(RoleManager.ROLE_BROWSER)) {
                    startActivityForResult(rm.createRequestRoleIntent(RoleManager.ROLE_BROWSER), RC_DEFAULT_BROWSER)
                } else {
                    menuNote = if (rm.isRoleHeld(RoleManager.ROLE_BROWSER)) "Shunno is your default browser." else "Open Settings > Apps > Default apps > Browser app."
                }
            }
            cmd == "NEW_WINDOW" || cmd == "LITTLE_OPEN" -> openWindow(null, adjacent = cmd == "LITTLE_OPEN")
            cmd.startsWith("MOVE_TAB_NEW_WINDOW:") -> arg(cmd).split('|')[0].toIntOrNull()?.takeIf { it in tabs.indices && tabs.size > 1 }?.let { i ->
                openWindow(tabs[i].url.takeIf { u -> Hosts.isHttpUrl(u) }, adjacent = false)
                closeTab(i)
            }
            cmd.startsWith("MOVE_TAB_TO_WINDOW:") -> arg(cmd).split('|').takeIf { it.size == 2 }?.let { (i, k) ->
                val idx = i.toIntOrNull() ?: return@let
                val target = app.liveWindows().firstOrNull { it.windowKey == k.toLongOrNull() && it !== this } ?: return@let
                val tb = tabs.getOrNull(idx) ?: return@let
                target.newTab(if (Hosts.isHttpUrl(tb.url)) tb.url else Store.NEWTAB, tb.incognito)
                getSystemService(ActivityManager::class.java).moveTaskToFront(target.taskId, 0)
                closeTab(idx)
            }
            cmd.startsWith("EXT_") -> extNotice = "Android System WebView does not support browser extensions."
            cmd.startsWith("TAB_GROUP_NEW:") -> arg(cmd).toIntOrNull()?.takeIf { it in tabs.indices && !tabs[it].pinned && !tabs[it].incognito }?.let { i ->
                val gs = app.store.groups
                val id = (gs.maxOfOrNull { it.id } ?: 0) + 1
                gs.add(TabGroup(id, "", Store.GROUP_COLORS[gs.size % Store.GROUP_COLORS.size]))
                moveIntoGroup(i, id)
                app.store.saveGroups()
                nameGroup = id
            }
            cmd.startsWith("TAB_GROUP_ADD:") -> arg(cmd).split('|').mapNotNull { it.toIntOrNull() }.takeIf { it.size == 2 }?.let { (i, gid) ->
                if (i in tabs.indices && app.store.groups.any { it.id == gid } && !tabs[i].pinned && !tabs[i].incognito) {
                    moveIntoGroup(i, gid)
                    app.store.saveGroups()
                }
            }
            cmd.startsWith("TAB_UNGROUP:") -> arg(cmd).toIntOrNull()?.takeIf { it in tabs.indices }?.let { i ->
                val gid = tabs[i].group ?: return@let
                val activeId = t?.id
                val tb = tabs.removeAt(i)
                tb.group = null
                tabs.add(tabs.indexOfLast { it.group == gid }.let { if (it < 0) i.coerceAtMost(tabs.size) else it + 1 }, tb)
                active = tabs.indexOfFirst { it.id == activeId }.coerceAtLeast(0)
            }
            cmd.startsWith("GROUP_EDIT:") -> arg(cmd).split('|', limit = 2).takeIf { it.size == 2 }?.let { (gid, js) ->
                val v = runCatching { JSONObject(js) }.getOrNull() ?: return@let
                app.store.groups.firstOrNull { it.id == gid.toIntOrNull() }?.let {
                    it.name = Store.cleanGroupName(v.optString("name"))
                    it.color = Store.cleanColor(v.optString("color"))
                    app.store.saveGroups()
                }
            }
            cmd.startsWith("GROUP_TOGGLE:") -> app.store.groups.firstOrNull { it.id == arg(cmd).toIntOrNull() }?.let { gr ->
                gr.collapsed = !gr.collapsed
                app.store.saveGroups()
                if (gr.collapsed && t?.group == gr.id) {
                    val pick = ((active + 1 until tabs.size) + (active - 1 downTo 0)).firstOrNull { k ->
                        tabs[k].group?.let { g2 -> app.store.groups.none { it.id == g2 && it.collapsed } } ?: true
                    }
                    splitTab = null
                    if (pick != null) select(pick) else newTab()
                }
            }
            cmd.startsWith("GROUP_UNGROUP:") -> arg(cmd).toIntOrNull()?.let { gid ->
                tabs.filter { it.group == gid }.forEach { it.group = null }
                app.store.groups.removeAll { it.id == gid }
                app.store.saveGroups()
            }
            cmd.startsWith("GROUP_CLOSE:") -> arg(cmd).toIntOrNull()?.let { gid -> tabs.filter { it.group == gid }.map { it.id }.forEach(::closeTabById) }
            cmd.startsWith("PERM_DECIDE:") -> arg(cmd).split('|').takeIf { it.size == 2 }?.let { (id, d) -> answerPermission(id.toLongOrNull() ?: 0, d == "allow") }
            cmd.startsWith("PERM_SET:") -> arg(cmd).split('|', limit = 3).takeIf { it.size == 3 }?.let { (o, k, d) ->
                app.permissions.set(o, k, d.takeIf { it == "allow" || it == "block" })
            }
            cmd.startsWith("PERM_RESET_SITE:") -> app.permissions.resetSite(arg(cmd))
            cmd.startsWith("SET_THEME:") -> arg(cmd).takeIf { it in setOf("system", "light", "dark") }?.let {
                g.themeMode = it
                app.store.saveGlobal()
                applyTheme()
            }
            cmd.startsWith("SET_AUTO_ARCHIVE:") -> arg(cmd).trim().toIntOrNull()?.let { g.autoArchiveHours = it.coerceIn(0, 24 * 30); app.store.saveGlobal() }
            cmd.startsWith("SET_MAX_CONCURRENT:") -> arg(cmd).toIntOrNull()?.let {
                g.maxConcurrentDownloads = it.coerceIn(1, 8)
                app.store.saveGlobal()
                app.downloads.pump()
            }
            cmd.startsWith("SET_ON_COMPLETE:") -> { g.onQueueComplete = arg(cmd).trim(); app.store.saveGlobal() }
            cmd.startsWith("FIND:") -> t?.webView?.evaluateJavascript("if (window.__shunnoFindOnPage) window.__shunnoFindOnPage(${JSONObject.quote(arg(cmd))}, 'next');", null)
            cmd == "FIND_NEXT" || cmd == "FIND_PREV" -> t?.webView?.evaluateJavascript(
                "if (window.__shunnoFindOnPage) window.__shunnoFindOnPage(window.__shunnoFindLastQuery || '', '${if (cmd == "FIND_PREV") "prev" else "next"}');", null,
            )
            cmd == "ADD_BOOKMARK" || cmd.startsWith("ADD_BOOKMARK:") -> t?.takeIf { !it.isHome && Hosts.isHttpUrl(it.url) }?.let { tb ->
                val folder = if (cmd.contains(':')) arg(cmd).trim().ifEmpty { Store.FAVORITES } else Store.FAVORITES
                if (app.store.bookmarks.none { it.url == tb.url }) {
                    app.store.bookmarks.add(0, Bookmark(tb.title, tb.url, folder, System.currentTimeMillis() / 1000))
                    app.store.saveBookmarks()
                }
            }
            cmd.startsWith("BOOKMARK_SAVE:") -> runCatching { JSONObject(arg(cmd)) }.getOrNull()?.let { v ->
                if (saveBookmark(v.optString("orig_url"), v.optString("url"), v.optString("title"), v.optString("folder"))) app.store.saveBookmarks()
            }
            cmd.startsWith("BOOKMARK_REMOVE_URL:") -> if (app.store.bookmarks.removeAll { it.url == arg(cmd) }) app.store.saveBookmarks()
            cmd.startsWith("SET_BOOKMARK_FOLDER:") || cmd.startsWith("RENAME_BOOKMARK:") -> arg(cmd).split('|', limit = 2).takeIf { it.size == 2 }?.let { (i, v) ->
                app.store.bookmarks.getOrNull(i.toIntOrNull() ?: -1)?.takeIf { v.isNotBlank() }?.let {
                    if (cmd.startsWith("SET_")) it.folder = v.trim() else it.title = v.trim()
                    app.store.saveBookmarks()
                }
            }
            cmd.startsWith("DEL_BOOKMARK:") -> arg(cmd).toIntOrNull()?.takeIf { it in app.store.bookmarks.indices }?.let { app.store.bookmarks.removeAt(it); app.store.saveBookmarks() }
            cmd == "EXPORT_TXT_BOOKMARKS" -> createFile(RC_BOOKMARKS_EXPORT, "shunno_bookmarks.txt", "text/plain")
            cmd == "IMPORT_TXT_BOOKMARKS" -> pickFile(RC_BOOKMARKS_IMPORT, "*/*")
            cmd.startsWith("ADD_SHORTCUT:") -> arg(cmd).split('|', limit = 2).takeIf { it.size == 2 }?.let { (title, u) ->
                val clean = Support.sanitizeUrl(u, g)
                if (clean.startsWith("http") && saveBookmark("", clean, title, Store.FAVORITES)) app.store.saveBookmarks()
            }
            cmd.startsWith("DEL_SHORTCUT:") -> arg(cmd).toIntOrNull()?.takeIf { it in g.quickShortcuts.indices }?.let { g.quickShortcuts.removeAt(it); app.store.saveGlobal() }
            cmd == "IMPORT_SCAN" || cmd.startsWith("IMPORT_BROWSER:") ->
                importStatus = "Android apps cannot read another browser's data. Export bookmarks from that browser as a file, then use Import in the Library."
            cmd == "CLEAR_HISTORY" -> { app.store.history.clear(); app.store.saveHistory() }
            cmd == "SAVE_OFFLINE_HTML" -> t?.let { pendingOffline.add(it.id); it.webView?.evaluateJavascript("window.__shunnoSaveOffline && window.__shunnoSaveOffline()", null) }
            cmd == "OPEN_SCRIPTS_FOLDER" -> pickFile(RC_SCRIPT_ADD, "*/*")
            cmd == "OPEN_DOWNLOADS_FOLDER" -> openDownloadsApp()
            cmd == "GRAB_PAGE_LINKS" -> t?.let { pendingGrabs.add(it.id); it.webView?.evaluateJavascript("if (window.__shunnoGrabAllPageLinks) window.__shunnoGrabAllPageLinks();", null) }
            cmd == "PRINT_TO_PDF" -> t?.takeIf { !it.isHome }?.webView?.let { wv ->
                getSystemService(PrintManager::class.java).print(t.title.ifBlank { "Shunno" }, wv.createPrintDocumentAdapter(t.title.ifBlank { "Shunno" }), null)
            }
            cmd == "CAPTURE_SCREENSHOT" -> t?.takeIf { !it.isHome }?.webView?.let(::screenshot)
            cmd.startsWith("SET_DOWNLOAD_DIR:") -> {
                g.customDownloadsDir = arg(cmd).trim().ifEmpty { null }?.let { FileNames.sanitize(it.substringAfterLast('\\').substringAfterLast('/')) }
                app.store.saveGlobal()
                menuNote = "New downloads go to Download/${g.customDownloadsDir ?: "Shunno"}."
            }
            cmd == "EXPORT_DL_CSV" -> app.downloads.exportCsv()?.let { open(Intent(Intent.ACTION_VIEW).setDataAndType(it, "text/csv").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
            cmd == "CLEAR_COMPLETED_DL" || cmd == "CLEAR_FINISHED_DL" -> app.downloads.clearFinished()
            cmd == "DISMISS_DUP" -> app.downloads.dismissDuplicate()
            cmd.startsWith("DUP_RENAME:") || cmd.startsWith("DUP_OVERWRITE:") -> {
                app.downloads.dismissDuplicate()
                enqueueFor(t, arg(cmd), g.defaultThreads, if (cmd.startsWith("DUP_RENAME")) "RENAME" else "OVERWRITE", null, openDrawer = false)
            }
            cmd.startsWith("ENQUEUE_SCHED:") -> arg(cmd).split('|', limit = 3).takeIf { it.size == 3 }?.let { (th, delay, urls) ->
                val d = delay.toLongOrNull()?.takeIf { it > 0 }
                urls.lines().map { it.trim() }.filter { it.isNotEmpty() }.flatMap { DlTask.expandWildcard(it) ?: listOf(it) }
                    .forEach { enqueueFor(t, it, th.toIntOrNull() ?: 16, "CHECK", d, openDrawer = false, expectFile = true) }
            }
            cmd.startsWith("SET_SPEED_LIMIT:") -> arg(cmd).toLongOrNull()?.let { g.speedLimitBps = it.coerceAtLeast(0); app.downloads.setSpeedLimit(g.speedLimitBps); app.store.saveGlobal() }
            cmd.startsWith("MUX_DASH:") -> arg(cmd).split('|', limit = 2).takeIf { it.size == 2 }?.let { (v, a) ->
                app.downloads.enqueueDash(v.trim(), a.trim(), t?.title ?: "Shunno_Muxed_Video", t?.url?.takeIf { Hosts.isHttpUrl(it) }, cookiesFor(t), t?.incognito == true)
            }
            // A row of the Streams panel: one address the page reported. Never split into lines or
            // expanded as a [1-100] pattern (that is only for addresses the user pastes, ENQUEUE_SCHED).
            cmd.startsWith("ENQUEUE_DL:") -> arg(cmd).split('|', limit = 2).takeIf { it.size == 2 }?.let { (th, u) ->
                val url = u.trim()
                if (Hosts.isHttpUrl(url) && Support.pageMayTarget(t?.url, url)) enqueueFor(t, url, th.toIntOrNull() ?: 16, "CHECK", null, openDrawer = false, expectFile = true)
            }
            cmd.startsWith("DL_PAUSE:") -> arg(cmd).toLongOrNull()?.let(app.downloads::pause)
            cmd.startsWith("DL_RESUME:") -> arg(cmd).toLongOrNull()?.let { app.downloads.resumeOrRestart(it, null) }
            cmd.startsWith("DL_FIX:") -> arg(cmd).split('|', limit = 2).takeIf { it.size == 2 }?.let { (id, u) -> id.toLongOrNull()?.let { app.downloads.resumeOrRestart(it, u) } }
            cmd.startsWith("DL_DEL:") -> arg(cmd).toLongOrNull()?.let(app.downloads::delete)
            cmd.startsWith("DL_OPEN:") -> {
                val intent = app.downloads.openIntent(arg(cmd))
                if (intent != null) open(intent) else if (app.downloads.isKnownPath(arg(cmd))) {
                    evalChrome("window.askNotice && window.askNotice('File not found', 'That file is no longer where it was saved. It may have been moved or deleted.')")
                }
            }
            cmd.startsWith("DL_SHOW:") -> openDownloadsApp()
            cmd == "TOGGLE_FULLSCREEN" -> toggleFullscreen()
            cmd == "TRIGGER_PIP" -> startPip()
            cmd.startsWith("ANDROID_BAR:") -> {
                g.addressBarBottom = cmd.endsWith("bottom")
                app.store.saveGlobal()
                evalChrome("window.__androidBar && window.__androidBar(${g.addressBarBottom});")
                layoutViews()
            }
            cmd == "ANDROID_DIAG" -> startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_SUBJECT, "Shunno diagnostics").putExtra(Intent.EXTRA_TEXT, Diag.report(this)), "Share diagnostics"))
            cmd == "BACK" -> goBack()
            cmd == "FORWARD" -> t?.webView?.takeIf { it.canGoForward() }?.goForward()
            cmd == "RELOAD" -> t?.let { tb ->
                when {
                    tb.internalFor != null -> navigate(tb, tb.internalFor!!)
                    tb.webView == null && !tb.isHome -> ensureWebView(tb)
                    else -> tb.webView?.reload()
                }
            }
            cmd == "ZOOM_IN" -> t?.let { setZoom(it, it.zoom + 0.1) }
            cmd == "ZOOM_OUT" -> t?.let { setZoom(it, it.zoom - 0.1) }
            cmd == "ZOOM_RESET" -> t?.let { setZoom(it, 1.0) }
            cmd == "PEEK_CLOSE" -> closePeek()
            cmd == "PEEK_OPEN" -> promotePeek()
            cmd == "EXIT_APP" -> finishAndRemoveTask()
            cmd == "REFRESH_UI" -> Unit
            cmd.startsWith("WIN_") || cmd.startsWith("SNAP_WIN:") || cmd.startsWith("MAXBTN:") -> return
            else -> return
        }
        requestRender()
    }

    /** Windows `state::save_bookmark`. */
    private fun saveBookmark(orig: String, url: String, title: String, folder: String): Boolean {
        if (!Hosts.isHttpUrl(url)) return false
        val list = app.store.bookmarks
        val f = folder.trim().ifEmpty { Store.FAVORITES }.take(80)
        val existing = list.firstOrNull { it.url == orig.ifEmpty { url } }
        if (existing != null) {
            if (orig.isNotEmpty() && orig != url) list.removeAll { it.url == url && it !== existing }
            existing.url = url
            existing.title = title.trim().ifEmpty { url }.take(300)
            existing.folder = f
        } else {
            list.add(0, Bookmark(title.trim().ifEmpty { url }.take(300), url, f, System.currentTimeMillis() / 1000))
        }
        return true
    }

    private fun toggleGlobal(key: String) {
        when (key) {
            "full_dark" -> {
                g.themeMode = if (g.fullDarkMode) "light" else "dark"
                applyTheme()
            }
            "force_dark_pages" -> {
                g.forceDarkPages = !g.forceDarkPages
                tabs.forEach { tb -> tb.webView?.let { if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) WebSettingsCompat.setAlgorithmicDarkeningAllowed(it.settings, g.forceDarkPages) } }
            }
            "download_takeover" -> g.downloadTakeover = !g.downloadTakeover
            "little_for_links" -> g.littleForLinks = !g.littleForLinks
            "bg_audio" -> {
                g.backgroundMediaPlay = !g.backgroundMediaPlay
                // Off: the lock screen player goes now (pages pick up the flag at their next load).
                if (!g.backgroundMediaPlay && mediaTab != null) stopMedia()
            }
            "auto_pip" -> {
                g.autoPipOnBlur = !g.autoPipOnBlur
                updateAutoPip()
            }
            "auto_clean" -> g.autoCleanCompleted = !g.autoCleanCompleted
            "strip_tracking" -> g.stripTrackingParams = !g.stripTrackingParams
            "block_popups" -> g.blockPopups = !g.blockPopups
            "favorites_bar" -> g.showFavoritesBar = !g.showFavoritesBar
            "peek_links" -> {
                g.peekLinks = !g.peekLinks
                tabs.forEach { it.webView?.evaluateJavascript("window.__shunnoPeekOn = ${g.peekLinks};", null) }
            }
            "auto_update" -> g.autoUpdate = !g.autoUpdate
            "https_only" -> {
                g.httpsOnly = !g.httpsOnly
                app.https.enabled = g.httpsOnly
            }
            "save_passwords" -> g.savePasswords = !g.savePasswords
            "strict_tracking" -> {
                g.strictTracking = !g.strictTracking
                tabs.forEach { tb -> tb.webView?.let { cookieManagerFor(tb)?.setAcceptThirdPartyCookies(it, !g.strictTracking) } }
            }
        }
        app.store.saveGlobal()
    }

    private fun shortcut(id: String) = evalChrome("window.__shunnoShortcut && window.__shunnoShortcut('$id')")

    private fun setZoom(t: PageTab, z: Double) {
        t.zoom = (Math.round(z * 10) / 10.0).coerceIn(0.4, 3.0)
        t.webView?.settings?.textZoom = (t.zoom * 100).roundToInt()
        requestRender()
    }

    private fun goBack(): Boolean {
        val t = activeTab ?: return false
        if (t.internalFor != null) {
            internalAction(t, "${Support.INTERNAL}://back")
            return true
        }
        val wv = t.webView ?: return false
        if (wv.canGoBack()) {
            wv.goBack()
            return true
        }
        return false
    }

    private fun readerScript(): String = "(function(){\"use strict\";var module;\n" + assetText("windows/readability.min.js") + "\n" +
        assetText("windows/reader.js").replace("__SHUNNO_READER_PREFS__", GlobalSettings.validReaderPrefs(g.readerPrefs) ?: "{}") + "\n})();"

    private fun clearSiteData(t: PageTab) {
        val url = t.url.takeIf { Hosts.isHttpUrl(it) } ?: return
        val cm = if (t.incognito) privateCookies() ?: return else CookieManager.getInstance()
        val host = Hosts.hostOf(url) ?: return
        val origin = Passwords.originOf(url) ?: return
        cm.getCookie(url)?.split(';')?.map { it.substringBefore('=').trim() }?.filter { it.isNotEmpty() }?.forEach { name ->
            val domains = listOf(host, "." + Hosts.registrableDomain(host), Hosts.registrableDomain(host))
            for (d in domains) for (path in listOf("/", "")) cm.setCookie(url, "$name=; Max-Age=0; Domain=$d" + (if (path.isEmpty()) "" else "; Path=$path"))
            cm.setCookie(url, "$name=; Max-Age=0")
        }
        cm.flush()
        if (!t.incognito) WebStorage.getInstance().deleteOrigin(origin)
        t.webView?.evaluateJavascript("if (window.__shunnoClearSiteStorage) window.__shunnoClearSiteStorage();", null)
        siteDataCleared = true
    }

    // =====================================================================================
    // Downloads
    // =====================================================================================

    /**
     * Cookies for a download started from [t]. Private tabs exist only with a private profile, so
     * the fallback cannot leak signed in cookies in practice; it gives a store with no cookies of
     * this site rather than the normal profile's when the profile is unexpectedly unavailable.
     */
    private fun cookiesFor(t: PageTab?): CookieManager = if (t?.incognito == true) privateCookies() ?: emptyCookies() else CookieManager.getInstance()

    private fun emptyCookies(): CookieManager = object : CookieManager() {
        override fun setAcceptCookie(accept: Boolean) = Unit
        override fun acceptCookie() = false
        override fun setAcceptThirdPartyCookies(webview: WebView?, accept: Boolean) = Unit
        override fun acceptThirdPartyCookies(webview: WebView?) = false
        override fun setCookie(url: String?, value: String?) = Unit
        override fun setCookie(url: String?, value: String?, callback: android.webkit.ValueCallback<Boolean>?) = Unit
        override fun getCookie(url: String?): String? = null
        override fun removeSessionCookie() = Unit
        override fun removeSessionCookies(callback: android.webkit.ValueCallback<Boolean>?) = Unit
        override fun removeAllCookie() = Unit
        override fun removeAllCookies(callback: android.webkit.ValueCallback<Boolean>?) = Unit
        override fun hasCookies() = false
        override fun removeExpiredCookie() = Unit
        override fun flush() = Unit
    }

    private fun enqueueFor(
        t: PageTab?, url: String, threads: Int, dup: String, delay: Long?, openDrawer: Boolean,
        name: String? = null, mime: String? = null, expectFile: Boolean = false,
    ) {
        if (t != null && youtubeRoute(t, url, "", threads, dup, delay)) return
        if (t != null && vimeoRoute(t, url, "", threads)) return
        askNotificationPermission()
        val vm = t?.let { tb -> vimeoCache[tb.id]?.options?.firstOrNull { it.url == url }?.let { o -> vimeoCache[tb.id]!!.title to o } }
        app.downloads.enqueue(
            url, threads, t?.url?.takeIf { Hosts.isHttpUrl(it) }, cookiesFor(t), dup, delay, t?.incognito == true,
            name ?: vm?.let { (title, o) -> "$title (${o.label.replace(' ', '_')}).mp4" }, mime ?: vm?.second?.mime, expectFile,
        )
        if (openDrawer) {
            drawerOpen = true
            layoutViews()
            evalChrome("if (window.openDrawer) window.openDrawer('downloads');")
        }
    }

    /** WebView download: taken over by Shunno's engine, or handed to Android's download manager. */
    private fun onEngineDownload(t: PageTab, url: String, ua: String?, cd: String?, mime: String?, len: Long) {
        if (ua != null) app.downloads.userAgent = ua
        when {
            url.startsWith("data:") -> saveDataUrl(url)
            url.startsWith("blob:") -> menuNote = "This file is created inside the page and cannot be handed to the downloader."
            !Hosts.isHttpUrl(url) -> Unit
            g.downloadTakeover -> {
                val name = FileNames.resolve(url, cd, mime) { android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(it) }
                enqueueFor(t, url, g.defaultThreads, "CHECK", null, openDrawer = true, name = name, mime = mime)
            }
            else -> {
                val req = android.app.DownloadManager.Request(Uri.parse(url))
                    .setNotificationVisibility(android.app.DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    .setDestinationInExternalPublicDir(android.os.Environment.DIRECTORY_DOWNLOADS, "Shunno/" + FileNames.resolve(url, cd, mime) { null })
                cookiesFor(t).getCookie(url)?.let { req.addRequestHeader("Cookie", it) }
                ua?.let { req.addRequestHeader("User-Agent", it) }
                getSystemService(android.app.DownloadManager::class.java).enqueue(req)
            }
        }
        requestRender()
    }

    private fun saveDataUrl(url: String) {
        val comma = url.indexOf(',')
        if (comma < 0 || url.length > 70_000_000) return
        val meta = url.substring(5, comma)
        val mime = meta.substringBefore(';').ifEmpty { "text/plain" }
        val bytes = try {
            if (meta.endsWith(";base64", true)) android.util.Base64.decode(url.substring(comma + 1), android.util.Base64.DEFAULT)
            else java.net.URLDecoder.decode(url.substring(comma + 1), "UTF-8").toByteArray()
        } catch (_: Exception) {
            return
        }
        val ext = android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)
        app.downloads.saveGenerated(if (ext != null) "download.$ext" else "download", mime, bytes)
        menuNote = "Saved to Download/Shunno."
    }

    private fun onQueueFinished() {
        when (g.onQueueComplete) {
            "OPEN_FOLDER" -> openDownloadsApp()
            "EXIT_APP" -> if (!app.downloads.hasActive()) finishAndRemoveTask()
        }
    }

    private fun openDownloadsApp() = open(Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS))

    private fun open(intent: Intent) {
        try {
            startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {
            menuNote = "No app can open this."
            requestRender()
        }
    }

    private var notifAsked = false
    private fun askNotificationPermission() {
        if (!notifAsked && Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            notifAsked = true
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 9)
        }
    }

    // =====================================================================================
    // Tab overview thumbnails (android/tabgrid.js)
    // =====================================================================================

    /** Tab id to a small JPEG of its page as last seen, kept in memory only (private tabs too, until closed). */
    private val thumbs = HashMap<Long, String>()

    /**
     * Draws the visible part of [t]'s page into a small bitmap (top 3:4 of the viewport, [THUMB_W] px
     * wide), then encodes it off the main thread. Drawn from the WebView itself, so the toolbar or the
     * overview over it is not in the picture. The canvas is moved by the page's scroll offset, as a
     * parent view does before drawing a scrolled child.
     */
    private fun captureThumb(t: PageTab) {
        val wv = t.webView ?: return
        if (t.isHome || !wv.isAttachedToWindow || wv.width <= 0 || wv.height <= 0) return
        val bmp = runCatching {
            val scale = THUMB_W.toFloat() / wv.width
            val h = minOf((wv.height * scale).toInt(), THUMB_W * 4 / 3).coerceAtLeast(1)
            Bitmap.createBitmap(THUMB_W, h, Bitmap.Config.ARGB_8888).also { b ->
                val c = Canvas(b)
                c.scale(scale, scale)
                c.translate(-wv.scrollX.toFloat(), -wv.scrollY.toFloat())
                wv.draw(c)
            }
        }.getOrElse { Diag.error("thumb", it); return }
        val id = t.id
        app.scope.launch(kotlinx.coroutines.Dispatchers.Default) {
            val out = java.io.ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, 72, out)
            bmp.recycle()
            val data = "data:image/jpeg;base64," + android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP)
            ui.post {
                if (isFinishing || tabs.none { it.id == id }) return@post
                thumbs[id] = data
                if (tabGridOpen) pushThumbs(id)
            }
        }
    }

    /** Sends one thumbnail, or all of this window's (replacing the overview's set) when [id] is null. */
    private fun pushThumbs(id: Long?) {
        if (!chromeReady) return
        val o = JSONObject()
        if (id != null) thumbs[id]?.let { o.put(id.toString(), it) }
        else tabs.forEach { tb -> thumbs[tb.id]?.let { o.put(tb.id.toString(), it) } }
        evalChrome("window.__androidTabThumbs && window.__androidTabThumbs($o, ${id == null});")
    }

    private fun screenshot(wv: WebView) {
        if (wv.width <= 0 || wv.height <= 0) return
        val bmp = Bitmap.createBitmap(wv.width, wv.height, Bitmap.Config.ARGB_8888)
        wv.draw(Canvas(bmp))
        val name = "Shunno_" + java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(java.util.Date()) + ".png"
        app.scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val out = java.io.ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            bmp.recycle()
            val uri = app.downloads.saveGenerated(name, "image/png", out.toByteArray(), MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
            ui.post {
                menuNote = if (uri != null) "Screenshot saved to Pictures/Shunno." else "Could not save the screenshot."
                requestRender()
            }
        }
    }

    // =====================================================================================
    // Peek, windows, full screen, picture in picture
    // =====================================================================================

    private fun openPeek(opener: PageTab, url: String) {
        val p = peek ?: PageTab(ids.incrementAndGet(), url, Hosts.hostOf(url) ?: url, opener.incognito).also {
            peek = it
            it.webView = createWebView(it)
        }
        p.url = url
        navigate(p, url)
        layoutViews()
    }

    private fun closePeek() {
        peek?.webView?.let(::destroyWebView)
        peek = null
        layoutViews()
        requestRender()
    }

    private fun promotePeek() {
        val p = peek ?: return
        peek = null
        (p.webView?.parent as? ViewGroup)?.removeView(p.webView)
        tabs.add(active + 1, p)
        select(active + 1)
    }

    /**
     * Long press on phones and tablets, right click with a mouse or trackpad (Chromebooks): the link and
     * image actions WebView2 gives Windows out of the box.
     */
    private fun pageContextMenu(t: PageTab, wv: WebView, menu: android.view.ContextMenu) {
        val hit = wv.hitTestResult
        val extra = hit.extra?.takeIf { Hosts.isHttpUrl(it) || it.startsWith("data:image/") }
        fun item(title: String, action: () -> Unit) { menu.add(title).setOnMenuItemClickListener { action(); true } }
        fun linkActions(url: String) {
            item("Open in New Tab") {
                val back = active
                newTab(url, t.incognito, at = active + 1)
                select(back)
                requestRender()
            }
            if (!t.incognito) item("Open in Private Tab") {
                if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) newTab(url, incognito = true, at = active + 1) else privateUnsupported()
            }
            item("Open in New Window") { openWindow(url, adjacent = false) }
            item("Peek") { openPeek(t, url) }
            item("Copy Link") { copy(url, sensitive = false) }
            item("Download Link") { enqueueFor(t, url, g.defaultThreads, "CHECK", null, openDrawer = true) }
            item("Share Link") { startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url), null)) }
        }
        when (hit.type) {
            WebView.HitTestResult.SRC_ANCHOR_TYPE -> if (extra != null && Hosts.isHttpUrl(extra)) {
                menu.setHeaderTitle(extra.take(120))
                linkActions(extra)
            }
            WebView.HitTestResult.IMAGE_TYPE, WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE -> if (extra != null) {
                menu.setHeaderTitle(if (extra.startsWith("data:")) "Image" else extra.take(120))
                if (hit.type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE) {
                    // The link around the image is only available asynchronously.
                    item("Open Link…") {
                        val h = android.os.Handler(mainLooper) { m ->
                            m.data.getString("url")?.takeIf { Hosts.isHttpUrl(it) }?.let { navigate(t, it) }
                            true
                        }
                        wv.requestFocusNodeHref(h.obtainMessage())
                    }
                }
                if (Hosts.isHttpUrl(extra)) {
                    item("Open Image in New Tab") { newTab(extra, t.incognito, at = active + 1) }
                    item("Copy Image Link") { copy(extra, sensitive = false) }
                }
                item("Download Image") {
                    if (extra.startsWith("data:")) saveDataUrl(extra) else enqueueFor(t, extra, g.defaultThreads, "CHECK", null, openDrawer = true)
                }
            }
        }
    }

    private fun openWindow(url: String?, adjacent: Boolean) {
        val i = Intent(this, WindowActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_DOCUMENT or Intent.FLAG_ACTIVITY_MULTIPLE_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(EXTRA_NEW_WINDOW, true)
        if (url != null) i.putExtra(EXTRA_URL, url)
        if (adjacent) i.addFlags(Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT)
        startActivity(i)
    }

    private fun toggleFullscreen() {
        isFullscreen = !isFullscreen
        if (isFullscreen) SystemBars.hide(window) else SystemBars.show(window)
        root.requestApplyInsets()
        layoutViews()
    }

    fun showCustomView(view: View, callback: WebChromeClient.CustomViewCallback) {
        if (customView != null) {
            callback.onCustomViewHidden()
            return
        }
        customView = view
        customCallback = callback
        fsBox.addView(view, FrameLayout.LayoutParams(-1, -1))
        fsBox.visibility = View.VISIBLE
        fsBox.bringToFront()
        SystemBars.hide(window)
        root.requestApplyInsets()
        if (pipPending) {
            pipPending = false
            enterPip(activeTab?.videoRatio)
        }
        updateAutoPip()
    }

    fun hideCustomView() {
        fsBox.removeAllViews()
        fsBox.visibility = View.GONE
        customView = null
        customCallback?.onCustomViewHidden()
        customCallback = null
        updateAutoPip()
        if (!isFullscreen) SystemBars.show(window)
        root.requestApplyInsets()
    }

    // ---- Picture-in-Picture ------------------------------------------------------------------
    // WebView has no web Picture-in-Picture API. Two routes into Android PiP:
    // 1. A tap on the page's PiP button: the shim makes the video full screen (allowed after a tap);
    //    the window then shrinks around Chromium's full screen player.
    // 2. Toolbar button, auto PiP on leaving the app: no tap inside the page, so full screen is not
    //    allowed. The video is styled to fill the page instead, and the window shrinks around it.
    private var pipPending = false
    private var inPip = false

    private fun startPip(fromPage: Boolean = false) {
        val t = activeTab ?: return
        if (customView != null) {
            enterPip(t.videoRatio)
            return
        }
        if (fromPage) {
            pipPending = true
            ui.postDelayed({ if (pipPending) { pipPending = false; pipWithPageStyle(t) } }, 700)
            return
        }
        pipWithPageStyle(t)
    }

    private fun pipWithPageStyle(t: PageTab) {
        val wv = t.webView ?: return
        wv.evaluateJavascript(PIP_ON_JS) { r ->
            val wh = r?.trim('"')?.split(',')?.mapNotNull { it.toIntOrNull() }
            if (wh == null || wh.size != 2) {
                toast("No video on this page.")
                return@evaluateJavascript
            }
            t.videoRatio = Rational(wh[0].coerceAtLeast(1), wh[1].coerceAtLeast(1))
            enterPip(t.videoRatio)
        }
    }

    private fun pipParams(ratio: Rational?): PictureInPictureParams.Builder {
        val r = ratio?.takeIf { it.toFloat() in 0.42f..2.38f } ?: Rational(16, 9)
        return PictureInPictureParams.Builder().setAspectRatio(r).setActions(listOf(pipPlayAction()))
    }

    /** The PiP window's play/pause button (Android shows only actions the app supplies). */
    private fun pipPlayAction(): android.app.RemoteAction {
        val playing = activeTab?.playingAudio == true
        val pi = android.app.PendingIntent.getBroadcast(this, 7, Intent(PIP_TOGGLE).setPackage(packageName),
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT)
        val icon = android.graphics.drawable.Icon.createWithResource(this, if (playing) R.drawable.ic_media_pause_round else R.drawable.ic_media_play_round)
        val label = if (playing) "Pause" else "Play"
        return android.app.RemoteAction(icon, label, label, pi)
    }

    private val pipReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: android.content.Context, i: Intent) {
            if (i.action != PIP_TOGGLE || !inPip) return // every window registers; only the one in PiP acts
            activeTab?.webView?.evaluateJavascript(PIP_TOGGLE_JS, null)
        }
    }

    private fun registerPipReceiver() {
        val f = android.content.IntentFilter(PIP_TOGGLE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) registerReceiver(pipReceiver, f, RECEIVER_NOT_EXPORTED)
        else @Suppress("UnspecifiedRegisterReceiverFlag") registerReceiver(pipReceiver, f)
    }

    private fun enterPip(ratio: Rational?) {
        // Before the window shrinks: focus is lost and the player resized before
        // onPictureInPictureModeChanged arrives, and the page acted on that first.
        holdForPip(activeTab)
        val ok = try {
            enterPictureInPictureMode(pipParams(ratio).build())
        } catch (e: Exception) {
            Diag.error("pip", e)
            toast("Picture-in-Picture is turned off for Shunno in Android settings.")
            false
        }
        if (!ok && !inPip) releasePip(activeTab)
    }

    /**
     * PiP is starting: the page is told it stays visible and focused, and, if it was playing (or
     * stopped within the last second, which is the page reacting to the window shrinking), its own
     * pause() calls are refused until the user pauses with Shunno's controls or PiP ends.
     */
    private fun holdForPip(t: PageTab?) {
        val wv = t?.webView ?: return
        val wanted = t.playingAudio || android.os.SystemClock.elapsedRealtime() - t.stoppedAt < PIP_RECENT_MS
        wv.evaluateJavascript("(function(){if(window.__shunnoSetPip)window.__shunnoSetPip(true);${if (wanted) HOLD_ON else ""}})()", null)
    }

    private fun releasePip(t: PageTab?) {
        t?.webView?.evaluateJavascript("(function(){if(window.__shunnoSetPip)window.__shunnoSetPip(false);$HOLD_OFF})()", null)
    }

    /** Android 12+: the system enters PiP itself on the home gesture while a video plays. */
    private fun updateAutoPip() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val t = activeTab
        val on = g.autoPipOnBlur && t != null && (customView != null || t.playingVideo)
        runCatching { setPictureInPictureParams(pipParams(t?.videoRatio).setAutoEnterEnabled(on).setSeamlessResizeEnabled(false).build()) }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) return // handled by updateAutoPip
        val t = activeTab ?: return
        if (g.autoPipOnBlur && (customView != null || t.playingVideo)) enterPip(t.videoRatio)
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPip = isInPictureInPictureMode
        chrome.visibility = if (isInPictureInPictureMode) View.GONE else View.VISIBLE
        val t = activeTab
        if (isInPictureInPictureMode) {
            // Already done in enterPip or onPause when the window went this way; again for any other
            // route into PiP (the hold is only set if the page was playing).
            val wanted = t != null && (t.playingAudio || android.os.SystemClock.elapsedRealtime() - t.stoppedAt < PIP_RECENT_MS)
            holdForPip(t)
            if (customView == null) t?.webView?.evaluateJavascript(PIP_ON_JS, null)
            // A pause the page made before the hold was set (while the window was shrinking) is undone.
            // The PiP play/pause button covers a deliberate pause.
            if (wanted) for (ms in longArrayOf(0, 500, 1500)) ui.postDelayed({ if (inPip && activeTab === t) t?.webView?.evaluateJavascript(PIP_RESUME_JS, null) }, ms)
        } else {
            releasePip(t)
            t?.webView?.evaluateJavascript(PIP_OFF_JS, null)
            // Back to the full window with nothing playing: the controls are no longer needed (as onStart).
            if (inForeground) mediaTab?.let { if (!it.playingAudio) stopMedia() }
        }
        layoutViews()
    }

    // =====================================================================================
    // Site permissions (Windows permissions flow)
    // =====================================================================================

    fun onSitePermission(t: PageTab, request: PermissionRequest) {
        val origin = request.origin.toString().trimEnd('/')
        val kinds = request.resources.map {
            when (it) {
                PermissionRequest.RESOURCE_VIDEO_CAPTURE -> "camera"
                PermissionRequest.RESOURCE_AUDIO_CAPTURE -> "microphone"
                PermissionRequest.RESOURCE_MIDI_SYSEX -> "midi"
                PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID -> "protected_media"
                else -> "other"
            }
        }
        decideAll(t, origin, kinds) { ok ->
            if (!ok) return@decideAll request.deny()
            val android = kinds.mapNotNull { k -> when (k) { "camera" -> Manifest.permission.CAMERA; "microphone" -> Manifest.permission.RECORD_AUDIO; else -> null } }
            runtime(android) { granted -> if (granted) request.grant(request.resources) else request.deny() }
        }
    }

    fun onGeolocation(t: PageTab, origin: String, callback: GeolocationPermissions.Callback) {
        decideAll(t, origin.trimEnd('/'), listOf("location")) { ok ->
            if (!ok) return@decideAll callback.invoke(origin, false, false)
            runtime(listOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION), anyOf = true) { granted -> callback.invoke(origin, granted, false) }
        }
    }

    /** Saved decisions first; otherwise the toolbar shows the Windows permission prompt. */
    private fun decideAll(t: PageTab, origin: String, kinds: List<String>, done: (Boolean) -> Unit) {
        val k = kinds.firstOrNull() ?: return done(true)
        when (app.permissions.resolve(origin, k, t.incognito)) {
            "block" -> done(false)
            "allow" -> decideAll(t, origin, kinds.drop(1), done)
            else -> {
                app.permissions.ask(t.id, origin, k, t.incognito) { allowed -> if (allowed) decideAll(t, origin, kinds.drop(1), done) else done(false) }
                requestRender()
            }
        }
    }

    private fun answerPermission(id: Long, allow: Boolean) {
        val p = app.permissions.take(id) ?: return
        // Private tabs remember nothing, Block included (it would also write the site to disk).
        if (!p.private) app.permissions.set(p.origin, p.kind, if (allow) "allow" else "block")
        p.answer(allow)
        requestRender()
    }

    /**
     * Android permissions for a site's request. [anyOf]: one is enough (coarse or fine location);
     * otherwise every one is needed (camera and microphone for a call: granting one of them must
     * not grant the page both).
     */
    private fun runtime(perms: List<String>, anyOf: Boolean = false, done: (Boolean) -> Unit) {
        val missing = perms.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) return done(true)
        if (anyOf && missing.size < perms.size) return done(true)
        val code = ++runtimeCode
        pendingRuntime[code] = { r: Map<String, Boolean> -> done(if (anyOf) r.values.any { it } else missing.all { r[it] == true }) }
        requestPermissions(missing.toTypedArray(), code)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        val results = permissions.indices.associate { permissions[it] to (grantResults.getOrNull(it) == PackageManager.PERMISSION_GRANTED) }
        pendingRuntime.remove(requestCode)?.invoke(results)
    }

    // =====================================================================================
    // Passwords: device lock before a password is shown or copied (Windows Hello equivalent)
    // =====================================================================================

    private fun authorize(done: (Boolean) -> Unit) {
        if (app.passwords.isUnlocked()) return done(true)
        val km = getSystemService(KeyguardManager::class.java)
        if (!km.isDeviceSecure) {
            app.passwords.status = "This device has no screen lock, so passwords are shown without a check."
            return done(true)
        }
        val b = BiometricPrompt.Builder(this).setTitle("Shunno Browser").setSubtitle("Show a saved password")
        if (Build.VERSION.SDK_INT >= 30) b.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
        else @Suppress("DEPRECATION") b.setDeviceCredentialAllowed(true)
        b.build().authenticate(
            CancellationSignal(), mainExecutor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    app.passwords.unlockFor(120)
                    done(true)
                }
                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) = done(false)
            },
        )
    }

    private fun copy(text: String, sensitive: Boolean) {
        val clip = ClipData.newPlainText("Shunno", text)
        // Android 13+ hides sensitive clips from the clipboard preview (key value of EXTRA_IS_SENSITIVE).
        if (sensitive) clip.description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
        getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
    }

    // =====================================================================================
    // Files (system picker in place of Windows file dialogs)
    // =====================================================================================

    fun showFileChooser(cb: ValueCallback<Array<Uri>>, params: WebChromeClient.FileChooserParams): Boolean {
        fileCallback?.onReceiveValue(null)
        fileCallback = cb
        return try {
            startActivityForResult(params.createIntent(), RC_FILE)
            true
        } catch (_: Exception) {
            fileCallback = null
            false
        }
    }

    private fun pickFile(code: Int, mime: String) {
        try {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(mime), code)
        } catch (_: Exception) {
            menuNote = "No file picker is available."
        }
    }

    private fun createFile(code: Int, name: String, mime: String) {
        try {
            startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(mime).putExtra(Intent.EXTRA_TITLE, name), code)
        } catch (_: Exception) {
            menuNote = "No file picker is available."
        }
    }

    private fun readUri(uri: Uri, max: Int): ByteArray? = runCatching {
        contentResolver.openInputStream(uri)?.use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                if (out.size() > max) throw IOException("too large")
            }
            out.toByteArray()
        }
    }.getOrNull()

    @Deprecated("Activity result API from the platform; androidx is not used to keep the app small")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == RC_FILE) {
            fileCallback?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(resultCode, data))
            fileCallback = null
            return
        }
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null) return
        when (requestCode) {
            RC_FILTERS_IMPORT -> {
                val bytes = readUri(uri, 1 shl 20)
                app.blocker.notice = when {
                    bytes == null -> "That file is larger than 1 MB; My Filters is for your own rules, not whole lists."
                    String(bytes).trimStart().startsWith("<") -> "That file is not a list of filter rules."
                    else -> {
                        val added = app.blocker.addUserRules(String(bytes))
                        app.blocker.applyChange()
                        val bad = app.blocker.invalidRules(app.blocker.userText()).size
                        "Imported $added new rule${if (added == 1) "" else "s"}." + if (bad > 0) " $bad line${if (bad == 1) "" else "s"} in My Filters cannot be used." else ""
                    }
                }
                evalChrome("window.__setUserFilters && window.__setUserFilters(${JSONObject.quote(app.blocker.userText())});")
            }
            RC_FILTERS_EXPORT -> app.blocker.notice = writeUri(uri, app.blocker.userText()).let { if (it) "Exported My Filters." else "Could not export." }
            RC_BOOKMARKS_EXPORT -> writeUri(uri, app.store.bookmarks.joinToString("\n") { "${it.title.replace('|', '-')} | ${it.url}" })
            // Large files are read and parsed off the UI thread; the bookmarks list is changed on it.
            RC_BOOKMARKS_IMPORT -> app.scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                val bytes = readUri(uri, 8 shl 20) ?: return@launch
                val text = String(bytes)
                val pairs = if (text.contains("<DT><A", true)) {
                    Regex("<A[^>]*HREF=\"([^\"]+)\"[^>]*>([^<]*)</A>", RegexOption.IGNORE_CASE).findAll(text).map { it.groupValues[2] to it.groupValues[1] }.toList()
                } else {
                    text.lines().mapNotNull { l -> l.split(" | ", limit = 2).takeIf { it.size == 2 }?.let { it[0].trim() to it[1].trim() } }
                }.filter { Hosts.isHttpUrl(it.second) }.map { (title, url) -> android.text.Html.fromHtml(title, 0).toString().ifBlank { url } to url }
                ui.post {
                    var n = 0
                    for ((title, url) in pairs) if (app.store.bookmarks.none { it.url == url }) {
                        app.store.bookmarks.add(Bookmark(title, url, "Imported", System.currentTimeMillis() / 1000))
                        n++
                    }
                    app.store.saveBookmarks()
                    menuNote = "Imported $n bookmark${if (n == 1) "" else "s"}."
                    requestRender()
                }
            }
            RC_SCRIPT_ADD -> {
                val name = contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: "script.js"
                val bytes = readUri(uri, 2 shl 20)
                menuNote = if (bytes != null && app.scripts.add(name, bytes)) "Added $name. Approve it in the UserScripts list to run it." else "Could not add the script."
            }
            RC_PW_IMPORT -> app.scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                val bytes = readUri(uri, 16 shl 20)
                val msg = try {
                    val (a, u, sk) = app.passwords.importCsv(String(bytes ?: ByteArray(0)))
                    ui.post { pwLastCsv = uri }
                    app.passwords.csvPending = true
                    "Imported $a new, updated $u, skipped $sk. The CSV file holds your passwords in plain text: delete it."
                } catch (e: Exception) {
                    e.message ?: "Could not read the file."
                }
                app.passwords.status = msg
                ui.post { requestRender() }
            }
        }
        requestRender()
    }

    private fun writeUri(uri: Uri, text: String): Boolean = runCatching {
        contentResolver.openOutputStream(uri, "wt")?.use { it.write(text.toByteArray()) } != null
    }.getOrDefault(false)

    // =====================================================================================
    // Back, keyboard, network, private profile
    // =====================================================================================

    private fun registerBack() {
        if (Build.VERSION.SDK_INT >= 33) onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { handleBack() }
    }

    /** Android 10 to 12. Android 13+ uses the OnBackInvokedCallback registered in [registerBack]. */
    @SuppressLint("GestureBackNavigation")
    @Deprecated("Used below Android 13; newer versions use OnBackInvokedCallback")
    override fun onBackPressed() = handleBack()

    private fun handleBack() {
        when {
            customView != null -> hideCustomView()
            peek != null -> closePeek()
            drawerOpen || engineMenuOpen || paletteOpen || sheetOpen -> evalChrome(
                "if (window.closeDrawer) closeDrawer(); document.dispatchEvent(new KeyboardEvent('keydown', {key: 'Escape', bubbles: true}));",
            ).also { drawerOpen = false; engineMenuOpen = false; paletteOpen = false; sheetOpen = false; layoutViews() }
            tabGridOpen -> {
                evalChrome("window.__androidTabGrid && window.__androidTabGrid(false);")
                tabGridOpen = false
                layoutViews()
            }
            isFullscreen -> toggleFullscreen()
            goBack() -> Unit
            else -> moveTaskToBack(true)
        }
    }

    /** Hardware keyboard shortcuts (tablets, Chromebooks, DeX), routed like the Windows accelerators. */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && ::chrome.isInitialized) {
            val ctrl = event.isCtrlPressed
            val shift = event.isShiftPressed
            val id = when {
                ctrl && event.keyCode == KeyEvent.KEYCODE_T && shift -> "reopen-tab"
                ctrl && event.keyCode == KeyEvent.KEYCODE_T -> "new-tab"
                ctrl && event.keyCode == KeyEvent.KEYCODE_N -> "new-window"
                ctrl && event.keyCode == KeyEvent.KEYCODE_W -> "close-tab"
                ctrl && event.keyCode == KeyEvent.KEYCODE_TAB && shift -> "prev-tab"
                ctrl && event.keyCode == KeyEvent.KEYCODE_TAB -> "next-tab"
                ctrl && event.keyCode == KeyEvent.KEYCODE_L -> "focus-url"
                ctrl && event.keyCode == KeyEvent.KEYCODE_K -> "palette"
                ctrl && event.keyCode == KeyEvent.KEYCODE_F -> "find"
                ctrl && event.keyCode == KeyEvent.KEYCODE_J -> "downloads"
                ctrl && event.keyCode == KeyEvent.KEYCODE_D -> "bookmark"
                // Windows v2.45 to v2.46 shortcuts (Chrome's keys): save, sleep, history, bookmarks, tab search.
                ctrl && shift && event.keyCode == KeyEvent.KEYCODE_S -> "sleep-tabs"
                ctrl && event.keyCode == KeyEvent.KEYCODE_S -> "save-page"
                ctrl && shift && event.keyCode == KeyEvent.KEYCODE_O -> "bookmarks"
                ctrl && shift && event.keyCode == KeyEvent.KEYCODE_A -> "tab-search"
                ctrl && event.keyCode == KeyEvent.KEYCODE_H -> "history"
                event.keyCode == KeyEvent.KEYCODE_F9 -> "reader"
                else -> null
            }
            if (id != null) {
                shortcut(id)
                return true
            }
            when {
                ctrl && event.keyCode == KeyEvent.KEYCODE_R || event.keyCode == KeyEvent.KEYCODE_F5 -> { onChromeMessage("RELOAD"); return true }
                event.keyCode == KeyEvent.KEYCODE_F11 -> { toggleFullscreen(); return true }
                ctrl && event.keyCode == KeyEvent.KEYCODE_P -> { onChromeMessage("PRINT_TO_PDF"); return true }
                // Ctrl+/ lists the shortcuts, as in Chrome for Android with a keyboard attached.
                ctrl && event.keyCode == KeyEvent.KEYCODE_SLASH -> { evalChrome("window.__androidShortcutList && window.__androidShortcutList()"); return true }
                ctrl && (event.keyCode == KeyEvent.KEYCODE_EQUALS || event.keyCode == KeyEvent.KEYCODE_PLUS) -> { onChromeMessage("ZOOM_IN"); return true }
                ctrl && event.keyCode == KeyEvent.KEYCODE_MINUS -> { onChromeMessage("ZOOM_OUT"); return true }
                ctrl && event.keyCode == KeyEvent.KEYCODE_0 -> { onChromeMessage("ZOOM_RESET"); return true }
                event.isAltPressed && event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT -> { goBack(); requestRender(); return true }
                event.isAltPressed && event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT -> { onChromeMessage("FORWARD"); return true }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun online(): Boolean {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return true
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    /** Windows offline page: retries by itself when the network returns. */
    private val netCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) ui.post {
                tabs.filter { it.offline && it.internalFor != null }.forEach { it.offline = false; navigate(it, it.internalFor!!) }
            }
        }
    }

    private fun registerNetwork() {
        runCatching {
            getSystemService(ConnectivityManager::class.java).registerNetworkCallback(
                NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(), netCallback,
            )
        }
    }

    /** The cookie store of the tab's profile; null for a private tab without a private profile. */
    private fun cookieManagerFor(t: PageTab): CookieManager? = if (t.incognito) privateCookies() else CookieManager.getInstance()

    /**
     * RESET_SETTINGS (Windows v2.48.0): every setting back to its default; bookmarks, history,
     * passwords, cookies, downloads, home shortcuts, approved user scripts and My Filters are kept.
     */
    private fun resetSettings() {
        val fresh = GlobalSettings()
        fresh.quickShortcuts.clear()
        fresh.quickShortcuts.addAll(g.quickShortcuts)
        fresh.approvedScriptHashes.addAll(g.approvedScriptHashes)
        fresh.favoritesMigrated = g.favoritesMigrated
        app.store.global.load(fresh.json())
        app.store.sitePolicies.clear()
        app.store.savePolicies()
        app.store.saveGlobal()
        app.https.enabled = g.httpsOnly
        app.downloads.setSpeedLimit(g.speedLimitBps)
        app.downloads.pump()
        applyTheme()
        tabs.forEach { tb ->
            tb.zoom = 1.0
            tb.webView?.let { wv ->
                wv.settings.textZoom = 100
                cookieManagerFor(tb)?.setAcceptThirdPartyCookies(wv, !g.strictTracking)
                if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) WebSettingsCompat.setAlgorithmicDarkeningAllowed(wv.settings, g.forceDarkPages)
                wv.evaluateJavascript("window.__shunnoPeekOn = ${g.peekLinks};", null)
            }
            applySitePolicy(tb, tb.pageHost ?: "")
        }
        if (mediaTab != null && !g.backgroundMediaPlay) stopMedia()
        // The page script of open tabs carries the old per site table (SponsorBlock, cookie banners,
        // fingerprint protection): open pages are rebuilt, sleeping tabs get it when they wake.
        tabs.filter { it.webView != null }.forEach { rebuild(it) }
        updateAutoPip()
        evalChrome("window.__androidBar && window.__androidBar(${g.addressBarBottom});")
        layoutViews()
        app.blocker.resetSettings()
        menuNote = "Settings reset to their defaults."
    }

    private fun privateCookies(): CookieManager? =
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) null
        else runCatching { ProfileStore.getInstance().getOrCreateProfile(PRIVATE_PROFILE).cookieManager }.getOrNull()

    /** Private tabs' cookies, storage and cache are deleted when the last private tab closes and at start. */
    private fun wipePrivateProfile() {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) return
        if (app.liveWindows().any { w -> w.tabs.any { it.incognito } || w.peek?.incognito == true }) return
        YouTubeResolver.forgetPrivate()
        synchronized(ytPot) { ytPot.keys.removeAll { it.startsWith("p|") } }
        // Captured player streams and SABR / refusal marks of private tabs go with them.
        listOf(ytBlocked, ytStreamLogged, ytSabr).forEach { set -> set.removeAll { it.startsWith("p|") } }
        ytStreams.keys.removeAll { it.startsWith("p|") }
        runCatching {
            val store = ProfileStore.getInstance()
            if (PRIVATE_PROFILE !in store.allProfileNames) return
            store.getProfile(PRIVATE_PROFILE)?.let {
                it.cookieManager.removeAllCookies(null)
                it.webStorage.deleteAllData()
            }
            store.deleteProfile(PRIVATE_PROFILE)
        }
    }

    companion object {
        const val CHROME_ORIGIN = "https://appassets.androidplatform.net"
        const val PRIVATE_PROFILE = "shunno-private"
        const val ACTION_DOWNLOADS = "io.github.asanaim.shunno.DOWNLOADS"
        const val EXTRA_URL = "shunno.url"
        const val EXTRA_NEW_WINDOW = "shunno.new_window"
        private const val ARCHIVE_TICK_MS = 5 * 60 * 1000L
        private val DOWNLOADABLE_EXT = setOf(
            "mp4", "mkv", "webm", "mov", "m4v", "avi", "flv", "3gp", "ts", "m3u8", "mpd", "mp3", "m4a", "aac", "flac", "wav", "ogg", "opus",
            "zip", "7z", "rar", "tar", "gz", "xz", "iso", "apk", "exe", "msi", "dmg", "deb", "pdf", "epub", "torrent",
        )

        private const val CAPTURE_WAIT_MS = 12_000L
        /** Tab overview thumbnail width in pixels (cards are about 180 dp wide on a phone). */
        private const val THUMB_W = 360

        /** Chrome 131 was current in November 2024; anything older than this is a year or more behind. */
        private const val MIN_WEBVIEW_MAJOR = 138

        /**
         * Visitor id, player script path, and the page player's own response (TubeMate's method), cut to
         * the parts the resolver reads. getPlayerResponse() follows in page video changes; the initial
         * response is the fallback.
         */
        private const val YT_PAGE_JS = "(function(){try{var c=window.ytcfg&&ytcfg.get;var o={v:(c&&ytcfg.get('VISITOR_DATA'))||'',p:(c&&ytcfg.get('PLAYER_JS_URL'))||''};" +
            "var pl=document.getElementById('movie_player')||document.querySelector('.html5-video-player');var r=null;" +
            "try{r=pl&&pl.getPlayerResponse&&pl.getPlayerResponse();}catch(e){}if(!r)r=window.ytInitialPlayerResponse;" +
            "if(r){var sd=r.streamingData||{},vd=r.videoDetails||{};o.r={playabilityStatus:r.playabilityStatus||{},videoDetails:{videoId:vd.videoId||'',title:vd.title||'',author:vd.author||'',lengthSeconds:vd.lengthSeconds||'0',isLive:!!vd.isLive}," +
            "streamingData:{formats:sd.formats||[],adaptiveFormats:sd.adaptiveFormats||[],hlsManifestUrl:sd.hlsManifestUrl||'',serverAbrStreamingUrl:sd.serverAbrStreamingUrl?'1':undefined}};}" +
            "return JSON.stringify(o);}catch(e){return ''}})()"

        /** The page player's own response, metadata only (status, title, formats, quality levels). */
        private const val YT_META_JS = "(function(){try{var p=document.getElementById('movie_player')||document.querySelector('.html5-video-player');" +
            "var r=(p&&p.getPlayerResponse&&p.getPlayerResponse())||window.ytInitialPlayerResponse;if(!r)return '';var sd=r.streamingData||{};" +
            "return JSON.stringify({s:(r.playabilityStatus||{}).status||'',t:(r.videoDetails||{}).title||document.title," +
            "f:(sd.adaptiveFormats||[]).map(function(f){return {itag:f.itag,mimeType:f.mimeType||'',height:f.height||0,fps:f.fps||0,contentLength:f.contentLength||''};})," +
            "sabr:!!sd.serverAbrStreamingUrl,levels:(p&&p.getAvailableQualityLevels)?p.getAvailableQualityLevels():[]});}catch(e){return '';}})()"

        /** Asks the page player for a quality and keeps it playing so it requests that file. */
        private const val YT_QUALITY_JS = "(function(){var q='__Q__';var p=document.getElementById('movie_player')||document.querySelector('.html5-video-player');" +
            "try{if(p&&p.setPlaybackQualityRange)p.setPlaybackQualityRange(q,q);if(p&&p.setPlaybackQuality)p.setPlaybackQuality(q);}catch(e){}" +
            "var v=document.querySelector('video');if(v&&v.paused){var r=v.play();if(r&&r.catch)r.catch(function(){});}})()"

        /** Fills the page with its main video for Picture-in-Picture; returns "width,height" or "". */
        private const val PIP_ON_JS = "(function(){var vs=[].slice.call(document.querySelectorAll('video'));" +
            "vs.sort(function(a,b){var pa=a.paused?0:1,pb=b.paused?0:1;if(pa!==pb)return pb-pa;var ra=a.getBoundingClientRect(),rb=b.getBoundingClientRect();return rb.width*rb.height-ra.width*ra.height;});" +
            "var v=vs[0];if(!v)return '';if(v.paused){var p=v.play();if(p&&p.catch)p.catch(function(){});}" +
            "if(!document.getElementById('__shunno_pip_css')){var s=document.createElement('style');s.id='__shunno_pip_css';" +
            "s.textContent='html,body{overflow:hidden!important}.__shunno_pip_anc{transform:none!important;filter:none!important;contain:none!important;will-change:auto!important;perspective:none!important}" +
            ".__shunno_pip_v{position:fixed!important;left:0!important;top:0!important;right:0!important;bottom:0!important;width:100vw!important;height:100vh!important;max-width:none!important;max-height:none!important;" +
            "z-index:2147483647!important;background:#000!important;object-fit:contain!important;margin:0!important;transform:none!important}';(document.head||document.documentElement).appendChild(s);}" +
            "v.classList.add('__shunno_pip_v');for(var e=v.parentElement;e;e=e.parentElement)e.classList.add('__shunno_pip_anc');" +
            "return (v.videoWidth||16)+','+(v.videoHeight||9);})()"

        const val PIP_TOGGLE = "io.github.asanaim.shunno.PIP_TOGGLE"
        private const val PIP_MAIN = "var vs=[].slice.call(document.querySelectorAll('video'));vs.sort(function(a,b){var pa=a.paused?0:1,pb=b.paused?0:1;if(pa!==pb)return pb-pa;var ra=a.getBoundingClientRect(),rb=b.getBoundingClientRect();return rb.width*rb.height-ra.width*ra.height;});var v=vs[0];"
        /**
         * Play, and for 3 s play again (twice at most) if the page pauses it by itself: a pause right
         * after Play in PiP is the site's, the user's own pause goes through the toggle (which ends this).
         */
        private const val PIP_KEEP = "var k=0,t0=Date.now();if(v.__shunnoKeep)v.removeEventListener('pause',v.__shunnoKeep);" +
            "v.__shunnoKeep=function(){if(Date.now()-t0<3000&&k<2&&!v.ended){k++;setTimeout(function(){var q=v.play();if(q&&q.catch)q.catch(function(){});},150);}};" +
            "v.addEventListener('pause',v.__shunnoKeep);setTimeout(function(){if(v.__shunnoKeep){v.removeEventListener('pause',v.__shunnoKeep);v.__shunnoKeep=null;}},3100);"
        private const val PIP_PLAY = "var p=v.play();if(p&&p.catch)p.catch(function(){});$PIP_KEEP"
        /** The page's own pause() calls are refused while held (page_shim.js, 6b); Shunno pauses through __shunnoHostPause. */
        private const val HOLD_ON = "if(window.__shunnoPipHold)window.__shunnoPipHold(true);"
        private const val HOLD_OFF = "if(window.__shunnoPipHold)window.__shunnoPipHold(false);"
        private const val PAUSE_ALL = "if(window.__shunnoHostPause)window.__shunnoHostPause();else document.querySelectorAll('video,audio').forEach(function(m){m.pause();});"
        /** A stop this recent when PiP starts is the page reacting to the window shrinking, not the user. */
        private const val PIP_RECENT_MS = 1000L
        private const val PIP_TOGGLE_JS = "(function(){$PIP_MAIN if(!v)return;if(v.paused){$HOLD_ON$PIP_PLAY}else{if(v.__shunnoKeep){v.removeEventListener('pause',v.__shunnoKeep);v.__shunnoKeep=null;}" +
            "${HOLD_OFF}if(window.__shunnoHostPause)window.__shunnoHostPause(v);else v.pause();}})()"
        private const val PIP_RESUME_JS = "(function(){$PIP_MAIN if(v&&v.paused&&!v.ended){$PIP_PLAY}})()"

        private const val MEDIA_MAIN = "var ms=[].slice.call(document.querySelectorAll('video,audio'));var v=ms.filter(function(x){return !x.paused;})[0]||ms.filter(function(x){return x.currentTime>0;})[0]||ms[0];"
        /** The page's previous or next handler, else the site's button (YouTube), else 10 s back or forward. */
        private const val MEDIA_SKIP_JS = "(function(){if(window.__shunnoMediaAction&&window.__shunnoMediaAction('ACTION'))return;" +
            "var b=document.querySelector('SELECTOR');if(b){b.click();return;}$MEDIA_MAIN if(v)v.currentTime=Math.max(0,Math.min((v.duration||1e9),v.currentTime+(STEP)));})()"
        private const val NEXT_BUTTONS = ".ytp-next-button, button.player-control-next, .player-controls-middle-core-buttons button[aria-label*=\\\"Next\\\"]"
        private const val PREV_BUTTONS = ".ytp-prev-button, button.player-control-previous, .player-controls-middle-core-buttons button[aria-label*=\\\"Previous\\\"]"
        private const val MEDIA_INFO_JS = "(function(){$MEDIA_MAIN var m=navigator.mediaSession&&navigator.mediaSession.metadata;var art='';" +
            "if(m&&m.artwork&&m.artwork.length){var best=m.artwork[0];m.artwork.forEach(function(a){var s=parseInt(String(a.sizes||'0').split('x')[0])||0,bs=parseInt(String(best.sizes||'0').split('x')[0])||0;if(s>bs)best=a;});art=best.src||'';}" +
            "return JSON.stringify({title:m&&m.title||document.title||'',artist:m&&m.artist||'',art:art,dur:v&&isFinite(v.duration)?v.duration:0,pos:v?v.currentTime:0,rate:v?v.playbackRate:1});})()"
        private const val PIP_OFF_JS = "(function(){var s=document.getElementById('__shunno_pip_css');if(s)s.remove();" +
            "document.querySelectorAll('.__shunno_pip_v,.__shunno_pip_anc').forEach(function(e){e.classList.remove('__shunno_pip_v','__shunno_pip_anc');});})()"

        /** Background tabs kept attached because they are playing (each still decodes media). */
        private const val MAX_KEPT_PLAYING = 2
        private const val RC_FILE = 1
        private const val RC_FILTERS_IMPORT = 2
        private const val RC_FILTERS_EXPORT = 3
        private const val RC_BOOKMARKS_IMPORT = 4
        private const val RC_BOOKMARKS_EXPORT = 5
        private const val RC_SCRIPT_ADD = 6
        private const val RC_PW_IMPORT = 7
        private const val RC_DEFAULT_BROWSER = 8
    }
}

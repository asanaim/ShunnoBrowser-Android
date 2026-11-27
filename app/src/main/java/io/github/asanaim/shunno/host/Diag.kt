package io.github.asanaim.shunno.host

import android.content.Context
import android.os.Build
import android.webkit.WebView
import io.github.asanaim.shunno.BuildConfig
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Diagnostics the user can share from Settings (Copy Diagnostics): app, device and WebView versions,
 * the last crash's stack trace, and recent download, YouTube, Vimeo and page errors.
 * Never records page contents, cookies, passwords or full URLs with queries: only hosts and messages.
 * Stays on the device unless the user shares it.
 */
object Diag {
    private const val MAX_LINES = 300
    private val lines = ArrayDeque<String>()
    private var file: File? = null
    private var crashFile: File? = null
    private val fmt = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US)

    fun init(context: Context) {
        val dir = File(context.filesDir, "diag").apply { mkdirs() }
        file = File(dir, "log.txt")
        crashFile = File(dir, "crash.txt")
        runCatching { file!!.readLines().takeLast(MAX_LINES).forEach(lines::addLast) }
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            runCatching {
                crashFile!!.writeText("${fmt.format(Date())} crash on ${thread.name}\n${e.stackTraceToString().take(20_000)}")
            }
            previous?.uncaughtException(thread, e)
        }
    }

    /** True once after a crash, so the next start can say so. */
    fun takeCrashNotice(): Boolean {
        val f = crashFile ?: return false
        val marker = File(f.parentFile, "crash.seen")
        if (!f.exists() || marker.exists() && marker.lastModified() >= f.lastModified()) return false
        marker.writeText("")
        return true
    }

    @Synchronized fun log(area: String, message: String) {
        val line = "${fmt.format(Date())} [$area] ${scrub(message).take(600)}"
        lines.addLast(line)
        while (lines.size > MAX_LINES) lines.removeFirst()
        runCatching {
            val f = file ?: return
            f.appendText(line + "\n")
            if (f.length() > 256 * 1024) f.writeText(lines.joinToString("\n", postfix = "\n"))
        }
    }

    fun error(area: String, e: Throwable) = log(area, "${e.javaClass.simpleName}: ${e.message} @ ${e.stackTrace.take(4).joinToString(" < ") { "${it.fileName}:${it.lineNumber}" }}")

    @Synchronized fun report(context: Context): String = buildString {
        appendLine("Shunno ${BuildConfig.VERSION_NAME} (${BuildConfig.APPLICATION_ID})")
        appendLine("Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), ${Build.MANUFACTURER} ${Build.MODEL}")
        appendLine("WebView ${WebView.getCurrentWebViewPackage()?.let { "${it.packageName} ${it.versionName}" } ?: "unknown"}")
        appendLine("Screen ${context.resources.configuration.screenWidthDp}x${context.resources.configuration.screenHeightDp} dp")
        crashFile?.takeIf { it.exists() }?.let { appendLine("\n--- last crash ---"); appendLine(it.readText().take(8000)) }
        appendLine("\n--- recent events ---")
        lines.forEach { appendLine(it) }
    }

    /** URLs reduced to scheme, host and path (queries carry tokens and personal data). */
    private fun scrub(s: String) = s.replace(Regex("(https?://[^\\s?#\"']+)[?#][^\\s\"']*")) { it.groupValues[1] + "?…" }
}

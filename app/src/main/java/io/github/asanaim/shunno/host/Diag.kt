package io.github.asanaim.shunno.host

import android.content.Context
import android.os.Build
import android.webkit.WebView
import io.github.asanaim.shunno.BuildConfig
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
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
    /** Thread safe (the crash handler formats outside [log]'s lock). */
    private val formatter = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss", Locale.US).withZone(ZoneId.systemDefault())
    private fun stamp(ms: Long = System.currentTimeMillis()): String = formatter.format(Instant.ofEpochMilli(ms))

    fun init(context: Context) {
        val dir = File(context.filesDir, "diag").apply { mkdirs() }
        file = File(dir, "log.txt")
        crashFile = File(dir, "crash.txt")
        runCatching { file!!.readLines().takeLast(MAX_LINES).forEach(lines::addLast) }
        runCatching { recordExits(context, dir) }
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            runCatching {
                crashFile!!.writeText("${stamp()} crash on ${thread.name}\n${e.stackTraceToString().take(20_000)}")
            }
            previous?.uncaughtException(thread, e)
        }
    }

    /**
     * Why the app's previous processes ended (Android 11+): a native crash inside the WebView, a
     * system kill for memory and similar leave no Java stack trace. Native crash records carry the
     * tombstone; its readable strings (library names, abort message) are kept.
     */
    private fun recordExits(context: Context, dir: File) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val mark = File(dir, "exits.seen")
        val seen = runCatching { mark.readText().trim().toLong() }.getOrDefault(0L)
        val am = context.getSystemService(android.app.ActivityManager::class.java) ?: return
        val exits = am.getHistoricalProcessExitReasons(context.packageName, 0, 8).filter { it.timestamp > seen }.sortedBy { it.timestamp }
        for (e in exits) {
            val reason = when (e.reason) {
                android.app.ApplicationExitInfo.REASON_CRASH_NATIVE -> "native crash"
                android.app.ApplicationExitInfo.REASON_CRASH -> "Java crash"
                android.app.ApplicationExitInfo.REASON_LOW_MEMORY -> "killed: low memory"
                android.app.ApplicationExitInfo.REASON_ANR -> "not responding"
                android.app.ApplicationExitInfo.REASON_SIGNALED -> "killed by signal ${e.status}"
                android.app.ApplicationExitInfo.REASON_EXIT_SELF -> "closed itself"
                android.app.ApplicationExitInfo.REASON_USER_REQUESTED -> "closed by the user"
                android.app.ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "dependency died (WebView?)"
                android.app.ApplicationExitInfo.REASON_OTHER -> "other"
                else -> "reason ${e.reason}"
            }
            val at = stamp(e.timestamp)
            var detail = ""
            if (e.reason == android.app.ApplicationExitInfo.REASON_CRASH_NATIVE || e.reason == android.app.ApplicationExitInfo.REASON_ANR) {
                detail = runCatching {
                    e.traceInputStream?.use { s ->
                        val out = java.io.ByteArrayOutputStream()
                        val buf = ByteArray(16 * 1024)
                        while (out.size() < 512 * 1024) {
                            val n = s.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                        }
                        val bytes = out.toByteArray()
                        Regex("[\\x20-\\x7e]{6,}").findAll(String(bytes, Charsets.ISO_8859_1)).map { it.value }
                            .filter { it.contains(".so") || it.contains("bort") || it.contains("SIG") || it.contains("Check failed") || it.contains("Thread") }
                            .distinct().take(25).joinToString(" | ")
                    }.orEmpty()
                }.getOrDefault("")
            }
            log("exit", "$at process ${e.processName}: $reason; ${e.description ?: ""}; importance=${e.importance} rss=${e.rss / 1024} MB ${detail.take(1500)}")
        }
        exits.maxOfOrNull { it.timestamp }?.let { mark.writeText(it.toString()) }
    }

    /** True once after a crash, so the next start can say so. */
    fun takeCrashNotice(): Boolean {
        val f = crashFile ?: return false
        val marker = File(f.parentFile, "crash.seen")
        if (!f.exists() || marker.exists() && marker.lastModified() >= f.lastModified()) return false
        marker.writeText("")
        return true
    }

    /** [private]: the line concerns a private tab and is not recorded (hosts, ids, file names). */
    @Synchronized fun log(area: String, message: String, private: Boolean = false) {
        if (private) return
        val line = "${stamp()} [$area] ${scrub(message).take(600)}"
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

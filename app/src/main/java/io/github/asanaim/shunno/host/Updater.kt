package io.github.asanaim.shunno.host

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import io.github.asanaim.shunno.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Windows `updater.rs` for the Android edition: checks the latest GitHub release, downloads its
 * APK, and installs it only when the APK is signed with the same certificate as the installed app
 * (so only the owner's key can produce an update). Android shows its own install confirmation.
 */
class Updater(private val context: Context, private val scope: CoroutineScope, private val onChange: () -> Unit) {
    @Volatile var kind = ""
    @Volatile var label = ""
    private var apk: File? = null

    /** One check at a time: two at once would write the same update.apk. */
    private val checking = java.util.concurrent.atomic.AtomicBoolean(false)

    fun check() {
        if (!checking.compareAndSet(false, true)) return
        scope.launch(Dispatchers.IO) {
            try {
                val o = JSONObject(get(LATEST_API, 1 shl 20).toString(Charsets.UTF_8))
                val version = o.optString("tag_name").removePrefix("v")
                if (!newer(version, BuildConfig.VERSION_NAME.substringBefore('-'))) {
                    kind = "uptodate"
                    label = "Up to date"
                    onChange()
                    return@launch
                }
                kind = "available"
                label = "v$version available (new release)"
                onChange()
                val assets = o.optJSONArray("assets") ?: throw IOException("release has no files")
                val url = (0 until assets.length()).map { assets.getJSONObject(it) }
                    .firstOrNull { it.optString("name").endsWith(".apk") }?.optString("browser_download_url") ?: throw IOException("release has no APK")
                if (!url.startsWith("https://github.com/") && !url.startsWith("https://objects.githubusercontent.com/")) throw IOException("unexpected download host")
                val file = File(context.cacheDir, "update.apk")
                file.writeBytes(get(url, 64 shl 20))
                if (!sameSigner(file)) {
                    file.delete()
                    throw IOException("the APK is not signed with this app's key")
                }
                apk = file
                kind = "ready"
                label = "v$version downloaded, tap to install"
            } catch (e: Exception) {
                kind = "failed"
                label = "Update check failed: ${e.message}"
            } finally {
                checking.set(false)
            }
            onChange()
        }
    }

    /** RESTART_FOR_UPDATE on Android: hand the verified APK to the system installer. */
    fun install() {
        val file = apk ?: return
        scope.launch(Dispatchers.IO) {
            try {
                val pi = context.packageManager.packageInstaller
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply { setAppPackageName(context.packageName) }
                val id = pi.createSession(params)
                pi.openSession(id).use { s ->
                    s.openWrite("base.apk", 0, file.length()).use { out -> file.inputStream().use { it.copyTo(out); s.fsync(out) } }
                    val intent = Intent(context, InstallResultReceiver::class.java)
                    val sender = PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT).intentSender
                    s.commit(sender)
                }
            } catch (e: Exception) {
                kind = "failed"
                label = "Could not install the update: ${e.message}"
                onChange()
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun sameSigner(file: File): Boolean {
        val pm = context.packageManager
        val flags = PackageManager.GET_SIGNING_CERTIFICATES
        val archive = pm.getPackageArchiveInfo(file.path, flags) ?: return false
        if (archive.packageName != context.packageName) return false
        // SHA-256 of each signing certificate (a 32 bit hashCode can be made to collide).
        fun digest(b: ByteArray) = java.security.MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
        val mine = pm.getPackageInfo(context.packageName, flags).signingInfo?.apkContentsSigners?.map { digest(it.toByteArray()) }?.toSet() ?: return false
        val theirs = archive.signingInfo?.apkContentsSigners?.map { digest(it.toByteArray()) }?.toSet() ?: return false
        return mine.isNotEmpty() && mine == theirs
    }

    private fun get(url: String, max: Int): ByteArray {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 20_000
        c.readTimeout = 60_000
        c.setRequestProperty("Accept", "application/vnd.github+json, application/octet-stream")
        try {
            if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode}")
            if (!c.url.protocol.equals("https", true)) throw IOException("redirected off https")
            val out = java.io.ByteArrayOutputStream()
            c.inputStream.use { input ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    if (out.size() > max) throw IOException("file too large")
                }
            }
            return out.toByteArray()
        } finally {
            c.disconnect()
        }
    }

    companion object {
        const val LATEST_API = "https://api.github.com/repos/asanaim/ShunnoBrowser-Android/releases/latest"
        const val RELEASES_PAGE = "https://github.com/asanaim/ShunnoBrowser-Android/releases"

        fun newer(a: String, b: String): Boolean {
            val x = a.split('.').map { it.toIntOrNull() ?: 0 }
            val y = b.split('.').map { it.toIntOrNull() ?: 0 }
            for (i in 0 until maxOf(x.size, y.size)) {
                val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }
                if (d != 0) return d > 0
            }
            return false
        }
    }
}

/** Shows Android's confirmation screen for the update session. */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -1) == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            @Suppress("DEPRECATION")
            val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
            context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}

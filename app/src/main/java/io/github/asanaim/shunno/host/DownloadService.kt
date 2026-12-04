package io.github.asanaim.shunno.host

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import io.github.asanaim.shunno.R

/** Keeps the process alive while downloads run, with one progress notification. */
class DownloadService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private var started = false
    private var idle = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Every start enters the foreground (Android requires it for each startForegroundService,
        // also when a stopping instance is reused) and keeps exactly one tick running.
        startForeground(DownloadNotifications.PROGRESS_ID, DownloadNotifications.progress(this, "Starting…", 0, true), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        idle = 0
        if (!started) {
            started = true
            handler.postDelayed(::tick, 1000)
        }
        return START_NOT_STICKY
    }

    private fun tick() {
        val d = (application as App).downloads
        if (!d.hasActive()) {
            if (++idle >= 2) {
                started = false
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return
            }
        } else {
            idle = 0
            val json = d.uiJson()
            var total = 0L
            var done = 0L
            var n = 0
            var name = ""
            for (i in 0 until json.length()) {
                val t = json.getJSONObject(i)
                if (t.optString("status") == "DOWNLOADING" || t.optString("status") == "MUXING") {
                    n++
                    name = t.optString("file_name")
                    total += t.optLong("total_bytes").coerceAtLeast(0)
                    done += t.optLong("downloaded_bytes")
                }
            }
            val pct = if (total > 0) (done * 100 / total).toInt() else 0
            getSystemService(NotificationManager::class.java).notify(
                DownloadNotifications.PROGRESS_ID,
                DownloadNotifications.progress(this, if (n == 1) name else "$n downloads", pct, total <= 0),
            )
        }
        handler.postDelayed(::tick, 1000)
    }

    /** Android 15 caps data sync services at 6 hours a day: pause instead of being stopped. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        (application as App).downloads.pauseAll()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    companion object {
        fun ensureRunning(context: Context) {
            runCatching { context.startForegroundService(Intent(context, DownloadService::class.java)) }
        }
    }
}

object DownloadNotifications {
    const val PROGRESS_ID = 1001
    private const val CHANNEL = "downloads"

    private fun channel(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) nm.createNotificationChannel(NotificationChannel(CHANNEL, "Downloads", NotificationManager.IMPORTANCE_LOW))
    }

    private fun open(context: Context) = PendingIntent.getActivity(
        context, 0, Intent(context, MainActivity::class.java).setAction(MainActivity.ACTION_DOWNLOADS).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    fun progress(context: Context, text: String, pct: Int, indeterminate: Boolean): Notification {
        channel(context)
        return Notification.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_stat_download).setContentTitle("Downloading")
            .setContentText(text).setProgress(100, pct, indeterminate).setOngoing(true).setOnlyAlertOnce(true)
            .setContentIntent(open(context)).build()
    }

    fun completed(context: Context, id: Long, name: String) {
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        channel(context)
        val n = Notification.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_stat_download).setContentTitle("Download complete")
            .setContentText(name).setAutoCancel(true).setContentIntent(open(context)).build()
        context.getSystemService(NotificationManager::class.java).notify((2000 + id % 100000).toInt(), n)
    }
}

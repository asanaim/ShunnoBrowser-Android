package io.github.asanaim.shunno.host

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.IBinder
import io.github.asanaim.shunno.R

/**
 * Background play (Windows "Background Play"): keeps the process alive while a page plays media
 * with the app in the background or the screen off, with lock screen and notification controls.
 * Platform MediaSession and Notification.MediaStyle only (no androidx.media).
 */
class MediaService : Service() {
    private var session: MediaSession? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        session = MediaSession(this, "Shunno").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() { control?.invoke("play") }
                override fun onPause() { control?.invoke("pause") }
                override fun onStop() { control?.invoke("stop") }
            })
            isActive = true
        }
        // Foreground at once: stopping a service that was started with startForegroundService before it
        // called startForeground crashes the app (play then pause in quick succession).
        refresh()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PLAY -> control?.invoke("play")
            ACTION_PAUSE -> control?.invoke("pause")
            ACTION_STOP -> {
                control?.invoke("stop")
                stopSelfNow()
                return START_NOT_STICKY
            }
        }
        refresh()
        // Playback ended between startForegroundService and this start (stop() could not stop a
        // service that did not exist yet): foreground was entered above, as Android requires, so
        // the service can now end instead of leaving a notification without an owner.
        if (owner == null) stopSelfNow()
        return START_NOT_STICKY
    }

    private fun refresh() {
        val s = session ?: return
        s.setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, title).putString(MediaMetadata.METADATA_KEY_ARTIST, site).build())
        s.setPlaybackState(
            PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_STOP)
                .setState(if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f)
                .build(),
        )
        startForeground(NOTIFICATION_ID, notification(s), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
    }

    private fun notification(s: MediaSession): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Background play", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
        }
        fun action(icon: Int, label: String, act: String) = Notification.Action.Builder(
            android.graphics.drawable.Icon.createWithResource(this, icon), label,
            PendingIntent.getService(this, act.hashCode(), Intent(this, MediaService::class.java).setAction(act), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT),
        ).build()
        val open = packageManager.getLaunchIntentForPackage(packageName)?.let {
            PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(title)
            .setContentText(site)
            .setContentIntent(open)
            .setOngoing(playing)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(if (playing) action(android.R.drawable.ic_media_pause, "Pause", ACTION_PAUSE) else action(android.R.drawable.ic_media_play, "Play", ACTION_PLAY))
            .addAction(action(android.R.drawable.ic_menu_close_clear_cancel, "Close", ACTION_STOP))
            .setStyle(Notification.MediaStyle().setMediaSession(s.sessionToken).setShowActionsInCompactView(0, 1))
            .build()
    }

    private fun stopSelfNow() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        session?.release()
        session = null
        if (instance === this) instance = null
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "media"
        private const val NOTIFICATION_ID = 4210
        private const val ACTION_PLAY = "io.github.asanaim.shunno.media.PLAY"
        private const val ACTION_PAUSE = "io.github.asanaim.shunno.media.PAUSE"
        private const val ACTION_STOP = "io.github.asanaim.shunno.media.STOP"

        /** "play", "pause" or "stop", handled by the window that owns the playing tab. */
        @Volatile var control: ((String) -> Unit)? = null
        @Volatile private var owner: Any? = null
        @Volatile private var title = ""
        @Volatile private var site = ""
        @Volatile private var playing = false
        @Volatile private var instance: MediaService? = null

        /**
         * Starts or updates the service. Android 12+ forbids starting a foreground service from the
         * background; media normally starts while the app is visible, and later updates reach the
         * already running service. A refused start is ignored (playback then lasts as long as Android
         * keeps the process).
         */
        fun update(context: Context, newOwner: Any, onControl: (String) -> Unit, pageTitle: String, host: String, isPlaying: Boolean) {
            owner = newOwner
            control = onControl
            title = pageTitle.ifBlank { host }
            site = host
            playing = isPlaying
            instance?.let {
                it.refresh() // already in the foreground: no new start, so no background start restriction
                return
            }
            try {
                context.startForegroundService(Intent(context, MediaService::class.java))
            } catch (e: IllegalStateException) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && e is ForegroundServiceStartNotAllowedException) return
                throw e
            }
        }

        /** Stops only if [who] still owns the controls (another window may have taken them over). */
        fun stop(context: Context, who: Any) {
            if (owner !== who) return
            owner = null
            control = null
            if (instance == null) return
            context.stopService(Intent(context, MediaService::class.java))
        }
    }
}

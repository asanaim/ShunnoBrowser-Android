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
                override fun onSkipToNext() { control?.invoke("next") }
                override fun onSkipToPrevious() { control?.invoke("prev") }
                override fun onSeekTo(pos: Long) { control?.invoke("seek:$pos") }
                override fun onCustomAction(action: String, extras: android.os.Bundle?) {
                    if (action != CUSTOM_CLOSE) return
                    control?.invoke("stop")
                    stopSelfNow()
                }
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
            ACTION_NEXT -> control?.invoke("next")
            ACTION_PREV -> control?.invoke("prev")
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
        val meta = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, artist.ifBlank { site })
        art?.let { meta.putBitmap(MediaMetadata.METADATA_KEY_ART, it) }
        if (durationMs > 0) meta.putLong(MediaMetadata.METADATA_KEY_DURATION, durationMs)
        s.setMetadata(meta.build())
        // Previous and next (the page's own handlers, YouTube's buttons, else 10 s back and forward),
        // and seeking on the progress bar when the length is known.
        var actions = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_STOP or
            PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS
        if (durationMs > 0) actions = actions or PlaybackState.ACTION_SEEK_TO
        s.setPlaybackState(
            PlaybackState.Builder()
                .setActions(actions)
                // Android 13+ draws its own media player from the session: Close appears there as a
                // custom action (previous, play and next are the system's own buttons).
                .addCustomAction(PlaybackState.CustomAction.Builder(CUSTOM_CLOSE, "Close", R.drawable.ic_media_close_round).build())
                .setState(
                    if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                    if (durationMs > 0) positionMs else PlaybackState.PLAYBACK_POSITION_UNKNOWN,
                    if (playing) rate else 0f,
                )
                .build(),
        )
        startForeground(NOTIFICATION_ID, notification(s), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
    }

    /**
     * Media notification in the style of iOS Now Playing (Cupertino): title over the channel or
     * artist, the site as a quiet source line, artwork with rounded corners, filled rounded glyphs
     * (backward, play or pause, forward) and no timestamp. Close stays in the expanded view only.
     * Android 10 to 12 draw this notification; Android 13+ draw their own player from the media
     * session, which takes the text, the artwork and the Close custom action from here.
     */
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
        val lines = nowPlayingLines(title, artist, site)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_media)
            .setContentTitle(lines.title)
            .setContentText(lines.text)
            .apply { lines.source?.let { setSubText(it) } }
            .setContentIntent(open)
            .setDeleteIntent(PendingIntent.getService(this, ACTION_STOP.hashCode(), Intent(this, MediaService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .setOngoing(playing)
            .setShowWhen(false)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_TRANSPORT)
            .setColor(ACCENT)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(action(R.drawable.ic_media_backward_round, "Previous", ACTION_PREV))
            .addAction(if (playing) action(R.drawable.ic_media_pause_round, "Pause", ACTION_PAUSE) else action(R.drawable.ic_media_play_round, "Play", ACTION_PLAY))
            .addAction(action(R.drawable.ic_media_forward_round, "Next", ACTION_NEXT))
            .addAction(action(R.drawable.ic_media_close_round, "Close", ACTION_STOP))
            .apply { roundedArt()?.let { setLargeIcon(it) } }
            .setStyle(Notification.MediaStyle().setMediaSession(s.sessionToken).setShowActionsInCompactView(0, 1, 2))
            .build()
    }

    private var roundedFor: android.graphics.Bitmap? = null
    private var rounded: android.graphics.Bitmap? = null

    /** The artwork as a square with rounded corners (iOS artwork), made once per artwork. */
    private fun roundedArt(): android.graphics.Bitmap? {
        val src = art ?: return null
        if (src === roundedFor) return rounded
        val out = runCatching { roundCorners(src, ART_PX) }.getOrNull()
        roundedFor = src
        rounded = out
        return out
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
        private const val ACTION_NEXT = "io.github.asanaim.shunno.media.NEXT"
        private const val ACTION_PREV = "io.github.asanaim.shunno.media.PREV"
        private const val CUSTOM_CLOSE = "io.github.asanaim.shunno.media.CLOSE"
        /** iOS system blue: the small icon and app name tint where Android shows one. */
        private const val ACCENT = 0xFF007AFF.toInt()
        /** Large icon size in pixels; artwork corners are rounded at [CORNER] of its side. */
        private const val ART_PX = 256
        const val CORNER = 0.14f

        /** Title, second line and source line of the notification. */
        data class NowPlaying(val title: String, val text: String, val source: String?)

        /**
         * iOS Now Playing order: the title, then the channel or artist; the site moves to the quiet
         * source line. Without an artist the site is the second line and there is no source line.
         * Private tabs pass an empty site and keep "Private tab" as the title.
         */
        fun nowPlayingLines(title: String, artist: String, site: String): NowPlaying {
            val t = title.trim().ifBlank { site.ifBlank { "Shunno" } }
            val a = artist.trim()
            return if (a.isNotEmpty() && !a.equals(t, ignoreCase = true)) NowPlaying(t, a, site.ifBlank { null }) else NowPlaying(t, site, null)
        }

        /** Center square of [src], scaled to [size] px, with corners rounded at [CORNER] of the side. */
        fun roundCorners(src: android.graphics.Bitmap, size: Int): android.graphics.Bitmap {
            val side = minOf(src.width, src.height)
            val crop = android.graphics.Rect((src.width - side) / 2, (src.height - side) / 2, (src.width + side) / 2, (src.height + side) / 2)
            val out = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888)
            val c = android.graphics.Canvas(out)
            val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG)
            val r = size * CORNER
            c.drawRoundRect(0f, 0f, size.toFloat(), size.toFloat(), r, r, paint)
            paint.xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.SRC_IN)
            c.drawBitmap(src, crop, android.graphics.Rect(0, 0, size, size), paint)
            return out
        }

        /** "play", "pause" or "stop", handled by the window that owns the playing tab. */
        @Volatile var control: ((String) -> Unit)? = null
        @Volatile private var owner: Any? = null
        @Volatile private var title = ""
        @Volatile private var site = ""
        @Volatile private var playing = false
        @Volatile private var artist = ""
        @Volatile private var art: android.graphics.Bitmap? = null
        @Volatile private var durationMs = 0L
        @Volatile private var positionMs = 0L
        @Volatile private var rate = 1f

        /** What the page says about the media (navigator.mediaSession and the media element). */
        fun details(context: Context, who: Any, pageTitle: String, pageArtist: String, artwork: android.graphics.Bitmap?, duration: Long, position: Long, speed: Float) {
            if (owner !== who) return
            if (pageTitle.isNotBlank()) title = pageTitle
            artist = pageArtist
            art = artwork
            durationMs = duration.coerceAtLeast(0)
            positionMs = position.coerceIn(0, if (duration > 0) duration else Long.MAX_VALUE)
            rate = speed.takeIf { it > 0f } ?: 1f
            instance?.refresh()
        }
        @Volatile private var instance: MediaService? = null

        /**
         * Starts or updates the service. Android 12+ forbids starting a foreground service from the
         * background; media normally starts while the app is visible, and later updates reach the
         * already running service. A refused start is ignored (playback then lasts as long as Android
         * keeps the process).
         */
        fun update(context: Context, newOwner: Any, onControl: (String) -> Unit, pageTitle: String, host: String, isPlaying: Boolean) {
            if (owner !== newOwner || site != host) {
                artist = ""
                art = null
                durationMs = 0
            }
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

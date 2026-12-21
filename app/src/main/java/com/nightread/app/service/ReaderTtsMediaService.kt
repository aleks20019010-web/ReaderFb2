package com.nightread.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.media.app.NotificationCompat.MediaStyle
import com.nightread.app.MainActivity
import com.nightread.app.R
import com.nightread.app.data.AppDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.File

interface TtsMediaController {
    fun onMediaPlay()
    fun onMediaPause()
    fun onMediaNext()
    fun onMediaPrev()
    fun onMediaStop()
}

class ReaderTtsMediaService : Service() {

    private var mediaSession: MediaSessionCompat? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var cachedCoverSha1: String = ""
    private var cachedCoverBitmap: Bitmap? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
        val session = MediaSessionCompat(this, "NightReadTtsSession").apply {
            setCallback(object : MediaSessionCompat.Callback() {
                override fun onPlay() {
                    activeController?.onMediaPlay()
                }

                override fun onPause() {
                    activeController?.onMediaPause()
                }

                override fun onSkipToNext() {
                    activeController?.onMediaNext()
                }

                override fun onSkipToPrevious() {
                    activeController?.onMediaPrev()
                }

                override fun onStop() {
                    activeController?.onMediaStop()
                    stopSelfSafely()
                }
            })
            isActive = true
        }
        mediaSession = session

        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "NightRead:TtsPlayback")?.apply {
            setReferenceCounted(false)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PLAY_PAUSE -> {
                if (latestState.isPlaying) {
                    activeController?.onMediaPause()
                } else {
                    activeController?.onMediaPlay()
                }
            }
            ACTION_PREV -> activeController?.onMediaPrev()
            ACTION_NEXT -> activeController?.onMediaNext()
            ACTION_STOP -> {
                activeController?.onMediaStop()
                stopSelfSafely()
                return START_NOT_STICKY
            }
            ACTION_DISMISS -> {
                stopSelfSafely()
                return START_NOT_STICKY
            }
            else -> {
                val snapshot = latestState
                if (!snapshot.isActive) {
                    stopSelfSafely()
                    return START_NOT_STICKY
                }
                publishNotification(snapshot)
                loadCoverIfNeeded(snapshot.bookSha1)
            }
        }
        return START_NOT_STICKY
    }

    private fun loadCoverIfNeeded(sha1: String) {
        if (sha1.isBlank() || sha1 == cachedCoverSha1) return
        cachedCoverSha1 = sha1
        serviceScope.launch {
            val coverPath = runCatching {
                AppDatabase.getDatabase(applicationContext).bookDao().getBookBySha1(sha1)?.coverPath
            }.getOrNull()
            val bmp = loadSmallCover(coverPath)
            if (bmp != null) {
                cachedCoverBitmap = bmp
                val current = latestState
                if (current.isActive && current.bookSha1 == sha1) {
                    publishNotification(current)
                }
            }
        }
    }

    private fun publishNotification(snapshot: TtsNotificationSnapshot) {
        val session = mediaSession ?: return
        updateWakeLock(snapshot.isPlaying)

        val playbackState = PlaybackStateCompat.Builder()
            .setActions(
                PlaybackStateCompat.ACTION_PLAY or
                    PlaybackStateCompat.ACTION_PAUSE or
                    PlaybackStateCompat.ACTION_PLAY_PAUSE or
                    PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS or
                    PlaybackStateCompat.ACTION_SKIP_TO_NEXT or
                    PlaybackStateCompat.ACTION_STOP
            )
            .setState(
                if (snapshot.isPlaying) PlaybackStateCompat.STATE_PLAYING else PlaybackStateCompat.STATE_PAUSED,
                snapshot.segmentIndex.toLong(),
                if (snapshot.isPlaying) snapshot.speechRate else 0f
            )
            .build()
        session.setPlaybackState(playbackState)

        val displayTitle = snapshot.bookTitle.ifBlank { getString(R.string.app_name) }
        val displaySubtitle = buildString {
            if (snapshot.bookAuthor.isNotBlank()) {
                append(snapshot.bookAuthor)
            } else {
                append(getString(R.string.tts_notification_channel_name))
            }
            if (snapshot.totalSegments > 0) {
                append(" • ${snapshot.segmentIndex + 1}/${snapshot.totalSegments}")
            }
        }

        val metadataBuilder = MediaMetadataCompat.Builder()
            .putString(MediaMetadataCompat.METADATA_KEY_TITLE, displayTitle)
            .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, displaySubtitle)
            .putLong(MediaMetadataCompat.METADATA_KEY_DURATION, snapshot.totalSegments.toLong().coerceAtLeast(1L))
        cachedCoverBitmap?.let { bmp ->
            metadataBuilder.putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, bmp)
        }
        session.setMetadata(metadataBuilder.build())

        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            if (snapshot.bookSha1.isNotBlank()) {
                putExtra("OPEN_BOOK_SHA1", snapshot.bookSha1)
            }
        }
        val contentPi = PendingIntent.getActivity(
            this,
            REQ_OPEN,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val prevPi = servicePendingIntent(ACTION_PREV, REQ_PREV)
        val playPausePi = servicePendingIntent(ACTION_PLAY_PAUSE, REQ_PLAY_PAUSE)
        val nextPi = servicePendingIntent(ACTION_NEXT, REQ_NEXT)
        val stopPi = servicePendingIntent(ACTION_STOP, REQ_STOP)

        val contentText = snapshot.snippet.ifBlank { displaySubtitle }
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_nav_reading)
            .setLargeIcon(cachedCoverBitmap)
            .setContentTitle(displayTitle)
            .setContentText(contentText)
            .setSubText(
                if (snapshot.totalSegments > 0) "${snapshot.segmentIndex + 1}/${snapshot.totalSegments}" else null
            )
            .setContentIntent(contentPi)
            .setDeleteIntent(stopPi)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOnlyAlertOnce(true)
            .setOngoing(snapshot.isPlaying)
            .addAction(
                android.R.drawable.ic_media_previous,
                getString(R.string.tts_action_prev),
                prevPi
            )
            .addAction(
                if (snapshot.isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                getString(if (snapshot.isPlaying) R.string.tts_action_pause else R.string.tts_action_play),
                playPausePi
            )
            .addAction(
                android.R.drawable.ic_media_next,
                getString(R.string.tts_action_next),
                nextPi
            )
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                getString(R.string.tts_action_stop),
                stopPi
            )
            .setStyle(
                MediaStyle()
                    .setMediaSession(session.sessionToken)
                    .setShowActionsInCompactView(0, 1, 2)
                    .setShowCancelButton(true)
                    .setCancelButtonIntent(stopPi)
            )
            .build()

        postForegroundOrNotify(notification, snapshot.isPlaying)
    }

    private fun postForegroundOrNotify(notification: Notification, isPlaying: Boolean) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        if (isPlaying) {
            try {
                val fgType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                } else {
                    0
                }
                ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgType)
            } catch (_: Exception) {
                nm?.notify(NOTIFICATION_ID, notification)
            }
        } else {
            try {
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_DETACH)
            } catch (_: Exception) {}
            nm?.notify(NOTIFICATION_ID, notification)
        }
    }

    private fun servicePendingIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(this, ReaderTtsMediaService::class.java).apply {
            this.action = action
        }
        return PendingIntent.getService(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.tts_notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.tts_notification_channel_desc)
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            setSound(null, null)
            enableVibration(false)
        }
        nm.createNotificationChannel(channel)
    }

    private fun updateWakeLock(shouldHold: Boolean) {
        val wl = wakeLock ?: return
        runCatching {
            if (shouldHold) {
                if (!wl.isHeld) {
                    wl.acquire(60L * 60L * 1000L) // 1 hour safety cap
                }
            } else if (wl.isHeld) {
                wl.release()
            }
        }
    }

    private fun stopSelfSafely() {
        updateWakeLock(false)
        runCatching {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        }
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        nm?.cancel(NOTIFICATION_ID)
        stopSelf()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        activeController?.onMediaStop()
        stopSelfSafely()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        updateWakeLock(false)
        serviceScope.cancel()
        mediaSession?.isActive = false
        mediaSession?.release()
        mediaSession = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun loadSmallCover(coverPath: String?): Bitmap? {
        if (coverPath.isNullOrBlank()) return null
        val file = File(coverPath)
        if (!file.exists() || !file.canRead()) return null
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            var sample = 1
            while (bounds.outWidth / sample > 320 || bounds.outHeight / sample > 480) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            BitmapFactory.decodeFile(file.absolutePath, opts)
        }.getOrNull()
    }

    data class TtsNotificationSnapshot(
        val bookSha1: String = "",
        val bookTitle: String = "",
        val bookAuthor: String = "",
        val snippet: String = "",
        val isActive: Boolean = false,
        val isPlaying: Boolean = false,
        val segmentIndex: Int = 0,
        val totalSegments: Int = 0,
        val speechRate: Float = 1.0f
    )

    companion object {
        private const val CHANNEL_ID = "tts_playback_channel"
        private const val NOTIFICATION_ID = 2904
        private const val ACTION_PLAY_PAUSE = "com.nightread.app.tts.PLAY_PAUSE"
        private const val ACTION_PREV = "com.nightread.app.tts.PREV"
        private const val ACTION_NEXT = "com.nightread.app.tts.NEXT"
        private const val ACTION_STOP = "com.nightread.app.tts.STOP"
        private const val ACTION_DISMISS = "com.nightread.app.tts.DISMISS"
        private const val REQ_OPEN = 5100
        private const val REQ_PREV = 5101
        private const val REQ_PLAY_PAUSE = 5102
        private const val REQ_NEXT = 5103
        private const val REQ_STOP = 5104

        @Volatile
        private var activeController: TtsMediaController? = null

        @Volatile
        private var latestState: TtsNotificationSnapshot = TtsNotificationSnapshot()

        fun registerController(controller: TtsMediaController?) {
            activeController = controller
        }

        fun unregisterController(controller: TtsMediaController) {
            if (activeController === controller) {
                activeController = null
            }
        }

        fun syncState(context: Context, snapshot: TtsNotificationSnapshot) {
            val appCtx = context.applicationContext
            latestState = snapshot
            if (!snapshot.isActive) {
                val dismissIntent = Intent(appCtx, ReaderTtsMediaService::class.java).apply {
                    action = ACTION_DISMISS
                }
                runCatching { appCtx.stopService(dismissIntent) }
                val nm = appCtx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                nm?.cancel(NOTIFICATION_ID)
                return
            }

            val intent = Intent(appCtx, ReaderTtsMediaService::class.java)
            runCatching {
                if (snapshot.isPlaying) {
                    ContextCompat.startForegroundService(appCtx, intent)
                } else {
                    appCtx.startService(intent)
                }
            }
        }
    }
}

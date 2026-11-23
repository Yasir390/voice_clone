package app.voxly.audio

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import app.voxly.MainActivity
import app.voxly.R

/**
 * Media-playback foreground service that runs while Voxly is speaking.
 *
 * Why it matters for performance: when the screen turns off, Android moves a plain
 * background app into the "background" cpuset — on big.LITTLE phones that means the
 * slow cores only, and generation dropped from 0.62× to 0.3× real-time in testing.
 * A foreground service keeps generation on the fast cores, a partial wake lock keeps
 * the CPU awake while buffering, and the notification gives lock-screen Pause/Stop.
 */
class SpeakingService : Service() {

    /** Implemented by the bridge so notification buttons can control playback. */
    interface Controls {
        fun togglePause()
        fun stop()
        val isPaused: Boolean
    }

    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_TOGGLE -> controls?.togglePause()
            ACTION_STOP -> { controls?.stop(); stopSelf(); return START_NOT_STICKY }
        }
        val title = intent?.getStringExtra(EXTRA_TITLE) ?: lastTitle
        lastTitle = title
        val notification = buildNotification(title, controls?.isPaused == true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        if (wakeLock == null) {
            wakeLock = (getSystemService(POWER_SERVICE) as PowerManager)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "voxly:speaking")
                .apply { setReferenceCounted(false); acquire(30 * 60_000L) }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        super.onDestroy()
    }

    private fun buildNotification(title: String, paused: Boolean): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Playback", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Shown while Voxly is speaking"
                    setShowBadge(false)
                }
            )
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        fun action(act: String, req: Int) = PendingIntent.getService(
            this, req, Intent(this, SpeakingService::class.java).setAction(act),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_voxly)
            .setContentTitle(if (paused) "Paused" else "Speaking")
            .setContentText(title)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_TRANSPORT)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(
                Notification.Action.Builder(
                    null, if (paused) "Resume" else "Pause", action(ACTION_TOGGLE, 1),
                ).build()
            )
            .addAction(Notification.Action.Builder(null, "Stop", action(ACTION_STOP, 2)).build())
            .setStyle(Notification.MediaStyle().setShowActionsInCompactView(0, 1))
            .build()
    }

    companion object {
        private const val CHANNEL = "playback"
        private const val NOTIFICATION_ID = 42
        private const val EXTRA_TITLE = "title"
        private const val ACTION_TOGGLE = "app.voxly.TOGGLE"
        private const val ACTION_STOP = "app.voxly.STOP"
        private const val ACTION_REFRESH = "app.voxly.REFRESH"

        @Volatile var controls: Controls? = null
        private var lastTitle = "Voxly"

        fun start(context: Context, title: String) {
            val i = Intent(context, SpeakingService::class.java).putExtra(EXTRA_TITLE, title.take(120))
            runCatching { context.startForegroundService(i) }
        }

        /** Re-renders the notification (e.g. after pause/resume from inside the app). */
        fun refresh(context: Context) {
            runCatching {
                context.startService(Intent(context, SpeakingService::class.java).setAction(ACTION_REFRESH))
            }
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, SpeakingService::class.java)) }
        }
    }
}

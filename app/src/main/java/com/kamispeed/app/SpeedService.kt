package com.kamispeed.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.kamispeed.app.data.SettingsStore
import com.kamispeed.container.GuestClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Foreground service in Host process: keeps overlay & :guest IPC alive with notification controls.
 */
class SpeedService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        try {
            startForeground(NOTIFICATION_ID, buildNotification())
        } catch (_: Throwable) {
        }
        scope.launch {
            SpeedState.state.collect { refreshNotification() }
        }
        scope.launch {
            GuestClient.activePackage.collect { refreshNotification() }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_SHOW_PANEL -> {
                FloatUi.attach(this)
                FloatUi.setEnabled(SettingsStore.settings.value.floatEnabled)
                FloatUi.expandToPanel()
                refreshNotification()
            }
            ACTION_HIDE_PANEL -> {
                FloatUi.attach(this)
                FloatUi.collapseToBall()
            }
            ACTION_TOGGLE -> {
                SpeedState.setEnabled(!SpeedState.enabled)
                refreshNotification()
            }
            ACTION_TOGGLE_PAUSE -> {
                SpeedState.togglePaused()
                refreshNotification()
            }
            ACTION_STOP_GUEST -> {
                GuestClient.stopGuest()
                refreshNotification()
            }
            ACTION_STOP -> {
                FloatUi.setEnabled(false)
                stopSelf()
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        FloatUi.destroy()
        super.onDestroy()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notif_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notif_channel_desc)
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT

        val content = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), flags
        )
        val toggle = PendingIntent.getService(
            this, 1, Intent(this, SpeedService::class.java).setAction(ACTION_TOGGLE), flags
        )
        val pause = PendingIntent.getService(
            this, 2, Intent(this, SpeedService::class.java).setAction(ACTION_TOGGLE_PAUSE), flags
        )
        val stopGuest = PendingIntent.getService(
            this, 3, Intent(this, SpeedService::class.java).setAction(ACTION_STOP_GUEST), flags
        )

        val snap = SpeedState.state.value
        val activePkg = GuestClient.activePackage.value
        val slots = GuestClient.stats.value.hookedSlots

        val status = when {
            snap.paused -> getString(R.string.notif_status_paused, activePkg ?: getString(R.string.app_name))
            snap.enabled -> getString(R.string.notif_status_running, snap.speed, slots)
            else -> getString(R.string.notif_status_ready)
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_app)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(status)
            .setContentIntent(content)
            .addAction(
                0,
                getString(if (snap.enabled) R.string.notif_action_disable else R.string.notif_action_enable),
                toggle
            )
            .addAction(
                0,
                getString(if (snap.paused) R.string.notif_action_resume else R.string.notif_action_pause),
                pause
            )
            .apply {
                if (!activePkg.isNullOrEmpty()) {
                    addAction(0, getString(R.string.notif_action_stop_guest), stopGuest)
                }
            }
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun refreshNotification() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        nm.notify(NOTIFICATION_ID, buildNotification())
    }

    companion object {
        private const val CHANNEL_ID = "kamispeed_engine"
        private const val NOTIFICATION_ID = 1001

        const val ACTION_SHOW_PANEL = "com.kamispeed.app.SHOW_PANEL"
        const val ACTION_HIDE_PANEL = "com.kamispeed.app.HIDE_PANEL"
        const val ACTION_TOGGLE = "com.kamispeed.app.TOGGLE"
        const val ACTION_TOGGLE_PAUSE = "com.kamispeed.app.TOGGLE_PAUSE"
        const val ACTION_STOP_GUEST = "com.kamispeed.app.STOP_GUEST"
        const val ACTION_STOP = "com.kamispeed.app.STOP"

        fun send(context: Context, action: String) {
            val intent = Intent(context, SpeedService::class.java).setAction(action)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (_: Throwable) {
            }
        }
    }
}

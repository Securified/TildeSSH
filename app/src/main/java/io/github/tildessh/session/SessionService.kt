package io.github.tildessh.session

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import io.github.tildessh.AppIntents
import io.github.tildessh.R
import io.github.tildessh.appContainer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

internal fun shouldStopSessionService(observedActive: Int, currentActive: Int): Boolean =
    observedActive == 0 && currentActive == 0

/** Keeps the sessions alive in the background. The notification never names hosts. */
class SessionService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var watcher: Job? = null
    private var lastStartId = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.notification_channel), NotificationManager.IMPORTANCE_LOW),
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        val sessions = appContainer.sessions
        if (intent?.action == ACTION_DISCONNECT_ALL) sessions.closeAll()

        val active = sessions.infos.value.count { it.isActive }
        // Required after startForegroundService(), even when there is nothing to keep alive.
        startForeground(NOTIFICATION_ID, build(active), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)

        if (active == 0) {
            stop(active)
        } else if (watcher == null) {
            watcher = scope.launch {
                // Also rebuilt when dynamic color is switched, to update the accent.
                combine(
                    sessions.infos.map { list -> list.count { it.isActive } }.distinctUntilChanged(),
                    appContainer.currentSettings.map { it?.dynamicColor }.distinctUntilChanged(),
                ) { n, _ -> n }.collect { n ->
                    if (n == 0) {
                        stop(n)
                    } else {
                        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, build(n))
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun stop(observedActive: Int) {
        // A zero-count emission may predate a newer start. Decide from current state on the main thread.
        val currentActive = appContainer.sessions.infos.value.count { it.isActive }
        if (!shouldStopSessionService(observedActive, currentActive)) return
        stopForeground(STOP_FOREGROUND_REMOVE)
        // Does nothing if another start was requested since. Its onStartCommand decides again.
        stopSelfResult(lastStartId)
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun build(active: Int): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            AppIntents.showTerminal(this),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val disconnect = PendingIntent.getService(
            this,
            1,
            Intent(this, SessionService::class.java).setAction(ACTION_DISCONNECT_ALL),
            PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(accentColor())
            .setContentTitle(getString(R.string.app_name))
            .setContentText(resources.getQuantityString(R.plurals.sessions_active, active, active))
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_SERVICE)
            .addAction(
                Notification.Action.Builder(null, getString(R.string.notification_disconnect_all), disconnect)
                    .setAuthenticationRequired(true) // not for whoever picks up the locked phone
                    .build(),
            )
            .build()
    }

    private fun accentColor(): Int = getColor(
        if (appContainer.currentSettings.value?.dynamicColor != false) {
            android.R.color.system_accent1_600
        } else {
            R.color.ic_launcher_background
        },
    )

    companion object {
        private const val CHANNEL = "sessions"
        private const val NOTIFICATION_ID = 1
        private const val ACTION_DISCONNECT_ALL = "io.github.tildessh.action.DISCONNECT_ALL"

        fun keepAlive(context: Context) = KeepAlive {
            try {
                context.startForegroundService(Intent(context, SessionService::class.java))
            } catch (_: ForegroundServiceStartNotAllowedException) {
                // The app left the foreground before the session started. The session runs without this protection
                // until SessionManager.resumeKeepAlive() asks again.
            }
        }
    }
}

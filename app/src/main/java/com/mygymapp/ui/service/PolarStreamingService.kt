package com.mygymapp.ui.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.mygymapp.data.polar.PolarManager
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class PolarStreamingService : Service() {

    @Inject lateinit var polarManager: PolarManager

    companion object {
        // v2 suffix: a channel's importance is fixed once created, so we need a fresh id to
        // downgrade the ongoing notification to IMPORTANCE_MIN on devices that already had the
        // old LOW channel. The legacy channel is deleted in createNotificationChannel().
        const val CHANNEL_ID = "polar_hr_channel_min"
        private const val LEGACY_CHANNEL_ID = "polar_hr_channel"
        const val ALERT_CHANNEL_ID = "polar_hr_alert"
        const val NOTIFICATION_ID = 1002
        const val ALERT_NOTIFICATION_ID = 1003
        private const val ACTION_START = "com.mygymapp.START_POLAR"
        private const val ACTION_SCANNING = "com.mygymapp.SCANNING_POLAR"
        private const val ACTION_STOP = "com.mygymapp.STOP_POLAR"
        private const val ACTION_UPDATE_HR = "com.mygymapp.UPDATE_POLAR_HR"
        private const val ACTION_RECONNECTING = "com.mygymapp.RECONNECTING_POLAR"
        private const val ACTION_STANDBY = "com.mygymapp.STANDBY_POLAR"
        private const val EXTRA_HR = "hr"
        private const val EXTRA_DEVICE = "device"

        /** True while the service is up (set on START, cleared on STOP/onDestroy). */
        @Volatile
        private var isRunning = false

        /**
         * Best-effort from any thread/state: a backgrounded caller on Android 12+ hits
         * `ForegroundServiceStartNotAllowedException`, which must never escape into an Rx
         * `onNext` (it would route to `onError` and spin the 2s stream-restart loop
         * forever while backgrounded). Swallowed — the in-app link icon is the source
         * of truth when the notification can't be (re)started.
         */
        fun start(context: Context, deviceName: String?) {
            try {
                val intent = Intent(context, PolarStreamingService::class.java).apply {
                    action = ACTION_START
                    putExtra(EXTRA_DEVICE, deviceName ?: "Polar H10")
                }
                // If the service is already running (e.g. the scan keepalive), only the
                // notification state changes — no need to start a foreground service again
                // from a possibly backgrounded callback thread.
                if (isRunning) context.startService(intent) else context.startForegroundService(intent)
            } catch (t: Throwable) {
                // Background start not allowed — BLE continues without the FGS; the OS
                // may kill it while backgrounded, but that beats a crash/restart loop.
            }
        }

        /**
         * Scan-only keepalive for the connection screen. Android throttles/suspends
         * background BLE scans when the screen turns off unless the app holds a
         * foreground service; this keeps the process foreground while the screen waits
         * for a known strap, with a "Searching for Polar…" notification. On connect the
         * service transitions to the normal [start] state (HR/connecting).
         *
         * @return true when the start intent was accepted; false when the caller is
         * backgrounded (Android 12+ background-start restriction) so it can retry the
         * next time the screen is foreground.
         */
        fun startScanning(context: Context, deviceName: String?): Boolean {
            return try {
                val intent = Intent(context, PolarStreamingService::class.java).apply {
                    action = ACTION_SCANNING
                    putExtra(EXTRA_DEVICE, deviceName ?: "Polar H10")
                }
                if (isRunning) context.startService(intent) else context.startForegroundService(intent)
                true
            } catch (t: Throwable) {
                // Background start not allowed — the scan still works while visible.
                false
            }
        }

        fun stop(context: Context) {
            // Best-effort: tell a running service to tear itself down cleanly.
            // startService() throws from the background on Android 8+ (the service may
            // not currently be foreground, e.g. the strap dropped while the app was
            // backgrounded), so it is wrapped and always followed by forceStop() below,
            // which does not depend on being allowed to start a service.
            try {
                val intent = Intent(context, PolarStreamingService::class.java).apply {
                    action = ACTION_STOP
                }
                context.startService(intent)
            } catch (t: Throwable) {
                // BackgroundServiceStartNotAllowedException / IllegalStateException —
                // fall through to forceStop().
            }
            forceStop(context)
        }

        /**
         * Unconditionally kill the ongoing HR notification and stop the service, without
         * routing an intent through onStartCommand(). Safe to call from the background and
         * when the process holds no started-service token — the notification is cancelled
         * directly and stopService() is a no-op if nothing is running. This is the reliable
         * teardown: [stop] can silently fail when the app is backgrounded and the strap is
         * powered off, which used to leave the "XX BPM" notification stuck on screen.
         */
        // Lint mistakes Context.stopService(Intent) for a callback-removal API.
        // Android matches the Intent's service component, not the Intent object's identity.
        @android.annotation.SuppressLint("ImplicitSamInstance")
        fun forceStop(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java)
            nm?.cancel(NOTIFICATION_ID)
            nm?.cancel(ALERT_NOTIFICATION_ID)
            try {
                context.stopService(Intent(context, PolarStreamingService::class.java))
            } catch (t: Throwable) {
                // Nothing running / not allowed — the notification is already gone, which
                // is the user-visible part.
            }
        }

        /**
         * No-op unless the service is running: never resurrects a notification that
         * [forceStop] just removed, and never attempts a background start that would
         * throw. Callers additionally throttle (see `HrNotificationThrottle`) so this
         * fires at most every few seconds instead of on every ~1 Hz HR sample.
         */
        fun updateHr(context: Context, hr: Int) {
            if (!isRunning) return
            try {
                val intent = Intent(context, PolarStreamingService::class.java).apply {
                    action = ACTION_UPDATE_HR
                    putExtra(EXTRA_HR, hr)
                }
                context.startService(intent)
            } catch (t: Throwable) {
                // BackgroundServiceStartNotAllowedException — notification keeps last text.
            }
        }

        /** Switch the ongoing notification to a "Reconnecting…" state (sensor dropped). */
        fun setReconnecting(context: Context) {
            if (!isRunning) return
            try {
                val intent = Intent(context, PolarStreamingService::class.java).apply {
                    action = ACTION_RECONNECTING
                }
                context.startService(intent)
            } catch (t: Throwable) {
                // Background start not allowed — the in-app icon shows the drop instead.
            }
        }

        /**
         * Switch the ongoing notification to a "Standby" state (BLE link kept, HR/ECG
         * streams paused to save the strap's battery). No-op if the service isn't running —
         * in particular this never resurrects a notification that [forceStop] (e.g. at
         * session end) just removed. Best-effort from any thread: a backgrounded caller
         * may hit BackgroundServiceStartNotAllowedException, which is swallowed — the
         * in-app standby icon remains the source of truth.
         */
        fun setStandby(context: Context, deviceName: String?) {
            if (!isRunning) return
            try {
                val intent = Intent(context, PolarStreamingService::class.java).apply {
                    action = ACTION_STANDBY
                    putExtra(EXTRA_DEVICE, deviceName ?: "Polar H10")
                }
                context.startService(intent)
            } catch (t: Throwable) {
                // Background start not allowed — notification keeps its last text.
            }
        }

        /**
         * Fire a one-shot heads-up notification *with sound* when the sensor disconnects.
         * Independent of the foreground-service notification, on a high-importance channel.
         */
        fun notifyDisconnected(context: Context, deviceName: String?) {
            ensureAlertChannel(context)
            val notification = NotificationCompat.Builder(context, ALERT_CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_sys_warning)
                .setContentTitle("Heart rate sensor disconnected")
                .setContentText("${deviceName ?: "Polar H10"} lost connection — reconnecting…")
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_ERROR)
                .setAutoCancel(true)
                .build()
            context.getSystemService(NotificationManager::class.java)
                .notify(ALERT_NOTIFICATION_ID, notification)
        }

        /** Dismiss the disconnect alert (e.g. once reconnected). */
        fun clearDisconnectAlert(context: Context) {
            context.getSystemService(NotificationManager::class.java)
                .cancel(ALERT_NOTIFICATION_ID)
        }

        private fun ensureAlertChannel(context: Context) {
            val channel = NotificationChannel(
                ALERT_CHANNEL_ID,
                "Heart Rate Alerts",
                // HIGH → heads-up pop-up with the default notification sound.
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "Alerts when the Polar sensor disconnects"
                setShowBadge(true)
                enableVibration(true)
            }
            context.getSystemService(NotificationManager::class.java)
                .createNotificationChannel(channel)
        }
    }

    private var linkState = ServiceLinkState()
    private var deviceName: String = "Polar H10"

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null || intent.action == null) {
            // OS restarted us via START_STICKY with no context — no active session to serve.
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        when (intent.action) {
            ACTION_START, ACTION_SCANNING -> {
                deviceName = intent.getStringExtra(EXTRA_DEVICE) ?: "Polar H10"
                linkState = linkState.onAction(
                    if (intent.action == ACTION_SCANNING) {
                        ServiceLinkAction.SCANNING
                    } else {
                        ServiceLinkAction.START
                    },
                )
                isRunning = true
                startForegroundWithNotification(buildNotification())
            }
            ACTION_UPDATE_HR -> {
                val hr = intent.getIntExtra(EXTRA_HR, 0)
                if (hr > 0) {
                    linkState = linkState.onAction(ServiceLinkAction.UPDATE_HR, hr)
                    getSystemService(NotificationManager::class.java)
                        .notify(NOTIFICATION_ID, buildNotification())
                }
            }
            ACTION_RECONNECTING -> {
                linkState = linkState.onAction(ServiceLinkAction.RECONNECTING)
                getSystemService(NotificationManager::class.java)
                    .notify(NOTIFICATION_ID, buildNotification())
            }
            ACTION_STANDBY -> {
                deviceName = intent.getStringExtra(EXTRA_DEVICE) ?: deviceName
                linkState = linkState.onAction(ServiceLinkAction.STANDBY)
                getSystemService(NotificationManager::class.java)
                    .notify(NOTIFICATION_ID, buildNotification())
            }
            ACTION_STOP -> {
                isRunning = false
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        isRunning = false
        super.onDestroy()
    }

    /**
     * The user swiped the app away from recents. A foreground service survives this, so without
     * an explicit teardown the HR notification lingers and the Polar stays connected. Force a
     * full disconnect (disposes streams, drops the BLE link, clears the notification).
     */
    override fun onTaskRemoved(rootIntent: Intent?) {
        polarManager.disconnect()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        super.onTaskRemoved(rootIntent)
    }

    private fun startForegroundWithNotification(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun buildNotification(): Notification {
        val title = serviceNotificationTitle(linkState)

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle(title)
            .setContentText(deviceName)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            // PRIORITY_MIN keeps the icon out of the status bar (collapsed in the shade).
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Heart Rate Monitor",
            // MIN → no status-bar icon, collapsed at the bottom of the shade, silent.
            NotificationManager.IMPORTANCE_MIN,
        ).apply {
            description = "Polar H10 heart rate streaming"
            setShowBadge(false)
            setSound(null, null)
        }
        val nm = getSystemService(NotificationManager::class.java)
        nm.deleteNotificationChannel(LEGACY_CHANNEL_ID)
        nm.createNotificationChannel(channel)
    }
}

package app.reelay.app.service

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.reelay.app.R
import app.reelay.app.ReelayApp
import app.reelay.app.ui.MainActivity
import app.reelay.domain.model.ServerState
import app.reelay.domain.model.UploadStatus
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Foreground service that keeps the web remote reachable while the app is in use, including during
 * playback and when the TV briefly shows another app. It holds a Wi-Fi lock (so uploads aren't
 * throttled) and a CPU wake lock only while an upload is in progress.
 */
class RemoteServerService : Service() {

    private val container get() = (application as ReelayApp).container
    private var observer: Job? = null
    private var uploadObserver: Job? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var uploadWakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        startInForeground(getString(R.string.notification_title), null)
        acquireWifiLock()

        // Start first so the status observer below never sees a stale ERROR from an earlier attempt.
        container.scope.launch { container.server.start() }
        observer = container.scope.launch {
            container.server.status.collect { status ->
                when (status.state) {
                    ServerState.RUNNING -> updateNotification(status.url ?: "Port ${status.port}")
                    ServerState.ERROR -> {
                        Log.w(TAG, "Server failed: ${status.error}")
                        stopSelf()
                    }
                    else -> Unit
                }
            }
        }
        uploadObserver = container.scope.launch {
            container.server.uploads
                .map { list -> list.any { it.status == UploadStatus.RECEIVING } }
                .distinctUntilChanged()
                .collect { active -> setUploadWakeLock(active) }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // The user swiped the app away: shut everything down.
        stopSelf()
    }

    override fun onDestroy() {
        observer?.cancel()
        uploadObserver?.cancel()
        setUploadWakeLock(false)
        wifiLock?.takeIf { it.isHeld }?.release()
        container.scope.launch { container.server.stop() }
        super.onDestroy()
    }

    private fun startInForeground(title: String, text: String?) {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK or ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(title, text), type)
    }

    private fun updateNotification(text: String) {
        getSystemService(NotificationManager::class.java)
            .notify(NOTIFICATION_ID, buildNotification(getString(R.string.notification_title), text))
    }

    private fun buildNotification(title: String, text: String?): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, RemoteServerService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(open)
            .addAction(0, getString(R.string.notification_stop), stop)
            .build()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, getString(R.string.notification_channel), NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    @SuppressLint("WakelockTimeout")
    @Suppress("DEPRECATION")
    private fun acquireWifiLock() {
        runCatching {
            val wifi = applicationContext.getSystemService(WifiManager::class.java)
            wifiLock = wifi.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "Reelay:remote").apply {
                setReferenceCounted(false)
                acquire()
            }
        }
    }

    private fun setUploadWakeLock(active: Boolean) {
        if (active) {
            if (uploadWakeLock?.isHeld == true) return
            uploadWakeLock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Reelay:upload")
                .apply { acquire(6 * 60 * 60 * 1000L) }
        } else {
            uploadWakeLock?.takeIf { it.isHeld }?.release()
            uploadWakeLock = null
        }
    }

    companion object {
        private const val TAG = "RemoteServerService"
        private const val CHANNEL_ID = "web_remote"
        private const val NOTIFICATION_ID = 42
        private const val ACTION_STOP = "app.reelay.app.STOP_SERVER"

        /** Starts the web remote. Must be called while the app is in the foreground. */
        fun start(context: Context) {
            val app = context.applicationContext as ReelayApp
            try {
                ContextCompat.startForegroundService(context, Intent(context, RemoteServerService::class.java))
            } catch (e: Exception) {
                // Foreground service start not allowed (e.g. background start on Android 12+):
                // run the server without the service while the app is visible.
                Log.w(TAG, "Couldn't start foreground service; running server directly", e)
                app.container.scope.launch { app.container.server.start() }
            }
        }

        fun stop(context: Context) {
            val app = context.applicationContext as ReelayApp
            context.stopService(Intent(context, RemoteServerService::class.java))
            app.container.scope.launch { app.container.server.stop() }
        }
    }
}

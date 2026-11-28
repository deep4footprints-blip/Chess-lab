package app.chesslab.analysis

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
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import app.chesslab.ChessLabApp
import app.chesslab.MainActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger

/**
 * Foreground service that keeps long analyses alive while the app is in the background.
 * Games are processed one at a time; progress survives interruption because every position's
 * result is stored as soon as it is computed.
 */
class AnalysisService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val queue = Channel<String>(Channel.UNLIMITED)
    private val pending = AtomicInteger(0)
    private var worker: Job? = null
    private var current: Job? = null
    private var progressJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureChannel()
        startForegroundCompat(buildNotification("Preparing analysis…", 0, 0))
        when (intent?.action) {
            ACTION_CANCEL -> {
                // Drop everything queued, stop the running job (partial results stay stored).
                while (queue.tryReceive().isSuccess) pending.decrementAndGet()
                current?.cancel()
            }
            else -> intent?.getStringArrayExtra(EXTRA_GAME_IDS)?.also {
                if (intent.getBooleanExtra(EXTRA_EXCLUSIVE, false)) {
                    // A single game the user is looking at right now: it replaces any batch work.
                    while (queue.tryReceive().isSuccess) pending.decrementAndGet()
                    current?.cancel()
                }
            }?.forEach { id ->
                pending.incrementAndGet()
                queue.trySend(id)
            }
        }
        if (worker?.isActive != true) startWorker()
        return START_NOT_STICKY
    }

    private fun startWorker() {
        val app = application as ChessLabApp
        val coordinator = app.container.coordinator
        progressJob = scope.launch {
            coordinator.progress.collect { p ->
                if (p != null) notify(buildNotification("${p.stage} (${p.done}/${p.total})", p.done, p.total))
            }
        }
        worker = scope.launch {
            try {
                while (pending.get() > 0) {
                    val id = queue.receive()
                    current = launch { coordinator.analyzeGame(id) }
                    try { current?.join() } catch (_: CancellationException) {}
                    pending.decrementAndGet()
                }
            } finally {
                progressJob?.cancel()
                stopForegroundCompat()
                stopSelf()
            }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                nm.createNotificationChannel(NotificationChannel(CHANNEL_ID, "Game analysis", NotificationManager.IMPORTANCE_LOW))
            }
        }
    }

    private fun buildNotification(text: String, done: Int, total: Int): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val cancel = PendingIntent.getService(
            this, 1, Intent(this, AnalysisService::class.java).setAction(ACTION_CANCEL), PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_popup_sync)
            .setContentTitle("Chess Lab analysis")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .setProgress(total, done, total == 0)
            .addAction(0, "Cancel", cancel)
            .build()
    }

    private fun notify(n: Notification) {
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, n)
    }

    private fun startForegroundCompat(n: Notification) {
        if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else startForeground(NOTIFICATION_ID, n)
    }

    @Suppress("DEPRECATION")
    private fun stopForegroundCompat() {
        if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE) else stopForeground(true)
    }

    companion object {
        private const val CHANNEL_ID = "analysis"
        private const val NOTIFICATION_ID = 41
        private const val ACTION_CANCEL = "app.chesslab.CANCEL_ANALYSIS"
        private const val EXTRA_GAME_IDS = "gameIds"
        private const val EXTRA_EXCLUSIVE = "exclusive"

        fun start(context: Context, gameIds: List<String>, exclusive: Boolean = false) {
            val i = Intent(context, AnalysisService::class.java)
                .putExtra(EXTRA_GAME_IDS, gameIds.toTypedArray()).putExtra(EXTRA_EXCLUSIVE, exclusive)
            ContextCompat.startForegroundService(context, i)
        }

        fun cancel(context: Context) {
            context.startService(Intent(context, AnalysisService::class.java).setAction(ACTION_CANCEL))
        }
    }
}

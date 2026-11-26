package com.sahas.hawk

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.sahas.hawk.data.DownloadItem
import com.sahas.hawk.data.Downloads
import com.sahas.hawk.data.Engine
import com.sahas.hawk.data.Status
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** Keeps downloads alive while the app is in the background and reports progress in the shade. */
class DownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val jobs = HashMap<String, Job>()
    private val slots = Semaphore(2)
    private val manager by lazy { getSystemService(NotificationManager::class.java) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_PROGRESS, "Download progress", NotificationManager.IMPORTANCE_LOW),
        )
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_DONE, "Finished downloads", NotificationManager.IMPORTANCE_DEFAULT),
        )
        scope.launch {
            while (true) {
                delay(700)
                if (jobs.isNotEmpty()) manager.notify(ONGOING_ID, progressNotification())
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ServiceCompat.startForeground(
            this, ONGOING_ID, progressNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
        )
        val id = intent?.getStringExtra(EXTRA_ID)
        when (intent?.action) {
            ACTION_START -> if (id != null && id !in jobs) jobs[id] = scope.launch { run(id) }
            ACTION_CANCEL -> if (id != null) {
                Engine.cancel(id)
                jobs[id]?.cancel()
                // Covers items that were still waiting for a slot.
                Downloads.update(id, save = true) { if (it.active) it.copy(status = Status.CANCELED) else it }
            }
        }
        stopIfIdle()
        return START_NOT_STICKY
    }

    private suspend fun run(id: String) {
        try {
            slots.withPermit {
                val item = Downloads.get(id) ?: return
                Downloads.update(id) { it.copy(status = Status.RUNNING, stage = "Preparing…") }
                var last = 0L
                val files = Engine.download(item) { percent, eta, stage ->
                    val now = SystemClock.elapsedRealtime()
                    if (now - last < 150 && stage == null) return@download
                    last = now
                    Downloads.update(id) { it.copy(progress = percent / 100f, etaSec = eta, stage = stage) }
                }
                Downloads.update(id, save = true) {
                    it.copy(status = Status.DONE, progress = 1f, files = files, stage = null, error = null)
                }
                Downloads.get(id)?.let(::notifyDone)
            }
        } catch (e: CancellationException) {
            Downloads.update(id, save = true) { it.copy(status = Status.CANCELED, stage = null) }
        } catch (e: Throwable) {
            Downloads.update(id, save = true) {
                it.copy(status = Status.FAILED, stage = null, error = e.message ?: "Download failed")
            }
        } finally {
            jobs.remove(id)
            stopIfIdle()
        }
    }

    private fun stopIfIdle() {
        if (jobs.isEmpty()) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun openApp(): PendingIntent = PendingIntent.getActivity(
        this, 0,
        Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_SHOW_DOWNLOADS, true)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun progressNotification(): Notification {
        val active = Downloads.items.value.filter { it.active }
        val running = active.firstOrNull { it.status == Status.RUNNING } ?: active.firstOrNull()
        val percent = ((running?.progress ?: 0f) * 100).toInt()
        return NotificationCompat.Builder(this, CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_stat_hawk)
            .setColor(getColor(R.color.brand))
            .setContentTitle(running?.title ?: "Hawk")
            .setContentText(
                when {
                    running == null -> "Finishing up…"
                    active.size > 1 -> "$percent% · ${active.size - 1} more in queue"
                    else -> running.stage ?: "$percent%"
                },
            )
            .setProgress(100, percent, running == null || (percent == 0 && running.stage != null))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openApp())
            .build()
    }

    private fun notifyDone(item: DownloadItem) {
        val n = NotificationCompat.Builder(this, CHANNEL_DONE)
            .setSmallIcon(R.drawable.ic_stat_hawk)
            .setColor(getColor(R.color.brand))
            .setContentTitle("Download complete")
            .setContentText(item.title)
            .setAutoCancel(true)
            .setContentIntent(openApp())
            .build()
        manager.notify(item.id.hashCode(), n)
    }

    companion object {
        const val ACTION_START = "com.sahas.hawk.START"
        const val ACTION_CANCEL = "com.sahas.hawk.CANCEL"
        private const val EXTRA_ID = "id"
        private const val CHANNEL_PROGRESS = "progress"
        private const val CHANNEL_DONE = "done"
        private const val ONGOING_ID = 1

        fun intent(context: Context, action: String, id: String): Intent =
            Intent(context, DownloadService::class.java).setAction(action).putExtra(EXTRA_ID, id)
    }
}

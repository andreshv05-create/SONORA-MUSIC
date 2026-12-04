package app.sonora.repository.manager

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.work.ForegroundInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

private val connected = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

/** Sincroniza una vez al día cuando hay red. */
class SyncWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        RepositoryManager.get(applicationContext).syncAll()
        return Result.success()
    }

    companion object {
        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<SyncWorker>(1, TimeUnit.DAYS).setConstraints(connected).build()
            WorkManager.getInstance(context)
                .enqueueUniquePeriodicWork("repository-sync", ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}

data class DownloadStates(
    val running: Set<String> = emptySet(),
    val failed: Set<String> = emptySet(),
    val paused: Set<String> = emptySet(),
)

/** Vacía la cola con varias descargas a la vez. Solo hay uno trabajando en cada momento. */
class DownloadWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val manager = RepositoryManager.get(applicationContext)
        // Lo que quedó "descargando" es de una ejecución que Android detuvo.
        manager.interruptedDownloads()
        if (manager.queuedDownloads().isEmpty()) return Result.success()
        // Sin el aviso, Android puede cortar la tarea a los 10 minutos; si no deja mostrarlo, se sigue igual.
        runCatching { setForeground(foregroundInfo()) }
        coroutineScope {
            val active = HashMap<String, Job>()
            while (true) {
                active.values.removeAll { it.isCompleted }
                val free = manager.downloadLimit - active.size
                val waiting = manager.queuedDownloads().filter { it.trackId !in active }
                if (active.isEmpty() && waiting.isEmpty()) break
                waiting.take(maxOf(free, 0)).forEach { task ->
                    active[task.trackId] = launch(Dispatchers.IO) { manager.runDownload(task.trackId) }
                }
                delay(300)
            }
        }
        return Result.success()
    }

    private fun foregroundInfo(): ForegroundInfo {
        val context = applicationContext
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.download_channel), NotificationManager.IMPORTANCE_LOW),
        )
        val notification = Notification.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(context.getString(R.string.download_notification))
            .setOngoing(true)
            .build()
        return if (Build.VERSION.SDK_INT >= 29) {
            ForegroundInfo(NOTIFICATION, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(NOTIFICATION, notification)
        }
    }

    companion object {
        private const val CHANNEL = "downloads"
        private const val NOTIFICATION = 2001

        internal fun start(context: Context) {
            val request = OneTimeWorkRequestBuilder<DownloadWorker>().setConstraints(connected).build()
            // Si ya hay uno, este se ejecuta después y recoge lo que haya quedado.
            WorkManager.getInstance(context)
                .enqueueUniqueWork("download-queue", ExistingWorkPolicy.APPEND_OR_REPLACE, request)
        }
    }
}

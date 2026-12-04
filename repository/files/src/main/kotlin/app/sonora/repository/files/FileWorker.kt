package app.sonora.repository.files

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Vacía la cola de archivos, también después de cerrar la app. */
class FileWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val manager = FileRepositories.get(applicationContext)
        manager.interrupted()
        if (manager.pending().isEmpty()) return Result.success()
        runCatching { setForeground(foregroundInfo()) }
        coroutineScope {
            val active = HashMap<Pending, Job>()
            while (true) {
                active.values.removeAll { it.isCompleted }
                val waiting = manager.pending().filter { it !in active }
                if (active.isEmpty() && waiting.isEmpty()) break
                waiting.take(maxOf(manager.limit - active.size, 0)).forEach { active[it] = launch { manager.run(it) } }
                delay(200)
            }
        }
        return Result.success()
    }

    private fun foregroundInfo(): ForegroundInfo {
        val context = applicationContext
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.files_channel), NotificationManager.IMPORTANCE_LOW),
        )
        val notification = Notification.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(context.getString(R.string.files_notification))
            .setOngoing(true)
            .build()
        return if (Build.VERSION.SDK_INT >= 29) {
            ForegroundInfo(NOTIFICATION, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(NOTIFICATION, notification)
        }
    }

    companion object {
        private const val CHANNEL = "files"
        private const val NOTIFICATION = 2002

        internal fun start(context: Context) {
            val request = OneTimeWorkRequestBuilder<FileWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context)
                .enqueueUniqueWork("file-queue", ExistingWorkPolicy.APPEND_OR_REPLACE, request)
        }
    }
}

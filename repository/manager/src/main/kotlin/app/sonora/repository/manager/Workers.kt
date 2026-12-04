package app.sonora.repository.manager

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.sonora.repository.api.Problem
import app.sonora.repository.api.SourceException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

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

data class DownloadStates(val running: Set<String> = emptySet(), val failed: Set<String> = emptySet())

class DownloadWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val trackId = inputData.getString(TRACK) ?: return Result.failure()
        return try {
            RepositoryManager.get(applicationContext).performDownload(trackId)
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: SourceException) {
            if (e.problem == Problem.UNREACHABLE && runAttemptCount < 3) Result.retry() else Result.failure()
        } catch (e: Exception) {
            Result.failure()
        }
    }

    companion object {
        private const val TRACK = "track"
        private const val TAG = "download"
        private const val PREFIX = "track="

        private fun name(trackId: String) = "download:$trackId"

        internal fun enqueue(context: Context, trackId: String) {
            val request = OneTimeWorkRequestBuilder<DownloadWorker>()
                .setInputData(workDataOf(TRACK to trackId))
                .setConstraints(connected)
                .addTag(TAG)
                .addTag(PREFIX + trackId)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(name(trackId), ExistingWorkPolicy.REPLACE, request)
        }

        internal fun cancel(context: Context, trackId: String) {
            WorkManager.getInstance(context).cancelUniqueWork(name(trackId))
        }

        fun states(context: Context): Flow<DownloadStates> =
            WorkManager.getInstance(context).getWorkInfosByTagFlow(TAG).map { infos ->
                fun ids(vararg states: WorkInfo.State) = infos.filter { it.state in states }
                    .mapNotNull { info -> info.tags.firstOrNull { it.startsWith(PREFIX) }?.removePrefix(PREFIX) }
                    .toSet()
                DownloadStates(ids(WorkInfo.State.ENQUEUED, WorkInfo.State.RUNNING), ids(WorkInfo.State.FAILED))
            }
    }
}

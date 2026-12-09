package io.nekohasekai.sagernet.adblock

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.nekohasekai.sagernet.ktx.Logs
import java.util.concurrent.TimeUnit

class AdBlockUpdateWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        return try {
            val summary = FilterListUpdater.updateAllEnabled(applicationContext)
            AdBlockController.hotReload(applicationContext)
            Logs.i(
                "AdBlockUpdateWorker finished: updated=${summary.updatedCount}, " +
                    "failed=${summary.failedLists.size}, totalRules=${summary.compiled.totalBlockRules}",
            )
            if (summary.updatedCount == 0 && summary.failedLists.isNotEmpty() && runAttemptCount < 2) {
                Result.retry()
            } else {
                Result.success()
            }
        } catch (e: Exception) {
            Logs.w("AdBlockUpdateWorker failed", e)
            if (runAttemptCount < 2) Result.retry() else Result.failure()
        }
    }

    companion object {
        private const val PERIODIC_WORK_NAME = "AdBlockFilterAutoUpdate"
        private const val IMMEDIATE_WORK_NAME = "AdBlockFilterImmediateUpdate"

        fun schedulePeriodic(context: Context, intervalHours: Long = 24L) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val request = PeriodicWorkRequestBuilder<AdBlockUpdateWorker>(intervalHours, TimeUnit.HOURS)
                .setConstraints(constraints)
                .build()
            WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
                PERIODIC_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request,
            )
        }

        fun cancelPeriodic(context: Context) {
            WorkManager.getInstance(context.applicationContext).cancelUniqueWork(PERIODIC_WORK_NAME)
        }

        fun enqueueNow(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val request = OneTimeWorkRequestBuilder<AdBlockUpdateWorker>()
                .setConstraints(constraints)
                .build()
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                IMMEDIATE_WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                request,
            )
        }
    }
}

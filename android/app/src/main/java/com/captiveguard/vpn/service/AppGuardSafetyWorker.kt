package com.captiveguard.vpn.service

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.captiveguard.vpn.CaptiveGuardApp
import com.captiveguard.vpn.data.EventCategory
import java.util.concurrent.TimeUnit

class AppGuardSafetyWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? CaptiveGuardApp ?: return Result.success()
        app.eventLogStore.add(EventCategory.APP_GUARD, "WorkManager safety-net check triggered")

        if (!CaptiveGuardMonitorService.isRunningInProcess) {
            runCatching {
                CaptiveGuardMonitorService.start(
                    applicationContext,
                    CaptiveGuardMonitorService.ACTION_WORK_WAKEUP
                )
            }
        }

        if (app.settingsRepository.settings.value.adultAppGuardEnabled) {
            runCatching {
                app.appGuardCoordinator.scanAllInstalledApps(forceRefresh = false)
            }
        }

        return Result.success()
    }
}

object AppGuardWorkScheduler {
    const val PERIODIC_WORK_NAME = "captiveguard_appguard_periodic_scan"
    const val EXPEDITED_WORK_NAME = "captiveguard_appguard_expedited_check"

    fun ensurePeriodicScheduled(context: Context) {
        runCatching {
            val request = PeriodicWorkRequestBuilder<AppGuardSafetyWorker>(15, TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
                PERIODIC_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }
    }

    fun enqueueExpeditedCheck(context: Context, reason: String) {
        runCatching {
            val request = OneTimeWorkRequestBuilder<AppGuardSafetyWorker>()
                .setInputData(workDataOf("reason" to reason))
                .build()
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                EXPEDITED_WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                request
            )
        }
    }
}

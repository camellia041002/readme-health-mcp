/* Copyright (C) 2026 Gadgetbridge contributors. Licensed under AGPL-3.0-or-later. */
package io.github.readmehealthmcp.alarm

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

class RemoteAlarmRecoveryWorker(context: Context, parameters: WorkerParameters) : Worker(context, parameters) {
    override fun doWork(): Result = if (RemoteAlarmService.requestStart(applicationContext)) {
        Result.success()
    } else {
        Result.retry()
    }

    companion object {
        private const val WORK_NAME = "PhoneAlarmReceiverRecovery"

        fun schedule(context: Context) {
            val work = PeriodicWorkRequestBuilder<RemoteAlarmRecoveryWorker>(15, TimeUnit.MINUTES)
                .setInitialDelay(15, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, work)
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
        }
    }
}

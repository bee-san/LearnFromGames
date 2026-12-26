// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.michi

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.beesan.lfg.App
import java.util.concurrent.TimeUnit

/**
 * Sends Michi what is new ([MichiSync]) when Android finds the moment: with a network, and not on a low battery. Once
 * reading has ended, and twice a day for what came otherwise, such as a card AnkiDroid took later. With no answer it
 * tries again after 10 minutes, then 20, 40, up to 5 hours.
 */
class MichiWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result =
        if ((applicationContext as App).michi.send(asked = false) == MichiSync.Result.LATER) Result.retry() else Result.success()

    companion object {
        private const val DAILY = "michi"
        private const val SOON = "michi-soon"
        private const val PAUSE_MINUTES = 10L

        private val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).setRequiresBatteryNotLow(true).build()

        /** Starts or stops sending by itself. */
        fun schedule(context: Context, on: Boolean) {
            val work = WorkManager.getInstance(context)
            if (!on) {
                work.cancelUniqueWork(DAILY)
                work.cancelUniqueWork(SOON)
                return
            }
            val request = PeriodicWorkRequestBuilder<MichiWorker>(12, TimeUnit.HOURS)
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, PAUSE_MINUTES, TimeUnit.MINUTES)
                .build()
            work.enqueueUniquePeriodicWork(DAILY, ExistingPeriodicWorkPolicy.KEEP, request)
        }

        /** Sends as soon as Android lets it, in place of a try that was waiting. */
        fun soon(context: Context) = once(context, 0)

        /** After the first pause, in place of a try that was waiting: while reading goes on, or when "Send now" had no answer. */
        fun later(context: Context) = once(context, PAUSE_MINUTES)

        private fun once(context: Context, minutes: Long) {
            val request = OneTimeWorkRequestBuilder<MichiWorker>()
                .setConstraints(constraints)
                .setInitialDelay(minutes, TimeUnit.MINUTES)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, PAUSE_MINUTES, TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(SOON, ExistingWorkPolicy.REPLACE, request)
        }
    }
}

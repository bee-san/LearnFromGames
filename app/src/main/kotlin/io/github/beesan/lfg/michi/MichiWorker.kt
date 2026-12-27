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
import androidx.work.workDataOf
import io.github.beesan.lfg.App
import java.util.concurrent.TimeUnit

/**
 * Sends Michi what is new ([MichiSync]) when Android finds the moment: with a network, and not on a low battery. Every
 * half hour while reading goes on, once it has ended ([MichiPace]), and twice a day for what came otherwise, such as a
 * card AnkiDroid took later. With no answer it tries again after 10 minutes, then 20, 40, up to 5 hours.
 */
class MichiWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val meanwhile = inputData.getBoolean(MEANWHILE, false)
        val sent = (applicationContext as App).michi.send(asked = false, meanwhile)
        // The one that goes meanwhile is not tried again: reading on asks for the next, and its end for the last.
        return if (sent == MichiSync.Result.LATER && !meanwhile) Result.retry() else Result.success()
    }

    companion object {
        private const val DAILY = "michi"
        private const val SOON = "michi-soon"
        private const val MEANWHILE = "michi-meanwhile"

        private val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).setRequiresBatteryNotLow(true).build()

        /** Starts or stops sending by itself. */
        fun schedule(context: Context, on: Boolean) {
            val work = WorkManager.getInstance(context)
            if (!on) {
                work.cancelUniqueWork(DAILY)
                work.cancelUniqueWork(SOON)
                work.cancelUniqueWork(MEANWHILE)
                return
            }
            val request = PeriodicWorkRequestBuilder<MichiWorker>(12, TimeUnit.HOURS)
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, MichiPace.AFTER_MS, TimeUnit.MILLISECONDS)
                .build()
            work.enqueueUniquePeriodicWork(DAILY, ExistingPeriodicWorkPolicy.KEEP, request)
        }

        /** Sends as soon as Android lets it, in place of a try that was waiting. */
        fun soon(context: Context) = once(context, 0)

        /** After the first pause, in place of a try that was waiting: while reading goes on, or when "Send now" had no answer. */
        fun later(context: Context) = once(context, MichiPace.AFTER_MS)

        /** While reading goes on, unless that is waiting already. */
        fun meanwhile(context: Context) {
            val request = OneTimeWorkRequestBuilder<MichiWorker>()
                .setConstraints(constraints)
                .setInitialDelay(MichiPace.MEANWHILE_MS, TimeUnit.MILLISECONDS)
                .setInputData(workDataOf(MEANWHILE to true))
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(MEANWHILE, ExistingWorkPolicy.KEEP, request)
        }

        private fun once(context: Context, delayMs: Long) {
            val request = OneTimeWorkRequestBuilder<MichiWorker>()
                .setConstraints(constraints)
                .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, MichiPace.AFTER_MS, TimeUnit.MILLISECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(SOON, ExistingWorkPolicy.REPLACE, request)
        }
    }
}

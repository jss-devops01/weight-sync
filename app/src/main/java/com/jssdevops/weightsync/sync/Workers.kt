package com.jssdevops.weightsync.sync

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.jssdevops.weightsync.WeightSyncApp
import com.jssdevops.weightsync.settings.CheckResult
import java.time.Duration

private const val TAG = "WeightSync"

/** Reads Homey and sends a new weight. Runs only on unmetered networks, which in practice means Wi-Fi. */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val result = (applicationContext as WeightSyncApp).engine.sync()
        // The outcome only. Never log the key or the weight.
        Log.i(TAG, "Sync: ${result ?: "not set up"}")
        val failed = result == CheckResult.WRITE_FAILED || result == CheckResult.BODY_FAT_FAILED
        return if (failed) Result.retry() else Result.success()
    }
}

/** Has no network constraint, so it still warns when the phone never gets back on Wi-Fi. */
class ContactCheckWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        (applicationContext as WeightSyncApp).engine.checkContact()
        return Result.success()
    }
}

object SyncScheduler {
    /** Safe to call on every start: existing work is updated, not duplicated. */
    fun schedule(context: Context) {
        val workManager = WorkManager.getInstance(context)
        workManager.enqueueUniquePeriodicWork(
            "sync",
            ExistingPeriodicWorkPolicy.UPDATE,
            PeriodicWorkRequestBuilder<SyncWorker>(Duration.ofMinutes(15))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).build())
                .build(),
        )
        workManager.enqueueUniquePeriodicWork(
            "contact-check",
            ExistingPeriodicWorkPolicy.UPDATE,
            PeriodicWorkRequestBuilder<ContactCheckWorker>(Duration.ofHours(12)).build(),
        )
    }
}

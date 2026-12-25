package com.photodrivesync.app.sync

import android.content.Context
import android.provider.MediaStore
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.photodrivesync.app.data.SyncSettings
import java.util.concurrent.TimeUnit

object SyncScheduler {

    const val UNIQUE_WATCHER_WORK = "photo_drive_media_watcher"
    const val UNIQUE_PERIODIC_WORK = "photo_drive_periodic_sync"
    const val UNIQUE_MANUAL_WORK = "photo_drive_manual_sync"
    const val UNIQUE_CONTINUATION_WORK = "photo_drive_continuation_sync"

    fun applySettings(context: Context, settings: SyncSettings) {
        if (settings.autoSyncEnabled && settings.isSignedIn) {
            scheduleMediaWatcher(
                context = context,
                wifiOnly = settings.wifiOnly,
                includeVideos = settings.includeVideos
            )
            schedulePeriodicFallback(
                context = context,
                wifiOnly = settings.wifiOnly
            )
        } else {
            cancelAutoSync(context)
        }
    }

    fun scheduleMediaWatcher(
        context: Context,
        wifiOnly: Boolean,
        includeVideos: Boolean
    ) {
        val constraintsBuilder = Constraints.Builder()
            .setRequiredNetworkType(networkTypeFor(wifiOnly))
            .addContentUriTrigger(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true)
            .setTriggerContentUpdateDelay(5, TimeUnit.SECONDS)
            .setTriggerContentMaxDelay(30, TimeUnit.SECONDS)

        if (includeVideos) {
            constraintsBuilder.addContentUriTrigger(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                true
            )
        }

        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(constraintsBuilder.build())
            .setInputData(workDataOf(SyncWorker.KEY_TRIGGER to SyncWorker.TRIGGER_WATCHER))
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()

        WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
            UNIQUE_WATCHER_WORK,
            ExistingWorkPolicy.REPLACE,
            request
        )
    }

    fun schedulePeriodicFallback(context: Context, wifiOnly: Boolean) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(networkTypeFor(wifiOnly))
            .setRequiresBatteryNotLow(true)
            .build()

        val request = PeriodicWorkRequestBuilder<SyncWorker>(1, TimeUnit.HOURS)
            .setInitialDelay(1, TimeUnit.HOURS)
            .setConstraints(constraints)
            .setInputData(workDataOf(SyncWorker.KEY_TRIGGER to SyncWorker.TRIGGER_PERIODIC))
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
            .build()

        WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
            UNIQUE_PERIODIC_WORK,
            ExistingPeriodicWorkPolicy.UPDATE,
            request
        )
    }

    fun enqueueManualSync(context: Context) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(constraints)
            .setInputData(workDataOf(SyncWorker.KEY_TRIGGER to SyncWorker.TRIGGER_MANUAL))
            .build()

        WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
            UNIQUE_MANUAL_WORK,
            ExistingWorkPolicy.KEEP,
            request
        )
    }

    fun enqueueContinuation(context: Context, wifiOnly: Boolean) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(networkTypeFor(wifiOnly))
            .build()

        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(constraints)
            .setInputData(workDataOf(SyncWorker.KEY_TRIGGER to SyncWorker.TRIGGER_CONTINUATION))
            .setInitialDelay(5, TimeUnit.SECONDS)
            .build()

        WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
            UNIQUE_CONTINUATION_WORK,
            ExistingWorkPolicy.REPLACE,
            request
        )
    }

    fun cancelAutoSync(context: Context) {
        val wm = WorkManager.getInstance(context.applicationContext)
        wm.cancelUniqueWork(UNIQUE_WATCHER_WORK)
        wm.cancelUniqueWork(UNIQUE_PERIODIC_WORK)
        wm.cancelUniqueWork(UNIQUE_CONTINUATION_WORK)
    }

    fun cancelActiveSyncs(context: Context) {
        val wm = WorkManager.getInstance(context.applicationContext)
        wm.cancelUniqueWork(UNIQUE_MANUAL_WORK)
        wm.cancelUniqueWork(UNIQUE_CONTINUATION_WORK)
        wm.cancelUniqueWork(UNIQUE_WATCHER_WORK)
        wm.cancelUniqueWork(UNIQUE_PERIODIC_WORK)
    }

    private fun networkTypeFor(wifiOnly: Boolean): NetworkType {
        return if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED
    }
}

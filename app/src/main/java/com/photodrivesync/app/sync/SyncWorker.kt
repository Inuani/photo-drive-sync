package com.photodrivesync.app.sync

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.photodrivesync.app.auth.GoogleDriveAuthManager
import com.photodrivesync.app.data.SyncPreferences
import com.photodrivesync.app.data.SyncSettings
import com.photodrivesync.app.data.UploadedMediaStore
import com.photodrivesync.app.drive.DriveApiClient
import com.photodrivesync.app.drive.DriveUnauthorizedException
import com.photodrivesync.app.media.MediaScanner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class SyncWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    private val preferences = SyncPreferences(appContext)
    private val authManager = GoogleDriveAuthManager(appContext)
    private val driveClient = DriveApiClient()
    private val mediaScanner = MediaScanner(appContext)
    private val uploadedStore = UploadedMediaStore(appContext)

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val settings = preferences.current()
        val trigger = inputData.getString(KEY_TRIGGER) ?: TRIGGER_MANUAL

        try {
            syncMutex.withLock {
                executeSync(settings, trigger)
            }
        } finally {
            // Re-arm the one-shot MediaStore content observer after every watcher trigger.
            val latestSettings = preferences.current()
            if (latestSettings.autoSyncEnabled && latestSettings.isSignedIn && trigger == TRIGGER_WATCHER) {
                SyncScheduler.scheduleMediaWatcher(
                    context = applicationContext,
                    wifiOnly = latestSettings.wifiOnly,
                    includeVideos = latestSettings.includeVideos
                )
            }
        }
    }

    private suspend fun executeSync(settings: SyncSettings, trigger: String): Result {
        if (!settings.isSignedIn) {
            return Result.success()
        }

        if (!hasMediaPermission(applicationContext, settings.includeVideos)) {
            preferences.setLastSyncStatus(
                System.currentTimeMillis(),
                "Permission photos/vidéos manquante"
            )
            return Result.failure()
        }

        var accessToken: String = authManager.getSilentAccessToken(settings.accountEmail)
            ?.takeIf { it.isNotBlank() }
            ?: run {
                preferences.setAuthExpired(true)
                preferences.setLastSyncStatus(
                    System.currentTimeMillis(),
                    "Session Google expirée — reconnecte-toi dans l'appli"
                )
                SyncNotifier.notifyReauthRequired(applicationContext)
                return Result.failure()
            }

        val startedAtMs = System.currentTimeMillis()
        var uploadedThisRun = 0
        var failedThisRun = 0
        var hasMoreRemaining = false

        try {
            // Resolve or verify the root Drive folder (with automatic single 401 token refresh)
            val folderResolution = withTokenRefresh(
                currentToken = accessToken,
                accountEmail = settings.accountEmail
            ) { token ->
                val cachedId = settings.driveFolderId
                if (!cachedId.isNullOrBlank() && driveClient.verifyFolderExists(token, cachedId)) {
                    cachedId
                } else {
                    driveClient.findOrCreateFolder(token, settings.driveFolderName)
                }
            }
            accessToken = folderResolution.token
            val rootFolderId = folderResolution.value
            if (rootFolderId != settings.driveFolderId) {
                preferences.setDriveFolderId(rootFolderId)
            }

            // On fresh install or after index reset, hydrate uploaded keys from Drive to avoid duplicates.
            if (uploadedStore.countUploaded() == 0) {
                val hydrated = withTokenRefresh(accessToken, settings.accountEmail) { token ->
                    driveClient.listUploadedKeysFromDrive(token)
                }
                accessToken = hydrated.token
                uploadedStore.markBatchUploaded(hydrated.value)
            }

            val alreadyUploaded = uploadedStore.getUploadedKeys()
            val minEpochSec = settings.minEpochSeconds()
            val pendingMedia = mediaScanner
                .scanAll(
                    includeVideos = settings.includeVideos,
                    cameraOnly = settings.cameraOnly,
                    minEpochSec = minEpochSec
                )
                .filterNot { it.mediaKey in alreadyUploaded }

            if (pendingMedia.isEmpty()) {
                preferences.setAuthExpired(false)
                SyncNotifier.clearAuthNotification(applicationContext)
                preferences.setLastSyncStatus(
                    System.currentTimeMillis(),
                    "Tout est à jour"
                )
                return Result.success()
            }

            val monthFolderCache = HashMap<String, String>()
            val totalPending = pendingMedia.size

            for ((index, item) in pendingMedia.withIndex()) {
                if (isStopped) {
                    break
                }

                // Stay safely below WorkManager's 10-minute execution cap and continue cleanly.
                if (System.currentTimeMillis() - startedAtMs >= MAX_RUN_DURATION_MS) {
                    hasMoreRemaining = true
                    break
                }

                setProgress(
                    workDataOf(
                        KEY_CURRENT_FILE to item.displayName,
                        KEY_DONE_COUNT to index,
                        KEY_TOTAL_COUNT to totalPending
                    )
                )

                try {
                    val targetFolderId = if (settings.organizeByMonth) {
                        val ym = item.yearMonthFolder()
                        monthFolderCache[ym] ?: run {
                            val resolved = withTokenRefresh(accessToken, settings.accountEmail) { token ->
                                driveClient.findOrCreateFolder(token, ym, parentId = rootFolderId)
                            }
                            accessToken = resolved.token
                            monthFolderCache[ym] = resolved.value
                            resolved.value
                        }
                    } else {
                        rootFolderId
                    }

                    val uploadOutcome = withTokenRefresh(accessToken, settings.accountEmail) { token ->
                        driveClient.uploadFileResumable(
                            accessToken = token,
                            folderId = targetFolderId,
                            item = item,
                            contentResolver = applicationContext.contentResolver
                        )
                    }
                    accessToken = uploadOutcome.token

                    uploadedStore.markUploaded(
                        mediaKey = item.mediaKey,
                        driveFileId = uploadOutcome.value,
                        displayName = item.displayName,
                        sizeBytes = item.sizeBytes,
                        dateModified = item.dateModifiedSec
                    )
                    uploadedThisRun++
                } catch (e: DriveUnauthorizedException) {
                    preferences.setAuthExpired(true)
                    preferences.setLastSyncStatus(
                        System.currentTimeMillis(),
                        "Autorisation Google expirée — ouvre l'appli pour te reconnecter"
                    )
                    SyncNotifier.notifyReauthRequired(applicationContext)
                    return Result.failure()
                } catch (_: Exception) {
                    failedThisRun++
                }
            }

            preferences.setAuthExpired(false)
            SyncNotifier.clearAuthNotification(applicationContext)

            val summary = buildString {
                if (uploadedThisRun > 0) {
                    append("$uploadedThisRun fichier(s) envoyé(s)")
                } else {
                    append("Aucun nouveau fichier envoyé")
                }
                if (hasMoreRemaining) {
                    append(" — suite en cours")
                }
                if (failedThisRun > 0) {
                    append(" ($failedThisRun erreur(s))")
                }
            }
            preferences.setLastSyncStatus(System.currentTimeMillis(), summary)

            if (hasMoreRemaining) {
                SyncScheduler.enqueueContinuation(
                    context = applicationContext,
                    wifiOnly = if (trigger == TRIGGER_MANUAL) false else settings.wifiOnly
                )
            }

            return if (failedThisRun > 0 && uploadedThisRun == 0) {
                Result.retry()
            } else {
                Result.success()
            }
        } catch (e: DriveUnauthorizedException) {
            preferences.setAuthExpired(true)
            preferences.setLastSyncStatus(
                System.currentTimeMillis(),
                "Autorisation Google expirée — reconnecte-toi"
            )
            SyncNotifier.notifyReauthRequired(applicationContext)
            return Result.failure()
        } catch (e: Exception) {
            preferences.setLastSyncStatus(
                System.currentTimeMillis(),
                "Erreur réseau : ${e.localizedMessage ?: "nouvel essai prévu"}"
            )
            return Result.retry()
        }
    }

    private data class TokenizedResult<T>(val token: String, val value: T)

    private suspend fun <T> withTokenRefresh(
        currentToken: String,
        accountEmail: String?,
        block: (String) -> T
    ): TokenizedResult<T> {
        return try {
            TokenizedResult(currentToken, block(currentToken))
        } catch (e: DriveUnauthorizedException) {
            val refreshed = authManager.getSilentAccessToken(
                accountEmail = accountEmail,
                expiredTokenToClear = currentToken
            ) ?: throw e
            TokenizedResult(refreshed, block(refreshed))
        }
    }

    companion object {
        const val KEY_TRIGGER = "trigger"
        const val KEY_CURRENT_FILE = "current_file"
        const val KEY_DONE_COUNT = "done_count"
        const val KEY_TOTAL_COUNT = "total_count"

        const val TRIGGER_WATCHER = "watcher"
        const val TRIGGER_PERIODIC = "periodic"
        const val TRIGGER_MANUAL = "manual"
        const val TRIGGER_CONTINUATION = "continuation"

        private const val MAX_RUN_DURATION_MS = 7L * 60L * 1000L
        private val syncMutex = Mutex()

        fun hasMediaPermission(context: Context, includeVideos: Boolean): Boolean {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val imagesOk = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.READ_MEDIA_IMAGES
                ) == PackageManager.PERMISSION_GRANTED
                val videosOk = !includeVideos || ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.READ_MEDIA_VIDEO
                ) == PackageManager.PERMISSION_GRANTED
                imagesOk && videosOk
            } else {
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.READ_EXTERNAL_STORAGE
                ) == PackageManager.PERMISSION_GRANTED
            }
        }
    }
}

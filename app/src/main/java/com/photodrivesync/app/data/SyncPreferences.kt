package com.photodrivesync.app.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "sync_settings")

class SyncPreferences(private val context: Context) {

    private object Keys {
        val AUTO_SYNC = booleanPreferencesKey("auto_sync_enabled")
        val WIFI_ONLY = booleanPreferencesKey("wifi_only")
        val INCLUDE_VIDEOS = booleanPreferencesKey("include_videos")
        val CAMERA_ONLY = booleanPreferencesKey("camera_only")
        val ORGANIZE_BY_MONTH = booleanPreferencesKey("organize_by_month")
        val SYNC_FROM_DATE_ISO = stringPreferencesKey("sync_from_date_iso")
        val DRIVE_FOLDER_NAME = stringPreferencesKey("drive_folder_name")
        val DRIVE_FOLDER_ID = stringPreferencesKey("drive_folder_id")
        val ACCOUNT_EMAIL = stringPreferencesKey("account_email")
        val ACCOUNT_DISPLAY_NAME = stringPreferencesKey("account_display_name")
        val LAST_SYNC_TS = longPreferencesKey("last_sync_timestamp_ms")
        val LAST_SYNC_MSG = stringPreferencesKey("last_sync_message")
        val AUTH_EXPIRED = booleanPreferencesKey("auth_expired")
        val GITHUB_REPO = stringPreferencesKey("github_repo")
    }

    val settingsFlow: Flow<SyncSettings> = context.dataStore.data.map { prefs ->
        SyncSettings(
            autoSyncEnabled = prefs[Keys.AUTO_SYNC] ?: false,
            wifiOnly = prefs[Keys.WIFI_ONLY] ?: true,
            includeVideos = prefs[Keys.INCLUDE_VIDEOS] ?: true,
            cameraOnly = prefs[Keys.CAMERA_ONLY] ?: false,
            organizeByMonth = prefs[Keys.ORGANIZE_BY_MONTH] ?: false,
            syncFromDateIso = prefs[Keys.SYNC_FROM_DATE_ISO] ?: SyncSettings.DEFAULT_SYNC_FROM_DATE_ISO,
            driveFolderName = prefs[Keys.DRIVE_FOLDER_NAME] ?: "Phone Backup",
            driveFolderId = prefs[Keys.DRIVE_FOLDER_ID],
            accountEmail = prefs[Keys.ACCOUNT_EMAIL],
            accountDisplayName = prefs[Keys.ACCOUNT_DISPLAY_NAME],
            lastSyncTimestampMs = prefs[Keys.LAST_SYNC_TS] ?: 0L,
            lastSyncMessage = prefs[Keys.LAST_SYNC_MSG] ?: "Aucune synchronisation pour l'instant",
            authExpired = prefs[Keys.AUTH_EXPIRED] ?: false,
            githubRepo = prefs[Keys.GITHUB_REPO] ?: "Inuani/photo-drive-sync"
        )
    }

    suspend fun current(): SyncSettings = settingsFlow.first()

    suspend fun setAutoSyncEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_SYNC] = enabled }
    }

    suspend fun setWifiOnly(wifiOnly: Boolean) {
        context.dataStore.edit { it[Keys.WIFI_ONLY] = wifiOnly }
    }

    suspend fun setIncludeVideos(includeVideos: Boolean) {
        context.dataStore.edit { it[Keys.INCLUDE_VIDEOS] = includeVideos }
    }

    suspend fun setCameraOnly(cameraOnly: Boolean) {
        context.dataStore.edit { it[Keys.CAMERA_ONLY] = cameraOnly }
    }

    suspend fun setOrganizeByMonth(organizeByMonth: Boolean) {
        context.dataStore.edit { it[Keys.ORGANIZE_BY_MONTH] = organizeByMonth }
    }

    suspend fun setSyncFromDateIso(isoDate: String) {
        context.dataStore.edit { it[Keys.SYNC_FROM_DATE_ISO] = isoDate.trim() }
    }

    suspend fun setDriveFolderName(folderName: String) {
        val cleaned = folderName.trim().ifBlank { "Phone Backup" }
        context.dataStore.edit { prefs ->
            val previous = prefs[Keys.DRIVE_FOLDER_NAME] ?: "Phone Backup"
            prefs[Keys.DRIVE_FOLDER_NAME] = cleaned
            if (previous != cleaned) {
                prefs.remove(Keys.DRIVE_FOLDER_ID)
            }
        }
    }

    suspend fun setDriveFolderId(folderId: String?) {
        context.dataStore.edit { prefs ->
            if (folderId.isNullOrBlank()) {
                prefs.remove(Keys.DRIVE_FOLDER_ID)
            } else {
                prefs[Keys.DRIVE_FOLDER_ID] = folderId
            }
        }
    }

    suspend fun setAccount(email: String?, displayName: String?) {
        context.dataStore.edit { prefs ->
            if (email.isNullOrBlank()) {
                prefs.remove(Keys.ACCOUNT_EMAIL)
                prefs.remove(Keys.ACCOUNT_DISPLAY_NAME)
                prefs.remove(Keys.DRIVE_FOLDER_ID)
            } else {
                val previousEmail = prefs[Keys.ACCOUNT_EMAIL]
                prefs[Keys.ACCOUNT_EMAIL] = email
                if (!displayName.isNullOrBlank()) {
                    prefs[Keys.ACCOUNT_DISPLAY_NAME] = displayName
                } else {
                    prefs.remove(Keys.ACCOUNT_DISPLAY_NAME)
                }
                if (previousEmail != email) {
                    prefs.remove(Keys.DRIVE_FOLDER_ID)
                }
                prefs[Keys.AUTH_EXPIRED] = false
            }
        }
    }

    suspend fun setAuthExpired(expired: Boolean) {
        context.dataStore.edit { it[Keys.AUTH_EXPIRED] = expired }
    }

    suspend fun setLastSyncStatus(timestampMs: Long, message: String) {
        context.dataStore.edit { prefs ->
            prefs[Keys.LAST_SYNC_TS] = timestampMs
            prefs[Keys.LAST_SYNC_MSG] = message
        }
    }

    suspend fun setGithubRepo(repo: String) {
        context.dataStore.edit { it[Keys.GITHUB_REPO] = repo.trim() }
    }
}

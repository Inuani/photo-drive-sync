package com.photodrivesync.app.data

data class SyncSettings(
    val autoSyncEnabled: Boolean = false,
    val wifiOnly: Boolean = true,
    val includeVideos: Boolean = true,
    val cameraOnly: Boolean = false,
    val organizeByMonth: Boolean = false,
    val driveFolderName: String = "Phone Backup",
    val driveFolderId: String? = null,
    val accountEmail: String? = null,
    val accountDisplayName: String? = null,
    val lastSyncTimestampMs: Long = 0L,
    val lastSyncMessage: String = "Aucune synchronisation pour l'instant",
    val authExpired: Boolean = false,
    val githubRepo: String = "Inuani/photo-drive-sync"
) {
    val isSignedIn: Boolean
        get() = !accountEmail.isNullOrBlank()
}

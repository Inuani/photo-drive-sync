package com.photodrivesync.app.data

import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

data class SyncSettings(
    val autoSyncEnabled: Boolean = false,
    val wifiOnly: Boolean = true,
    val includeVideos: Boolean = true,
    val cameraOnly: Boolean = false,
    val organizeByMonth: Boolean = false,
    val syncFromDateIso: String = DEFAULT_SYNC_FROM_DATE_ISO,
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

    fun minEpochSeconds(zoneId: ZoneId = ZoneId.systemDefault()): Long {
        return parseIsoDateToEpochSeconds(syncFromDateIso, zoneId)
    }

    fun formattedSyncFromDate(): String {
        val parsed = parseIsoDate(syncFromDateIso) ?: return "Toutes les dates"
        return DISPLAY_DATE_FORMATTER.format(parsed)
    }

    companion object {
        const val DEFAULT_SYNC_FROM_DATE_ISO = "2026-12-23"
        private val DISPLAY_DATE_FORMATTER: DateTimeFormatter =
            DateTimeFormatter.ofPattern("dd/MM/yyyy")

        fun parseIsoDate(isoDate: String): LocalDate? {
            if (isoDate.isBlank()) return null
            return runCatching { LocalDate.parse(isoDate.trim()) }.getOrNull()
        }

        fun parseIsoDateToEpochSeconds(
            isoDate: String,
            zoneId: ZoneId = ZoneId.systemDefault()
        ): Long {
            val localDate = parseIsoDate(isoDate) ?: return 0L
            return localDate.atStartOfDay(zoneId).toEpochSecond()
        }
    }
}

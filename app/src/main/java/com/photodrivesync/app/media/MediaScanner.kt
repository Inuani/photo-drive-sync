package com.photodrivesync.app.media

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

enum class MediaKind {
    IMAGE,
    VIDEO
}

data class LocalMediaItem(
    val mediaKey: String,
    val id: Long,
    val kind: MediaKind,
    val contentUri: Uri,
    val displayName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val dateTakenMs: Long,
    val dateAddedSec: Long,
    val dateModifiedSec: Long,
    val relativePath: String
) {
    /**
     * Best-effort capture timestamp in epoch seconds.
     * Prefers EXIF/container DATE_TAKEN so restored old photos aren't treated as new,
     * falling back to DATE_MODIFIED and DATE_ADDED when DATE_TAKEN is absent.
     */
    val effectiveTimestampSec: Long
        get() = when {
            dateTakenMs > 0L -> dateTakenMs / 1000L
            dateModifiedSec > 0L -> dateModifiedSec
            else -> dateAddedSec
        }

    fun yearMonthFolder(): String {
        val epochSec = effectiveTimestampSec.takeIf { it > 0L }
            ?: (System.currentTimeMillis() / 1000L)
        return YEAR_MONTH_FORMATTER.format(Instant.ofEpochSecond(epochSec))
    }

    companion object {
        private val YEAR_MONTH_FORMATTER: DateTimeFormatter =
            DateTimeFormatter.ofPattern("yyyy-MM").withZone(ZoneId.systemDefault())
    }
}

class MediaScanner(private val context: Context) {

    fun scanAll(
        includeVideos: Boolean,
        cameraOnly: Boolean,
        minEpochSec: Long = 0L
    ): List<LocalMediaItem> {
        val items = mutableListOf<LocalMediaItem>()
        items += queryCollection(
            uri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            kind = MediaKind.IMAGE,
            defaultMime = "image/jpeg",
            cameraOnly = cameraOnly,
            minEpochSec = minEpochSec
        )
        if (includeVideos) {
            items += queryCollection(
                uri = MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                kind = MediaKind.VIDEO,
                defaultMime = "video/mp4",
                cameraOnly = cameraOnly,
                minEpochSec = minEpochSec
            )
        }
        // Sync newest media first so freshly captured photos/videos arrive on Drive immediately.
        items.sortByDescending { it.effectiveTimestampSec }
        return items
    }

    private fun queryCollection(
        uri: Uri,
        kind: MediaKind,
        defaultMime: String,
        cameraOnly: Boolean,
        minEpochSec: Long
    ): List<LocalMediaItem> {
        val dateTakenColumn = if (kind == MediaKind.IMAGE) {
            MediaStore.Images.Media.DATE_TAKEN
        } else {
            MediaStore.Video.Media.DATE_TAKEN
        }

        val projection = mutableListOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.SIZE,
            dateTakenColumn,
            MediaStore.MediaColumns.DATE_ADDED,
            MediaStore.MediaColumns.DATE_MODIFIED,
            MediaStore.MediaColumns.BUCKET_DISPLAY_NAME
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            projection += MediaStore.MediaColumns.RELATIVE_PATH
        }

        val selectionParts = mutableListOf("${MediaStore.MediaColumns.SIZE} > 0")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            selectionParts += "${MediaStore.MediaColumns.IS_PENDING} = 0"
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            selectionParts += "${MediaStore.MediaColumns.IS_TRASHED} = 0"
        }
        val selection = selectionParts.joinToString(" AND ")

        val results = mutableListOf<LocalMediaItem>()
        val keyPrefix = if (kind == MediaKind.IMAGE) "image" else "video"

        context.contentResolver.query(
            uri,
            projection.toTypedArray(),
            selection,
            null,
            "${MediaStore.MediaColumns.DATE_ADDED} DESC"
        )?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
            val nameCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
            val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)
            val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
            val takenCol = cursor.getColumnIndex(dateTakenColumn)
            val addedCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)
            val modifiedCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_MODIFIED)
            val bucketCol = cursor.getColumnIndex(MediaStore.MediaColumns.BUCKET_DISPLAY_NAME)
            val relPathCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                cursor.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
            } else {
                -1
            }

            while (cursor.moveToNext()) {
                val id = cursor.getLong(idCol)
                val displayName = cursor.getString(nameCol) ?: "$keyPrefix-$id"
                val mimeType = cursor.getString(mimeCol)?.takeIf { it.isNotBlank() } ?: defaultMime
                val sizeBytes = cursor.getLong(sizeCol)
                val dateTakenMs = if (takenCol >= 0 && !cursor.isNull(takenCol)) {
                    cursor.getLong(takenCol)
                } else {
                    0L
                }
                val dateAdded = cursor.getLong(addedCol)
                val dateModified = cursor.getLong(modifiedCol)
                val bucket = if (bucketCol >= 0) cursor.getString(bucketCol) ?: "" else ""
                val relativePath = if (relPathCol >= 0) cursor.getString(relPathCol) ?: "" else ""

                if (cameraOnly && !isCameraPath(relativePath, bucket)) {
                    continue
                }

                val item = LocalMediaItem(
                    mediaKey = "$keyPrefix:$id",
                    id = id,
                    kind = kind,
                    contentUri = ContentUris.withAppendedId(uri, id),
                    displayName = displayName,
                    mimeType = mimeType,
                    sizeBytes = sizeBytes,
                    dateTakenMs = dateTakenMs,
                    dateAddedSec = dateAdded,
                    dateModifiedSec = dateModified,
                    relativePath = relativePath
                )

                if (minEpochSec > 0L && item.effectiveTimestampSec < minEpochSec) {
                    continue
                }

                results += item
            }
        }
        return results
    }

    private fun isCameraPath(relativePath: String, bucketName: String): Boolean {
        val normalizedPath = relativePath.lowercase()
        val normalizedBucket = bucketName.lowercase()
        return normalizedPath.startsWith("dcim/camera") ||
            (normalizedPath.startsWith("dcim/") && normalizedBucket == "camera") ||
            normalizedBucket == "camera"
    }
}

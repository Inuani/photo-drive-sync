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
    val dateAddedSec: Long,
    val dateModifiedSec: Long,
    val relativePath: String
) {
    fun yearMonthFolder(): String {
        val epochSec = when {
            dateModifiedSec > 0L -> dateModifiedSec
            dateAddedSec > 0L -> dateAddedSec
            else -> System.currentTimeMillis() / 1000L
        }
        return YEAR_MONTH_FORMATTER.format(Instant.ofEpochSecond(epochSec))
    }

    companion object {
        private val YEAR_MONTH_FORMATTER: DateTimeFormatter =
            DateTimeFormatter.ofPattern("yyyy-MM").withZone(ZoneId.systemDefault())
    }
}

class MediaScanner(private val context: Context) {

    fun scanAll(includeVideos: Boolean, cameraOnly: Boolean): List<LocalMediaItem> {
        val items = mutableListOf<LocalMediaItem>()
        items += queryCollection(
            uri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            kind = MediaKind.IMAGE,
            defaultMime = "image/jpeg",
            cameraOnly = cameraOnly
        )
        if (includeVideos) {
            items += queryCollection(
                uri = MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                kind = MediaKind.VIDEO,
                defaultMime = "video/mp4",
                cameraOnly = cameraOnly
            )
        }
        // Sync newest media first so freshly captured photos/videos arrive on Drive immediately.
        items.sortByDescending { it.dateAddedSec }
        return items
    }

    private fun queryCollection(
        uri: Uri,
        kind: MediaKind,
        defaultMime: String,
        cameraOnly: Boolean
    ): List<LocalMediaItem> {
        val projection = mutableListOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.SIZE,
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
                val dateAdded = cursor.getLong(addedCol)
                val dateModified = cursor.getLong(modifiedCol)
                val bucket = if (bucketCol >= 0) cursor.getString(bucketCol) ?: "" else ""
                val relativePath = if (relPathCol >= 0) cursor.getString(relPathCol) ?: "" else ""

                if (cameraOnly && !isCameraPath(relativePath, bucket)) {
                    continue
                }

                results += LocalMediaItem(
                    mediaKey = "$keyPrefix:$id",
                    id = id,
                    kind = kind,
                    contentUri = ContentUris.withAppendedId(uri, id),
                    displayName = displayName,
                    mimeType = mimeType,
                    sizeBytes = sizeBytes,
                    dateAddedSec = dateAdded,
                    dateModifiedSec = dateModified,
                    relativePath = relativePath
                )
            }
        }
        return results
    }

    private fun isCameraPath(relativePath: String, bucketName: String): Boolean {
        val normalizedPath = relativePath.lowercase()
        val normalizedBucket = bucketName.lowercase()
        return normalizedPath.startsWith("dcim/camera") ||
            normalizedPath.startsWith("dcim/") && normalizedBucket == "camera" ||
            normalizedBucket == "camera"
    }
}

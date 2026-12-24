package com.photodrivesync.app.drive

import android.content.ContentResolver
import com.photodrivesync.app.media.LocalMediaItem
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit

class DriveUnauthorizedException(message: String) : IOException(message)

data class DriveUserInfo(
    val email: String?,
    val displayName: String?
)

class DriveApiClient {

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    fun getUserInfo(accessToken: String): DriveUserInfo {
        val url = "$DRIVE_API_BASE/about".toHttpUrl().newBuilder()
            .addQueryParameter("fields", "user(emailAddress,displayName)")
            .build()

        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $accessToken")
            .get()
            .build()

        client.newCall(request).execute().use { response ->
            val bodyStr = response.body?.string().orEmpty()
            checkAuthAndSuccess(response.code, bodyStr, "getUserInfo")
            val user = JSONObject(bodyStr).optJSONObject("user")
            return DriveUserInfo(
                email = user?.optString("emailAddress")?.takeIf { it.isNotBlank() },
                displayName = user?.optString("displayName")?.takeIf { it.isNotBlank() }
            )
        }
    }

    fun verifyFolderExists(accessToken: String, folderId: String): Boolean {
        val url = "$DRIVE_API_BASE/files/$folderId".toHttpUrl().newBuilder()
            .addQueryParameter("fields", "id,trashed")
            .build()

        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $accessToken")
            .get()
            .build()

        client.newCall(request).execute().use { response ->
            if (response.code == 401) {
                throw DriveUnauthorizedException("Drive token expired during folder verification")
            }
            if (response.code == 404) return false
            if (!response.isSuccessful) return false
            val bodyStr = response.body?.string().orEmpty()
            val json = JSONObject(bodyStr)
            return !json.optBoolean("trashed", false)
        }
    }

    fun findOrCreateFolder(
        accessToken: String,
        folderName: String,
        parentId: String? = null
    ): String {
        val escapedName = folderName.replace("\\", "\\\\").replace("'", "\\'")
        val queryParts = mutableListOf(
            "mimeType = '$FOLDER_MIME_TYPE'",
            "name = '$escapedName'",
            "trashed = false"
        )
        if (!parentId.isNullOrBlank()) {
            queryParts += "'$parentId' in parents"
        } else {
            queryParts += "'root' in parents"
        }

        val searchUrl = "$DRIVE_API_BASE/files".toHttpUrl().newBuilder()
            .addQueryParameter("q", queryParts.joinToString(" and "))
            .addQueryParameter("fields", "files(id,name)")
            .addQueryParameter("pageSize", "1")
            .build()

        val searchReq = Request.Builder()
            .url(searchUrl)
            .header("Authorization", "Bearer $accessToken")
            .get()
            .build()

        client.newCall(searchReq).execute().use { response ->
            val bodyStr = response.body?.string().orEmpty()
            checkAuthAndSuccess(response.code, bodyStr, "searchFolder")
            val files = JSONObject(bodyStr).optJSONArray("files")
            if (files != null && files.length() > 0) {
                val existingId = files.getJSONObject(0).optString("id")
                if (existingId.isNotBlank()) return existingId
            }
        }

        // Folder not found: create it
        val metadata = JSONObject().apply {
            put("name", folderName)
            put("mimeType", FOLDER_MIME_TYPE)
            if (!parentId.isNullOrBlank()) {
                put("parents", JSONArray().put(parentId))
            }
        }

        val createUrl = "$DRIVE_API_BASE/files".toHttpUrl().newBuilder()
            .addQueryParameter("fields", "id")
            .build()

        val createReq = Request.Builder()
            .url(createUrl)
            .header("Authorization", "Bearer $accessToken")
            .post(metadata.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        client.newCall(createReq).execute().use { response ->
            val bodyStr = response.body?.string().orEmpty()
            checkAuthAndSuccess(response.code, bodyStr, "createFolder")
            val createdId = JSONObject(bodyStr).optString("id")
            if (createdId.isBlank()) {
                throw IOException("Google Drive n'a pas renvoyé d'ID pour le dossier '$folderName'.")
            }
            return createdId
        }
    }

    /**
     * Recovers already-uploaded media keys from Drive appProperties (useful after reinstall or cache reset).
     */
    fun listUploadedKeysFromDrive(accessToken: String): Map<String, String> {
        val result = HashMap<String, String>()
        var pageToken: String? = null

        do {
            val urlBuilder = "$DRIVE_API_BASE/files".toHttpUrl().newBuilder()
                .addQueryParameter("q", "trashed = false and mimeType != '$FOLDER_MIME_TYPE'")
                .addQueryParameter("fields", "nextPageToken,files(id,appProperties)")
                .addQueryParameter("pageSize", "1000")
            if (!pageToken.isNullOrBlank()) {
                urlBuilder.addQueryParameter("pageToken", pageToken)
            }

            val req = Request.Builder()
                .url(urlBuilder.build())
                .header("Authorization", "Bearer $accessToken")
                .get()
                .build()

            client.newCall(req).execute().use { response ->
                val bodyStr = response.body?.string().orEmpty()
                checkAuthAndSuccess(response.code, bodyStr, "listUploadedKeys")
                val json = JSONObject(bodyStr)
                val files = json.optJSONArray("files")
                if (files != null) {
                    for (i in 0 until files.length()) {
                        val file = files.getJSONObject(i)
                        val driveId = file.optString("id")
                        val appProps = file.optJSONObject("appProperties")
                        val key = appProps?.optString(APP_PROP_MEDIA_KEY)
                        if (!key.isNullOrBlank() && driveId.isNotBlank()) {
                            result[key] = driveId
                        }
                    }
                }
                pageToken = json.optString("nextPageToken").takeIf { it.isNotBlank() }
            }
        } while (!pageToken.isNullOrBlank())

        return result
    }

    /**
     * Streams photos and large videos using Google Drive v3 resumable uploads in 4 MiB chunks,
     * keeping peak memory usage constant even for multi-gigabyte 4K videos.
     */
    fun uploadFileResumable(
        accessToken: String,
        folderId: String,
        item: LocalMediaItem,
        contentResolver: ContentResolver
    ): String {
        val actualLength = resolveExactLength(contentResolver, item)
        if (actualLength <= 0L) {
            throw IOException("Fichier vide ou illisible: ${item.displayName}")
        }

        val uploadSessionUrl = initiateResumableUpload(
            accessToken = accessToken,
            folderId = folderId,
            item = item,
            totalBytes = actualLength
        )

        val buffer = ByteArray(CHUNK_SIZE_BYTES)
        val mimeMediaType = item.mimeType.toMediaTypeOrNull()

        contentResolver.openInputStream(item.contentUri)?.use { inputStream ->
            var offset = 0L
            while (offset < actualLength) {
                val maxToRead = minOf(CHUNK_SIZE_BYTES.toLong(), actualLength - offset).toInt()
                val bytesRead = readFully(inputStream, buffer, maxToRead)
                if (bytesRead <= 0) {
                    throw IOException("Fin de flux inattendue pour ${item.displayName} à $offset/$actualLength")
                }

                val rangeEnd = offset + bytesRead - 1
                val fileId = uploadChunkWithRetry(
                    uploadUrl = uploadSessionUrl,
                    buffer = buffer,
                    bytesRead = bytesRead,
                    mimeMediaType = mimeMediaType,
                    rangeStart = offset,
                    rangeEnd = rangeEnd,
                    totalBytes = actualLength
                )

                offset += bytesRead
                if (fileId != null) {
                    return fileId
                }
            }
        } ?: throw IOException("Impossible d'ouvrir le fichier: ${item.displayName}")

        throw IOException("Upload terminé sans identifiant Drive pour ${item.displayName}")
    }

    private fun initiateResumableUpload(
        accessToken: String,
        folderId: String,
        item: LocalMediaItem,
        totalBytes: Long
    ): String {
        val metadata = JSONObject().apply {
            put("name", item.displayName)
            put("parents", JSONArray().put(folderId))
            put(
                "appProperties",
                JSONObject().apply {
                    put(APP_PROP_MEDIA_KEY, item.mediaKey)
                    put(APP_PROP_MEDIA_SIZE, totalBytes.toString())
                }
            )
        }

        val initUrl = "$DRIVE_UPLOAD_BASE/files".toHttpUrl().newBuilder()
            .addQueryParameter("uploadType", "resumable")
            .addQueryParameter("fields", "id")
            .build()

        val initReq = Request.Builder()
            .url(initUrl)
            .header("Authorization", "Bearer $accessToken")
            .header("X-Upload-Content-Type", item.mimeType)
            .header("X-Upload-Content-Length", totalBytes.toString())
            .post(metadata.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        client.newCall(initReq).execute().use { response ->
            val bodyStr = response.body?.string().orEmpty()
            checkAuthAndSuccess(response.code, bodyStr, "initiateResumableUpload")
            return response.header("Location")
                ?: throw IOException("Header Location manquant lors de l'initialisation de l'upload.")
        }
    }

    private fun uploadChunkWithRetry(
        uploadUrl: String,
        buffer: ByteArray,
        bytesRead: Int,
        mimeMediaType: okhttp3.MediaType?,
        rangeStart: Long,
        rangeEnd: Long,
        totalBytes: Long
    ): String? {
        var attempt = 0
        var lastError: IOException? = null

        while (attempt < MAX_CHUNK_RETRIES) {
            val request = Request.Builder()
                .url(uploadUrl)
                .header("Content-Range", "bytes $rangeStart-$rangeEnd/$totalBytes")
                .put(buffer.toRequestBody(mimeMediaType, 0, bytesRead))
                .build()

            try {
                client.newCall(request).execute().use { response ->
                    val code = response.code
                    val bodyStr = response.body?.string().orEmpty()

                    when {
                        code == 200 || code == 201 -> {
                            val id = JSONObject(bodyStr).optString("id")
                            if (id.isBlank()) {
                                throw IOException("Réponse Drive 200 sans ID fichier.")
                            }
                            return id
                        }
                        code == 308 -> {
                            return null
                        }
                        code == 401 -> {
                            throw DriveUnauthorizedException("Drive token expired during chunk upload")
                        }
                        code == 429 || code in 500..599 -> {
                            lastError = IOException("Erreur temporaire Drive HTTP $code: ${bodyStr.take(200)}")
                        }
                        else -> {
                            throw IOException("Échec upload Drive HTTP $code: ${bodyStr.take(300)}")
                        }
                    }
                }
            } catch (e: DriveUnauthorizedException) {
                throw e
            } catch (e: IOException) {
                lastError = e
            }

            attempt++
            if (attempt < MAX_CHUNK_RETRIES) {
                Thread.sleep(1500L * attempt)
            }
        }

        throw lastError ?: IOException("Échec de l'envoi du bloc $rangeStart-$rangeEnd")
    }

    private fun resolveExactLength(contentResolver: ContentResolver, item: LocalMediaItem): Long {
        val afdLength = runCatching {
            contentResolver.openAssetFileDescriptor(item.contentUri, "r")?.use { it.length }
        }.getOrNull() ?: -1L
        return if (afdLength > 0L) afdLength else item.sizeBytes
    }

    private fun readFully(input: InputStream, buffer: ByteArray, length: Int): Int {
        var totalRead = 0
        while (totalRead < length) {
            val read = input.read(buffer, totalRead, length - totalRead)
            if (read == -1) break
            totalRead += read
        }
        return totalRead
    }

    private fun checkAuthAndSuccess(code: Int, body: String, operation: String) {
        if (code == 401) {
            throw DriveUnauthorizedException("Drive HTTP 401 during $operation")
        }
        if (code !in 200..299) {
            throw IOException("Erreur Google Drive ($operation, HTTP $code): ${body.take(240)}")
        }
    }

    companion object {
        private const val DRIVE_API_BASE = "https://www.googleapis.com/drive/v3"
        private const val DRIVE_UPLOAD_BASE = "https://www.googleapis.com/upload/drive/v3"
        private const val FOLDER_MIME_TYPE = "application/vnd.google-apps.folder"
        private const val APP_PROP_MEDIA_KEY = "pdsKey"
        private const val APP_PROP_MEDIA_SIZE = "pdsSize"

        // 4 MiB = 16 * 256 KiB (strict multiple of Google's 256 KiB resumable upload chunk size)
        private const val CHUNK_SIZE_BYTES = 4 * 1024 * 1024
        private const val MAX_CHUNK_RETRIES = 3

        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}

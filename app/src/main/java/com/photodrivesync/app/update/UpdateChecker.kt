package com.photodrivesync.app.update

import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class ReleaseInfo(
    val tagName: String,
    val htmlUrl: String,
    val apkDownloadUrl: String?
)

class UpdateChecker {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    fun fetchLatestRelease(repoSlug: String): ReleaseInfo? {
        val cleaned = repoSlug.trim()
            .removePrefix("https://github.com/")
            .removePrefix("http://github.com/")
            .trim('/')
        if (!cleaned.contains("/")) return null

        val request = Request.Builder()
            .url("https://api.github.com/repos/$cleaned/releases/latest")
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "PhotoDriveSync-Android")
            .get()
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val body = response.body?.string().orEmpty()
            val json = JSONObject(body)
            val tag = json.optString("tag_name").takeIf { it.isNotBlank() } ?: return null
            val htmlUrl = json.optString("html_url").takeIf { it.isNotBlank() } ?: return null

            var apkUrl: String? = null
            val assets = json.optJSONArray("assets")
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val asset = assets.getJSONObject(i)
                    val name = asset.optString("name")
                    if (name.endsWith(".apk", ignoreCase = true)) {
                        apkUrl = asset.optString("browser_download_url").takeIf { it.isNotBlank() }
                        break
                    }
                }
            }

            return ReleaseInfo(
                tagName = tag,
                htmlUrl = htmlUrl,
                apkDownloadUrl = apkUrl
            )
        }
    }

    fun isNewerVersion(latestTag: String, currentVersion: String): Boolean {
        val latestParts = parseVersion(latestTag)
        val currentParts = parseVersion(currentVersion)
        val maxLen = maxOf(latestParts.size, currentParts.size)
        for (i in 0 until maxLen) {
            val l = latestParts.getOrElse(i) { 0 }
            val c = currentParts.getOrElse(i) { 0 }
            if (l != c) return l > c
        }
        return false
    }

    private fun parseVersion(raw: String): List<Int> {
        return raw.trim()
            .removePrefix("v")
            .removePrefix("V")
            .split(".", "-", "_")
            .mapNotNull { it.toIntOrNull() }
    }
}

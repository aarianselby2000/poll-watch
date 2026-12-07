package com.pollwatch

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * "Check for update", the same way Tracker Widgets does it: each new version is published by Claude as a GitHub
 * release of the public repo aarianselby2000/poll-watch, tagged b<versionCode> (b7, b8, ...) with PollWatch.apk attached.
 * This asks GitHub for the latest release, downloads it when its build number is higher than the installed one,
 * and opens Android's installer. Every build is signed with the same debug key, so it installs over the old one.
 */
object Updater {
    const val REPO = "aarianselby2000/poll-watch"

    fun installed(a: Activity): Pair<String, Long> = try {
        val p = a.packageManager.getPackageInfo(a.packageName, 0)
        (p.versionName ?: "?") to p.longVersionCode
    } catch (e: Exception) { "?" to 0L }

    /** Checks and downloads; returns what to show. Calls [ready] on the main thread with the APK when there is one. */
    suspend fun check(a: Activity, ready: (File) -> Unit): String {
        val (name, have) = installed(a)
        val r = withContext(Dispatchers.IO) {
            try {
                val rel = JSONObject(get("https://api.github.com/repos/$REPO/releases/latest"))
                val latest = rel.optString("tag_name").filter { it.isDigit() }.toLongOrNull() ?: 0L
                val title = rel.optString("name").ifBlank { "build $latest" }
                val notes = rel.optString("body").trim()
                val assets = rel.optJSONArray("assets")
                var url: String? = null
                for (i in 0 until (assets?.length() ?: 0)) {
                    val o = assets!!.getJSONObject(i)
                    if (o.optString("name").endsWith(".apk")) { url = o.optString("browser_download_url"); break }
                }
                if (latest <= have || url == null) return@withContext "You have the latest version ($name, build $have)." to null
                val dir = File(a.cacheDir, "updates").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
                val apk = File(dir, "PollWatch-$latest.apk")
                download(url, apk)
                ("$title downloaded" + (if (notes.isEmpty()) "." else ":\n$notes") + "\n\nTap Install on the next screen.") to apk
            } catch (e: java.io.FileNotFoundException) {
                "No versions have been published yet." to null
            } catch (e: Exception) {
                "Couldn't check for an update (${e.message}). Check your connection and try again." to null
            }
        }
        r.second?.let(ready)
        return r.first
    }

    /** Opens Android's installer (or, the first time, the setting that lets this app install its own updates). */
    fun install(a: Activity, apk: File): String? {
        if (!a.packageManager.canRequestPackageInstalls()) {
            a.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + a.packageName)))
            return "First allow \"Install unknown apps\" for Poll Watch, then come back and tap Check for update again."
        }
        val uri = FileProvider.getUriForFile(a, a.packageName + ".files", apk)
        a.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
        return null
    }

    private fun open(url: String): HttpURLConnection = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15000; readTimeout = 30000
        setRequestProperty("Accept", "application/vnd.github+json")
        setRequestProperty("User-Agent", "PollWatch")
    }

    private fun get(url: String): String {
        val c = open(url)
        try { return c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) } } finally { c.disconnect() }
    }

    private fun download(url: String, to: File) {
        val c = open(url)
        try {
            val part = File(to.path + ".part")
            c.inputStream.use { i -> part.outputStream().use { o -> i.copyTo(o) } }
            if (!part.renameTo(to)) throw java.io.IOException("couldn't save the download")
        } finally { c.disconnect() }
    }
}

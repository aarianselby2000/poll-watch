package com.pollwatch

import android.app.Activity
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** 1.8: "Share log": the last 2 watching sessions and the emergency-answer records, zipped, to any app you choose. */
object LogShare {
    fun share(a: Activity): String {
        val root = File(a.getExternalFilesDir(null), "log")
        val sessions = root.listFiles()?.filter { it.isDirectory }?.sortedByDescending { it.name }?.take(2).orEmpty()
        val picks = root.listFiles()?.filter { it.isFile && it.name.startsWith("pick_") }?.sortedByDescending { it.name }?.take(10).orEmpty()
        if (sessions.isEmpty() && picks.isEmpty()) return "No log yet: watch a class first (Keep a log must be on)."
        val dir = File(a.cacheDir, "share").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
        val zip = File(dir, "pollwatch-log.zip")
        ZipOutputStream(zip.outputStream()).use { z ->
            for (s in sessions) s.walkTopDown().filter { it.isFile }.forEach { f ->
                z.putNextEntry(ZipEntry(s.name + "/" + f.relativeTo(s).path)); f.inputStream().use { it.copyTo(z) }; z.closeEntry()
            }
            for (f in picks) { z.putNextEntry(ZipEntry(f.name)); f.inputStream().use { it.copyTo(z) }; z.closeEntry() }
        }
        val uri = FileProvider.getUriForFile(a, a.packageName + ".files", zip)
        a.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("application/zip").putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Share the Poll Watch log"))
        return "Log zipped (${zip.length() / 1024} KB)."
    }
}

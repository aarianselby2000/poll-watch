package com.pollwatch

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * A log of one watching session, kept on the phone only (Android/data/com.pollwatch/files/log/<time>/):
 * what was read whenever it changed, state changes, and a picture at each alarm. The last 10 sessions are kept.
 */
class Journal(ctx: Context) {
    private val root = File(ctx.getExternalFilesDir(null), "log")
    val dir = File(root, SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())).apply { mkdirs() }
    private val out = FileWriter(File(dir, "log.jsonl"), true)
    private val t0 = SystemClock.elapsedRealtime()
    private var lastSig = ""

    init {
        root.listFiles()?.filter { it.isDirectory }?.sortedByDescending { it.name }?.drop(10)?.forEach { it.deleteRecursively() }
    }

    private fun ms() = SystemClock.elapsedRealtime() - t0

    @Synchronized
    fun event(type: String, o: JSONObject = JSONObject()) {
        try {
            out.write(o.put("t", ms()).put("type", type).toString() + "\n")
            out.flush()
        } catch (_: Exception) {}
    }

    fun read(r: Read, lines: List<Line>) {
        val sig = r.phase.name + r.note + lines.joinToString("|") { it.text }
        if (sig == lastSig) return
        lastSig = sig
        event("read", JSONObject()
            .put("phase", r.phase.name).put("alarm", r.alarm).put("learned", r.learned)
            .put("onScreen", r.onScreen).put("waiting", r.waiting).put("new", r.newWords).put("note", r.note)
            .put("lines", JSONArray(lines.map { String.format(Locale.US, "%.2f %s", it.top, it.text) })))
    }

    fun frame(bmp: Bitmap, name: String) {
        try { File(dir, "${name}_${ms()}.jpg").outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 70, it) } } catch (_: Exception) {}
    }

    @Synchronized
    fun close() { try { out.close() } catch (_: Exception) {} }
}

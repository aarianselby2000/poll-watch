package com.pollwatch

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.DisplayMetrics
import android.util.Log
import android.view.WindowManager
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Looks at the screen every 1.5 s, reads its text on the phone (ML Kit) and hands it to the Detector.
 * Read-only: it only receives frames of the screen; it never taps, types or opens anything inside other apps.
 */
class Watcher(
    private val ctx: Context,
    private val projection: MediaProjection,
    private val ui: UiState,
    private val post: (() -> Unit) -> Unit,
    private val onPoll: (String) -> Unit,
    private val onEnded: (String) -> Unit,
) {
    private val prefs = Prefs(ctx)
    private val fast = prefs.fast
    private val detector = Detector(prefs.eachQuestion, if (fast) 1 else 2)
    private val journal: Journal? = if (prefs.log) try { Journal(ctx) } catch (_: Exception) { null } else null
    private val thread = HandlerThread("pollwatch-capture").apply { start() }
    private val handler = Handler(thread.looper)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    private val ended = AtomicBoolean(false)
    private var reader: ImageReader? = null
    private var display: VirtualDisplay? = null
    private var size = Triple(0, 0, 0)

    /** Take the next look as the "no poll" screen (from the button's menu). */
    @Volatile var learnNext = false
    @Volatile private var quietUntil = 0L           // not deciding anything while a reload or teaching runs

    /** Don't decide anything for [ms] (the app's home screen during a reload mustn't look like a poll). */
    fun quiet(ms: Long) { quietUntil = SystemClock.elapsedRealtime() + ms; lastLines = null }
    private var lastLines: List<Line>? = null

    fun start() {
        projection.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() = end("Screen capture ended")
        }, handler)
        size = metrics()
        val r = newReader(size)
        reader = r
        display = projection.createVirtualDisplay(
            "PollWatch", size.first, size.second, size.third,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, r.surface, null, handler,
        )
        journal?.event("session", JSONObject()
            .put("version", try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName } catch (_: Exception) { "?" })
            .put("w", size.first).put("h", size.second).put("eachQuestion", prefs.eachQuestion).put("fast", fast).put("refresh", prefs.refresh))
        scope.launch { loop() }
    }

    fun stop(reason: String) = end(reason)

    private fun end(reason: String) {
        if (!ended.compareAndSet(false, true)) return
        scope.cancel()
        try { display?.release() } catch (_: Exception) {}
        try { reader?.close() } catch (_: Exception) {}
        try { projection.stop() } catch (_: Exception) {}
        try { recognizer.close() } catch (_: Exception) {}
        journal?.event("end", JSONObject().put("why", reason))
        journal?.close()
        thread.quitSafely()
        onEnded(reason)
    }

    private suspend fun loop() {
        while (scope.isActive && !ended.get()) {
            val tick = SystemClock.elapsedRealtime()
            try {
                ensureSize()
                val bmp = grab()
                if (tick < quietUntil) {
                    bmp?.recycle()
                    lastLines = null
                } else if (App.inFront) {
                    bmp?.recycle()
                    lastLines = null
                    post { ui.note = "Switch to Poll Everywhere"; ui.onScreen = true }
                } else if (bmp != null) {
                    try { look(bmp) } finally { bmp.recycle() }
                } else {
                    // Android only sends a frame when the screen changes: a still screen is the last one again.
                    lastLines?.let { decide(it, null) }
                }
            } catch (e: Exception) {
                Log.w(TAG, "look failed", e)
            }
            delay(((if (fast) FAST_MS else READ_MS) - (SystemClock.elapsedRealtime() - tick)).coerceAtLeast(50))
        }
    }

    private fun look(bmp: Bitmap) {
        // A copy at most 1080 wide, with the floating button blacked out (its own text mustn't be read).
        val scale = minOf(1f, MAX_W.toFloat() / bmp.width)
        val w = (bmp.width * scale).toInt(); val h = (bmp.height * scale).toInt()
        val img = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        try {
            val c = Canvas(img)
            c.drawBitmap(bmp, Rect(0, 0, bmp.width, bmp.height), Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG))
            ui.buttonRect?.let { r ->
                val pad = 0.01f
                c.drawRect((r.left - pad) * w, (r.top - pad) * h, (r.right + pad) * w, (r.bottom + pad) * h, Paint().apply { color = Color.BLACK })
            }
            val text = Tasks.await(recognizer.process(InputImage.fromBitmap(img, 0)), 5, TimeUnit.SECONDS)
            val lines = text.textBlocks.flatMap { it.lines }
                .map { Line(it.text, (it.boundingBox?.top ?: 0) / h.toFloat()) }
                .sortedBy { it.top }
            lastLines = lines
            decide(lines, img)
        } finally {
            img.recycle()
        }
    }

    /** Note a page reload in the log. */
    fun noteRefresh() = journal?.event("refresh")

    fun note(type: String, o: JSONObject) = journal?.event(type, o)

    @Volatile private var pollPkg: String? = null

    /** Is the Poll Everywhere app in front? Null when the accessibility service is off (then the text decides). */
    private fun frontIsPollEv(): Boolean? {
        val clicks = ClickService.instance ?: return null
        val pkg = pollPkg ?: PollApp.pkg(ctx)?.also { pollPkg = it } ?: return null
        val front = try { clicks.frontPackage() } catch (_: Exception) { null } ?: return null
        return front == pkg
    }

    private fun decide(lines: List<Line>, img: Bitmap?) {
        val learn = learnNext.also { learnNext = false }
        val r = detector.update(lines, learn, frontIsPollEv())
        journal?.read(r, lines)
        if (r.learned && learn && img != null) journal?.frame(img, "learned")
        post {
            ui.phase = r.phase
            ui.onScreen = r.onScreen
            if (r.note.isNotEmpty()) ui.note = r.note
        }
        if (r.alarm) {
            if (img != null) journal?.frame(img, "poll")
            onPoll(r.note)
        }
    }

    // ---------- capture ----------

    @SuppressLint("WrongConstant")
    private fun newReader(s: Triple<Int, Int, Int>) =
        ImageReader.newInstance(s.first, s.second, PixelFormat.RGBA_8888, 2)

    @Suppress("DEPRECATION")
    private fun metrics(): Triple<Int, Int, Int> {
        val wm = ctx.getSystemService(WindowManager::class.java)
        val dpi = ctx.resources.displayMetrics.densityDpi
        return if (Build.VERSION.SDK_INT >= 30) {
            val b = wm.maximumWindowMetrics.bounds
            Triple(b.width(), b.height(), dpi)
        } else {
            val m = DisplayMetrics()
            wm.defaultDisplay.getRealMetrics(m)
            Triple(m.widthPixels, m.heightPixels, dpi)
        }
    }

    /** Follow rotation so frames aren't letterboxed. */
    private fun ensureSize() {
        val now = metrics()
        if (now.first == size.first && now.second == size.second) return
        val old = reader
        val r = newReader(now)
        display?.resize(now.first, now.second, now.third)
        display?.surface = r.surface
        reader = r
        size = now
        old?.close()
    }

    private fun grab(): Bitmap? {
        val img = reader?.acquireLatestImage() ?: return null
        img.use {
            val plane = it.planes[0]
            val rowPixels = plane.rowStride / plane.pixelStride
            val bmp = Bitmap.createBitmap(rowPixels, it.height, Bitmap.Config.ARGB_8888)
            bmp.copyPixelsFromBuffer(plane.buffer)
            if (rowPixels == it.width) return bmp
            val cropped = Bitmap.createBitmap(bmp, 0, 0, it.width, it.height)
            bmp.recycle()
            return cropped
        }
    }

    companion object {
        private const val TAG = "PollWatch"
        private const val READ_MS = 1500L
        private const val FAST_MS = 750L
        private const val MAX_W = 1080
    }
}

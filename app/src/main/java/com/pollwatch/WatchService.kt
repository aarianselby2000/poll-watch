package com.pollwatch

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.graphics.RectF
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.widget.Toast
import androidx.compose.ui.platform.ComposeView
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.IntentCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Hosts the floating button, owns the watching session and rings the alarm. */
class WatchService : LifecycleService(), SavedStateRegistryOwner {
    private val savedState = SavedStateRegistryController.create(this)
    override val savedStateRegistry: SavedStateRegistry get() = savedState.savedStateRegistry

    private val ui = UiState()
    private lateinit var wm: WindowManager
    private lateinit var alarm: Alarm
    private val main = Handler(Looper.getMainLooper())
    private var bubble: ComposeView? = null
    private lateinit var bubbleParams: WindowManager.LayoutParams
    private var watcher: Watcher? = null
    private val autoSilence = Runnable { silence() }
    // 1.7: the screen goes to its lowest brightness after Prefs.dimAfterS of watching with no poll, and comes back
    // when a poll opens, the alarm rings, the menu opens or you tap the button. It's the floating button's window that
    // asks for it (screenBrightness), so the page underneath is still captured and read as before.
    private var dimmed = false
    private var awakeSince = 0L
    private val dimmer = object : Runnable {
        override fun run() {
            val after = Prefs(this@WatchService).dimAfterS * 1000L
            val calm = watcher != null && ui.phase == Phase.ARMED && !ui.alarming && !ui.menuOpen
            if (!calm) wake(resetTimer = false)
            else if (after > 0 && !dimmed && System.currentTimeMillis() - awakeSince >= after) setDim(true)
            if (watcher != null) main.postDelayed(this, 1_000L)
        }
    }
    private val emergency = Runnable { emergencyPick() }
    private val refresher = object : Runnable {
        override fun run() { refresh(); main.postDelayed(this, REFRESH_MS) }
    }

    override fun onCreate() {
        savedState.performAttach()
        savedState.performRestore(null)
        super.onCreate()
        wm = getSystemService(WindowManager::class.java)
        alarm = Alarm(this)
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Poll Watch", NotificationManager.IMPORTANCE_LOW)
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_START -> {
                goForeground(false)
                showBubble()
                if (watcher == null) askConsent() else openPollEv()
            }
            ACTION_CONSENT -> {
                val code = intent.getIntExtra(EXTRA_CODE, 0)
                val data = IntentCompat.getParcelableExtra(intent, EXTRA_DATA, Intent::class.java)
                if (data != null) startWatching(code, data)
                openPollEv()
            }
            ACTION_DENIED -> { ui.status = "Screen capture not allowed"; ui.note = "Screen capture not allowed" }
            ACTION_SILENCE -> silence()
            ACTION_QUIT -> quit()
            else -> { goForeground(false); showBubble() }
        }
        return START_NOT_STICKY
    }

    private fun goForeground(capturing: Boolean, polls: Int = 0) {
        val special = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        val type = if (capturing) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or special else special
        ServiceCompat.startForeground(this, NOTIF_ID, notification(capturing, polls), type)
    }

    private fun notification(capturing: Boolean, polls: Int): Notification {
        val quit = PendingIntent.getService(this, 1, Intent(this, WatchService::class.java).setAction(ACTION_QUIT), PendingIntent.FLAG_IMMUTABLE)
        val hush = PendingIntent.getService(this, 3, Intent(this, WatchService::class.java).setAction(ACTION_SILENCE), PendingIntent.FLAG_IMMUTABLE)
        val open = PendingIntent.getActivity(this, 2, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle(if (capturing) "Poll Watch is watching" else "Poll Watch")
            .setContentText(
                if (!capturing) "Tap the floating button to start."
                else if (polls > 0) "$polls poll alarm${if (polls > 1) "s" else ""} so far. Keep Poll Everywhere on screen."
                else "Keep Poll Everywhere on screen; the screen stays on."
            )
            .setContentIntent(open)
            .addAction(0, "Silence", hush)
            .addAction(0, "Stop", quit)
            .setOngoing(true)
            .build()
    }

    // ---------- the floating button ----------

    private fun showBubble() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Allow \"Display over other apps\" for Poll Watch first", Toast.LENGTH_LONG).show()
            return
        }
        Prefs(this).let { ui.vibrateOnly = !it.sound && it.vibrate }
        if (bubble != null) return
        bubbleParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            val (sw, sh) = screenSize()
            val p = Prefs(this@WatchService)
            x = (p.buttonX * sw).toInt()
            y = (p.buttonY * sh).toInt()
        }
        bubble = compose {
            Bubble(
                ui,
                onTap = ::tap,
                onDrag = { dx, dy -> moveBubble(dx, dy) },
                onLearn = { watcher?.learnNext = true; ui.menuOpen = false; ui.note = "Learning this screen…" },
                onReload = { ui.menuOpen = false; refresh(now = true) },
                onTeach = { ui.menuOpen = false; teachReload() },
                onTest = { ui.menuOpen = false; ring("Test") },
                onTryPick = { ui.menuOpen = false; main.postDelayed({ emergencyPick(manual = true) }, 600) },
                onStop = { ui.menuOpen = false; watcher?.stop("Stopped") },
                onVibrateOnly = {
                    val p = Prefs(this)
                    val quiet = !ui.vibrateOnly
                    p.sound = !quiet; p.vibrate = true
                    ui.vibrateOnly = quiet
                    ui.menuOpen = false
                    Toast.makeText(this, if (quiet) "Vibrate only" else "Alarm + vibrate", Toast.LENGTH_SHORT).show()
                },
                onSettings = { ui.menuOpen = false; startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) },
                onClose = ::quit,
            )
        }.also {
            wm.addView(it, bubbleParams)
            it.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> publishRect() }
        }
        bubble?.post { clamp(save = false) }
    }

    @Suppress("DEPRECATION")
    private fun screenSize(): Pair<Int, Int> = if (Build.VERSION.SDK_INT >= 30) {
        val b = wm.currentWindowMetrics.bounds; b.width() to b.height()
    } else {
        val m = android.util.DisplayMetrics(); wm.defaultDisplay.getRealMetrics(m); m.widthPixels to m.heightPixels
    }

    private fun clamp(save: Boolean) {
        val b = bubble ?: return
        val (sw, sh) = screenSize()
        val bw = b.width.takeIf { it > 0 } ?: 300
        val bh = b.height.takeIf { it > 0 } ?: 120
        bubbleParams.x = bubbleParams.x.coerceIn(0, (sw - bw).coerceAtLeast(0))
        bubbleParams.y = bubbleParams.y.coerceIn(0, (sh - bh).coerceAtLeast(0))
        wm.updateViewLayout(b, bubbleParams)
        publishRect()
        if (save) {
            val p = Prefs(this)
            p.buttonX = bubbleParams.x.toFloat() / sw
            p.buttonY = bubbleParams.y.toFloat() / sh
        }
    }

    /** Where the button (and its menu) is, so the reader leaves its text out. */
    private fun publishRect() {
        val b = bubble ?: return
        if (b.width <= 0) return
        val (sw, sh) = screenSize()
        val x = bubbleParams.x.toFloat(); val y = bubbleParams.y.toFloat()
        ui.buttonRect = RectF(x / sw, y / sh, (x + b.width) / sw, (y + b.height) / sh)
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        val b = bubble ?: return
        val (sw, sh) = screenSize()
        val p = Prefs(this)
        bubbleParams.x = (p.buttonX * sw).toInt()
        bubbleParams.y = (p.buttonY * sh).toInt()
        wm.updateViewLayout(b, bubbleParams)
        b.post { clamp(save = false) }
    }

    private fun compose(content: @androidx.compose.runtime.Composable () -> Unit) = ComposeView(this).apply {
        setViewTreeLifecycleOwner(this@WatchService)
        setViewTreeSavedStateRegistryOwner(this@WatchService)
        setContent(content)
    }

    private fun moveBubble(dx: Float, dy: Float) {
        val b = bubble ?: return
        bubbleParams.x += dx.toInt()
        bubbleParams.y += dy.toInt()
        wm.updateViewLayout(b, bubbleParams)
        clamp(save = true)
    }

    private fun setDim(on: Boolean) {
        if (dimmed == on) return
        dimmed = on
        val b = bubble ?: return
        bubbleParams.screenBrightness = if (on) WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_OFF else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        try { wm.updateViewLayout(b, bubbleParams) } catch (_: Exception) {}
    }

    /** Back to normal brightness; with [resetTimer], the countdown to dimming starts again. */
    private fun wake(resetTimer: Boolean = true) {
        if (resetTimer || dimmed) awakeSince = System.currentTimeMillis()
        setDim(false)
    }

    /** Ringing: silence. Stopped: start. Watching: the menu (Stop is in there, so a stray tap can't end it). */
    private fun tap() {
        if (dimmed) { wake(); return }   // a tap on the dimmed screen's button only brings the brightness back
        wake()
        when {
            ui.alarming -> silence()
            watcher == null -> { ui.menuOpen = false; askConsent() }
            else -> ui.menuOpen = !ui.menuOpen
        }
    }

    // ---------- watching ----------

    private fun askConsent() {
        startActivity(Intent(this, ConsentActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Opens the Poll Everywhere app: on your class's page if the link is saved and the app takes it. Never the website. */
    private fun openPollEv() {
        val link = Prefs(this).link
        val direct = PollApp.classIntent(this, link)
        val app = direct ?: PollApp.launchIntent(this)
        if (app == null) { toast("The Poll Everywhere app isn't installed"); return }
        try { startActivity(app) } catch (_: Exception) { toast("Couldn't open Poll Everywhere"); return }
        if (direct == null) toast(if (link.isBlank()) "Open your class in Poll Everywhere" else "Poll Everywhere didn't take the link: open your class in it")
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    private fun startWatching(code: Int, data: Intent) {
        if (watcher != null) return
        goForeground(true)                              // must come before getMediaProjection on Android 14+
        val projection = getSystemService(MediaProjectionManager::class.java).getMediaProjection(code, data)
        if (projection == null) { ui.note = "Screen capture unavailable"; goForeground(false); return }
        ui.running = true
        ui.polls = 0
        ui.phase = Phase.LOOKING
        ui.note = "Open your Poll Everywhere page"
        bubble?.keepScreenOn = true                     // the screen must stay on to be watched
        val w = Watcher(
            this, projection, ui,
            post = { block -> lifecycleScope.launch(Dispatchers.Main) { block() } },
            onPoll = { why -> main.post { ring(why) } },
            onEnded = { reason ->
                main.post {
                    watcher = null
                    main.removeCallbacks(refresher)
                    main.removeCallbacks(dimmer)
                    wake()
                    ui.running = false
                    ui.note = reason
                    bubble?.keepScreenOn = false
                    silence()
                    if (bubble != null) goForeground(false)
                }
            },
        )
        watcher = w
        w.start()
        wake()
        main.removeCallbacks(dimmer)
        main.post(dimmer)
        main.removeCallbacks(refresher)
        if (Prefs(this).refresh) main.postDelayed(refresher, REFRESH_MS)
    }

    /**
     * Reloads your class page by opening its link in the Poll Everywhere app again, as a fresh start (no taps).
     * Only while armed with Poll Everywhere already in front, so it never pulls you out of another app or reloads
     * over an open poll. [now] (from the menu) skips those checks, except over a ringing alarm.
     */
    private fun refresh(now: Boolean = false) {
        val w = watcher ?: return
        if (ui.alarming || App.inFront) return
        if (!now && (ui.phase != Phase.ARMED || !ui.onScreen)) return
        val clicks = ClickService.instance
        if (clicks?.teaching == true) return
        val steps = Prefs(this).reloadSteps
        // The taught taps first (Home, then your class); else the class link opened in the app.
        if (clicks != null && steps.isNotEmpty()) {
            w.quiet(steps.size * 1500L + 5_000L)
            w.noteRefresh()
            clicks.reload(steps) { ok -> if (!ok && now) toast("Poll Everywhere isn't in front: nothing tapped") }
            return
        }
        val i = PollApp.classIntent(this, Prefs(this).link)
        if (i == null) {
            if (now) toast(if (clicks == null) "Turn on Poll Watch reload taps in Accessibility settings, then teach the taps" else "Teach the reload taps first (menu: Teach reload taps)")
            return
        }
        try { w.quiet(5_000L); startActivity(i); w.noteRefresh() } catch (_: Exception) {}
    }

    /** Records the reload taps: you tap Home, then your class, in Poll Everywhere. */
    private fun teachReload() {
        val clicks = ClickService.instance
        if (clicks == null) {
            toast("Turn on \"Poll Watch reload taps\" in Accessibility settings first")
            try { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
            return
        }
        watcher?.quiet(65_000L)
        ui.note = "Teaching: tap Home, then your class"
        toast("In Poll Everywhere, tap Home, then your class. It saves 5 s after your last tap.")
        clicks.teach { steps ->
            main.post {
                watcher?.quiet(4_000L)
                if (steps.isEmpty()) { toast("No taps in Poll Everywhere were seen: nothing saved"); return@post }
                Prefs(this).reloadSteps = steps
                ui.note = "Reload taps saved"
                toast("Reload taps saved: " + steps.joinToString(" \u2192 ") { it.label() })
            }
        }
    }

    private fun ring(why: String) {
        val p = Prefs(this)
        wake()
        ui.alarming = true
        if (why != "Test") {
            ui.polls += 1
            if (watcher != null) goForeground(true, ui.polls)
        }
        alarm.start(p.sound, p.vibrate)
        main.removeCallbacks(autoSilence)
        main.postDelayed(autoSilence, if (why == "Test") 4_000L else RING_MS)
        main.removeCallbacks(emergency)
        if (why != "Test" && p.autoPick) main.postDelayed(emergency, p.autoPickS * 1000L)
    }

    /** Nobody silenced the alarm in time: put in a random answer so you're counted (change it when you get there). */
    private fun emergencyPick(manual: Boolean = false) {
        // 1.8: it used to also need the detector to still say "poll open" at that moment, and quietly did nothing
        // otherwise. Now the ringing alarm is enough (or the menu's try).
        if (!manual && !ui.alarming) return
        val clicks = ClickService.instance ?: run {
            ui.note = "Emergency answer: the accessibility service is off"
            toast("No emergency answer: turn on \"Poll Watch reload taps\" in Accessibility settings (Android may have turned it off after the update)")
            savePick("service off", "")
            return
        }
        val r = try { clicks.pickRandom() } catch (e: Exception) { ClickService.Pick(false, "", "error: ${e.message}") }
        watcher?.note("emergency pick", org.json.JSONObject().put("ok", r.ok).put("text", r.text).put("why", r.why).put("manual", manual))
        savePick((if (r.ok) "ok: " + r.text else "failed: " + r.why), r.dump)
        ui.note = if (r.ok) "Answered at random: ${r.text.take(40)}" else "No emergency answer: ${r.why}"
        toast(if (r.ok) "Emergency answer: ${r.text.take(60)}. Change it if you want." else "No emergency answer: ${r.why}")
    }

    /** What the pick saw, kept with the logs (Share log in the app sends it). */
    private fun savePick(result: String, dump: String) {
        try {
            val dir = java.io.File(getExternalFilesDir(null), "log").apply { mkdirs() }
            val name = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(java.util.Date())
            java.io.File(dir, "pick_$name.txt").writeText(result + "\n\n" + dump)
        } catch (_: Exception) {}
    }

    private fun silence() {
        main.removeCallbacks(autoSilence)
        main.removeCallbacks(emergency)
        alarm.stop()
        ui.alarming = false
    }

    private fun quit() {
        main.removeCallbacks(refresher)
        main.removeCallbacks(dimmer)
        setDim(false)
        watcher?.stop("Closed")
        watcher = null
        silence()
        bubble?.let { wm.removeView(it) }; bubble = null
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        watcher?.stop("Closed")
        silence()
        bubble?.let { wm.removeView(it) }; bubble = null
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.pollwatch.START"
        const val ACTION_CONSENT = "com.pollwatch.CONSENT"
        const val ACTION_DENIED = "com.pollwatch.DENIED"
        const val ACTION_SILENCE = "com.pollwatch.SILENCE"
        const val ACTION_QUIT = "com.pollwatch.QUIT"
        const val EXTRA_CODE = "code"
        const val EXTRA_DATA = "data"
        private const val CHANNEL = "watch"
        private const val NOTIF_ID = 1
        private const val RING_MS = 60_000L             // the alarm stops by itself after a minute
        private const val REFRESH_MS = 30_000L
    }
}

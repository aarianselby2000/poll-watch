package com.pollwatch

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONArray
import org.json.JSONObject

/** One taught tap: what was tapped (its id, text or description) and where, as fractions of the screen. */
data class Step(val id: String?, val text: String?, val desc: String?, val x: Float, val y: Float) {
    fun label() = text ?: desc ?: id?.substringAfter('/') ?: "a spot"

    fun json(): JSONObject = JSONObject().put("id", id ?: "").put("text", text ?: "").put("desc", desc ?: "")
        .put("x", x.toDouble()).put("y", y.toDouble())

    companion object {
        fun list(s: String): List<Step> = try {
            val a = JSONArray(s)
            (0 until a.length()).map { i ->
                val o = a.getJSONObject(i)
                Step(
                    o.optString("id").ifBlank { null }, o.optString("text").ifBlank { null }, o.optString("desc").ifBlank { null },
                    o.optDouble("x").toFloat(), o.optDouble("y").toFloat(),
                )
            }
        } catch (_: Exception) { emptyList() }

        fun save(steps: List<Step>) = JSONArray(steps.map { it.json() }).toString()
    }
}

/**
 * Taps inside the Poll Everywhere app for the reload: you teach it the taps once (e.g. Home, then your class at the
 * top), and it repeats them. It only ever taps in the Poll Everywhere app, only the taps you taught, and only when
 * Poll Watch asks for a reload (never while a poll is open). It never picks or submits an answer.
 */
class ClickService : AccessibilityService() {
    private val main = Handler(Looper.getMainLooper())
    private var onTaught: ((List<Step>) -> Unit)? = null
    private val taught = mutableListOf<Step>()
    private var pollPkg: String? = null
    private val finishTeach = Runnable { endTeach() }

    override fun onServiceConnected() { instance = this }
    override fun onUnbind(intent: Intent?): Boolean { instance = null; return super.onUnbind(intent) }
    override fun onDestroy() { instance = null; super.onDestroy() }
    override fun onInterrupt() {}

    /** Records the next taps you make in Poll Everywhere (up to 4; it stops 5 s after the last one, or after 60 s). */
    fun teach(done: (List<Step>) -> Unit) {
        pollPkg = PollApp.pkg(this)
        taught.clear()
        onTaught = done
        main.removeCallbacks(finishTeach)
        main.postDelayed(finishTeach, 60_000)
    }

    val teaching get() = onTaught != null

    private fun endTeach() {
        main.removeCallbacks(finishTeach)
        val done = onTaught ?: return
        onTaught = null
        done(taught.toList())
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent) {
        if (onTaught == null || e.eventType != AccessibilityEvent.TYPE_VIEW_CLICKED) return
        val pkg = e.packageName?.toString() ?: return
        if (pkg != pollPkg) return
        val n = e.source ?: return
        val r = Rect(); n.getBoundsInScreen(r)
        val (sw, sh) = screen()
        val text = textOf(n) ?: e.text.firstOrNull { !it.isNullOrBlank() }?.toString()
        taught += Step(n.viewIdResourceName, text?.take(80), n.contentDescription?.toString()?.take(80), r.exactCenterX() / sw, r.exactCenterY() / sh)
        main.removeCallbacks(finishTeach)
        if (taught.size >= 4) endTeach() else main.postDelayed(finishTeach, 5_000)
    }

    /** Repeats the taught taps, 1.5 s apart. Stops (false) if Poll Everywhere isn't the app in front. */
    fun reload(steps: List<Step>, done: (Boolean) -> Unit) {
        val pkg = PollApp.pkg(this)
        var i = 0
        fun next() {
            if (i >= steps.size) { done(true); return }
            val root = rootInActiveWindow
            if (root == null || root.packageName?.toString() != pkg) { done(false); return }
            click(root, steps[i++])
            main.postDelayed({ next() }, STEP_MS)
        }
        next()
    }

    /** The app whose window is active (the one you're using), or null if unknown. */
    fun frontPackage(): String? = rootInActiveWindow?.packageName?.toString()

    /** What the emergency pick did; [dump] is what was on screen (for the log). */
    data class Pick(val ok: Boolean, val text: String, val why: String, val dump: String = "")

    /** The Poll Everywhere app's window: the active one, or (1.8) any app window on screen that belongs to it. */
    private fun pollRoot(pkg: String?): AccessibilityNodeInfo? {
        if (pkg == null) return null
        rootInActiveWindow?.takeIf { it.packageName?.toString() == pkg }?.let { return it }
        return try {
            windows.mapNotNull { it.root }.firstOrNull { it.packageName?.toString() == pkg }
        } catch (_: Exception) { null }
    }

    /** One line per node: [c]lickable, text or description, bounds as % of the screen. */
    private fun dump(all: List<AccessibilityNodeInfo>, sw: Float, sh: Float): String = all.filter { it.isVisibleToUser }.take(400).joinToString("\n") { n ->
        val r = Rect(); n.getBoundsInScreen(r)
        val t = (n.text ?: n.contentDescription)?.toString()?.replace("\n", " ")?.take(60) ?: ""
        String.format(java.util.Locale.US, "%s%s %s [%d,%d %dx%d] %s", if (n.isClickable) "c" else "-", if (n.isEditable) "e" else "",
            n.className?.toString()?.substringAfterLast('.') ?: "?", (r.left * 100 / sw).toInt(), (r.top * 100 / sh).toInt(),
            (r.width() * 100 / sw).toInt(), (r.height() * 100 / sh).toInt(), t)
    }

    /**
     * The emergency answer: taps one answer choice at random on a multiple-choice poll (then Submit, if the poll has
     * one), so you're counted before a short poll closes. You can change it afterwards. Does nothing on a typed
     * (open-ended) question, or if it can't tell which rows are the choices.
     */
    fun pickRandom(): Pick {
        val pkg = PollApp.pkg(this) ?: return Pick(false, "", "the Poll Everywhere app isn't installed")
        val root = pollRoot(pkg) ?: return Pick(false, "", "Poll Everywhere isn't on screen (front: ${rootInActiveWindow?.packageName ?: "unknown"})")
        val (sw, sh) = screen()
        val all = mutableListOf<AccessibilityNodeInfo>()
        fun walk(n: AccessibilityNodeInfo, depth: Int) {
            if (all.size > 3000 || depth > 40) return
            all += n
            for (i in 0 until n.childCount) n.getChild(i)?.let { walk(it, depth + 1) }
        }
        walk(root, 0)
        val dump = dump(all, sw, sh)
        if (all.any { it.isEditable && it.isVisibleToUser }) return Pick(false, "", "typed answer: left to you", dump)
        data class Cand(val n: AccessibilityNodeInfo, val r: Rect, val text: String)
        val cands = all.filter { it.isClickable && it.isVisibleToUser && it.isEnabled }.mapNotNull { n ->
            val r = Rect(); n.getBoundsInScreen(r)
            val t = (textOf(n) ?: n.contentDescription?.toString())?.trim() ?: return@mapNotNull null
            if (t.isEmpty() || t.lowercase() in NOT_CHOICES) return@mapNotNull null
            if (r.top < sh * 0.1f || r.bottom > sh * 0.97f || r.width() < sw * 0.3f) return@mapNotNull null
            Cand(n, r, t)
        }
        // 1.8: if no tappable rows carry the choices, the texts themselves (rows of text lined up the same, not the
        // question): tapped where they are, through their nearest tappable box if there is one.
        fun tappable(n: AccessibilityNodeInfo): AccessibilityNodeInfo { var b: AccessibilityNodeInfo? = n; var k = 0; while (b != null && !b.isClickable && k++ < 6) b = b.parent; return if (b?.isClickable == true) b else n }
        val textCands = all.filter { it.isVisibleToUser && !it.text.isNullOrBlank() }.mapNotNull { n ->
            val r = Rect(); n.getBoundsInScreen(r)
            val t = n.text.toString().trim()
            if (t.lowercase() in NOT_CHOICES || t.length > 120 || t.endsWith("?")) return@mapNotNull null
            if (r.top < sh * 0.1f || r.bottom > sh * 0.97f) return@mapNotNull null
            Cand(tappable(n), r, t)
        }
        // Answer choices: 2 to 12 rows lined up the same (same left edge and width), different texts.
        val unit = sw * 0.02f
        val group = cands.groupBy { (it.r.left / unit).toInt() to (it.r.width() / unit).toInt() }.values
            .map { g -> g.distinctBy { it.text } }
            .filter { it.size in 2..12 }
            .maxByOrNull { it.size }
            ?: textCands.groupBy { (it.r.left / unit).toInt() }.values
                .map { g -> g.distinctBy { it.text } }
                .filter { it.size in 2..12 }
                .maxByOrNull { it.size }
            ?: return Pick(false, "", "no answer choices found (${cands.size} tappable rows, ${textCands.size} texts)", dump)
        val c = group.random()
        if (!c.n.isClickable || !c.n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            val path = Path().apply { moveTo(c.r.exactCenterX(), c.r.exactCenterY()) }
            dispatchGesture(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, 60)).build(), null, null)
        }
        // Some polls need Submit after choosing.
        main.postDelayed({
            val now = pollRoot(pkg) ?: return@postDelayed
            now.findAccessibilityNodeInfosByText("Submit")
                .firstOrNull { textOf(it).equals("Submit", true) && it.isVisibleToUser }
                ?.let { s -> var b: AccessibilityNodeInfo? = s; while (b != null && !b.isClickable) b = b.parent; b?.performAction(AccessibilityNodeInfo.ACTION_CLICK) }
        }, 800)
        return Pick(true, c.text, "picked 1 of ${group.size}", dump)
    }

    private fun click(root: AccessibilityNodeInfo, s: Step) {
        var c = find(root, s)
        while (c != null && !c.isClickable) c = c.parent
        if (c?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) return
        // Not found by what it says: tap where it was when taught.
        val (sw, sh) = screen()
        val path = Path().apply { moveTo(s.x * sw, s.y * sh) }
        dispatchGesture(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, 60)).build(), null, null)
    }

    private fun find(root: AccessibilityNodeInfo, s: Step): AccessibilityNodeInfo? {
        s.text?.let { t ->
            val hits = root.findAccessibilityNodeInfosByText(t).filter { textOf(it).equals(t, true) }
            (hits.firstOrNull { s.id != null && it.viewIdResourceName == s.id } ?: hits.firstOrNull())?.let { return it }
        }
        s.desc?.let { d ->
            root.findAccessibilityNodeInfosByText(d).firstOrNull { it.contentDescription?.toString().equals(d, true) }?.let { return it }
        }
        s.id?.let { id -> root.findAccessibilityNodeInfosByViewId(id).firstOrNull()?.let { return it } }
        return null
    }

    /** A node's own text, or the first text inside it (a tapped row is often a box around its label). */
    private fun textOf(n: AccessibilityNodeInfo, depth: Int = 0): String? {
        n.text?.toString()?.takeIf { it.isNotBlank() }?.let { return it }
        if (depth >= 4) return null
        for (i in 0 until n.childCount) {
            val c = n.getChild(i) ?: continue
            textOf(c, depth + 1)?.let { return it }
        }
        return null
    }

    @Suppress("DEPRECATION")
    private fun screen(): Pair<Float, Float> {
        val wm = getSystemService(WindowManager::class.java)
        return if (android.os.Build.VERSION.SDK_INT >= 30) {
            val b = wm.maximumWindowMetrics.bounds; b.width().toFloat() to b.height().toFloat()
        } else {
            val m = android.util.DisplayMetrics(); wm.defaultDisplay.getRealMetrics(m); m.widthPixels.toFloat() to m.heightPixels.toFloat()
        }
    }

    companion object {
        @Volatile var instance: ClickService? = null

        /** Buttons and links that are never answer choices. */
        private val NOT_CHOICES = setOf(
            "home", "back", "menu", "submit", "skip", "clear", "clear response", "settings", "log in", "sign in",
            "sign up", "join", "profile", "help", "more", "share", "report", "next", "previous", "done", "cancel", "ok",
            "close", "upvote", "downvote", "send",
        )
        private const val STEP_MS = 1500L
    }
}

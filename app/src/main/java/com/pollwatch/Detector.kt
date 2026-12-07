package com.pollwatch

import kotlin.math.max

/** One line of text read off the screen, and how far down the frame its top is (0..1). */
data class Line(val text: String, val top: Float)

enum class Phase { LOOKING, ARMED, POLL }

/** What one look at the screen found. */
data class Read(
    val phase: Phase,
    val alarm: Boolean,        // a poll just opened: sound the alarm
    val learned: Boolean,      // this screen was just taken as the "no poll" screen
    val onScreen: Boolean,     // the Poll Everywhere page looks like it's on screen
    val waiting: Boolean,      // it shows a "waiting for the presenter" message
    val newWords: Int,         // words not on the "no poll" screen
    val note: String,
)

/**
 * Decides from the text on screen whether a poll has opened. No pictures are kept and nothing is sent anywhere.
 *
 * - LOOKING: until the Poll Everywhere page is on screen. The first such screen (or one picked by hand) is taken
 *   as the "no poll" screen, and its header lines (presenter's name, the pollev.com address) become anchors that
 *   say "this is still the Poll Everywhere page".
 * - ARMED: watching. A poll is the "waiting" message going away while new words appear (a question, its options,
 *   Submit / Respond), seen on two looks in a row so one odd frame doesn't ring the alarm (one look in fast mode).
 * - POLL: a poll is open. Back to ARMED when the waiting message returns; a different question (most of the
 *   words new) rings again if that option is on.
 *
 * If another app is in front (no anchors, no Poll Everywhere words), nothing rings.
 */
class Detector(var eachQuestion: Boolean = true, private val confirm: Int = CONFIRM) {
    var phase = Phase.LOOKING; private set
    private var baseline: Set<String> = emptySet()
    private var anchors: List<Set<String>> = emptyList()
    private var pollWords: Set<String> = emptySet()
    private var pending = 0
    private var pendingQ = 0
    private var calm = 0
    private var away = 0

    private var wasOn = false

    /**
     * [front]: whether the Poll Everywhere app is the app in front (from the accessibility service), or null if
     * unknown. When known it decides "on screen": a poll screen often shares no text with the waiting screen.
     */
    fun update(lines: List<Line>, learn: Boolean = false, front: Boolean? = null): Read {
        val body = lines.filter { it.top >= STATUS_BAR }
        val all = body.joinToString(" ") { it.text }.lowercase()
        val ws = words(all)
        val waiting = WAITING.any { it in all }
        val keyword = KEYWORDS.any { Regex("\\b$it\\b").containsMatchIn(all) }
        val brand = "pollev" in all || "poll everywhere" in all
        val anchored = anchors.any { a -> body.any { sim(words(it.text.lowercase()), a) >= 0.6f } }
        // Without the app in front known: the page's own words, or a poll word right after the page was on screen.
        val onScreen = front ?: (brand || waiting || anchored || (wasOn && keyword))
        wasOn = onScreen
        away = if (onScreen) 0 else away + 1

        fun out(alarm: Boolean = false, learned: Boolean = false, fresh: Int = 0, note: String = "") =
            Read(phase, alarm, learned, onScreen, waiting, fresh, note)

        if (learn || (phase == Phase.LOOKING && (brand || waiting))) {
            if (ws.isEmpty()) return out(note = "No text on screen to learn")
            learnBase(body, ws)
            phase = Phase.ARMED
            pending = 0; pendingQ = 0; calm = 0
            return out(learned = true, note = "Watching for a poll")
        }
        if (phase == Phase.LOOKING) return out(note = "Open your Poll Everywhere page")
        if (!onScreen) {
            pending = 0; pendingQ = 0; calm = 0
            return out(note = if (away >= 2) "Poll Everywhere isn't on screen" else "")
        }

        when (phase) {
            Phase.ARMED -> {
                val fresh = ws - baseline
                val frac = fresh.size.toFloat() / max(1, ws.size)
                val pollLike = !waiting && fresh.size >= 2 && (keyword || (fresh.size >= 4 && frac >= 0.3f))
                if (pollLike) {
                    if (++pending >= confirm) {
                        phase = Phase.POLL
                        pollWords = ws
                        pending = 0; pendingQ = 0; calm = 0
                        return out(alarm = true, fresh = fresh.size, note = "Poll open")
                    }
                    return out(fresh = fresh.size, note = "Something changed: checking")
                }
                pending = 0
                // Keep up with small changes to the waiting screen (a clock, a new presenter line).
                if (waiting || fresh.size <= 1) learnBase(body, ws)
                return out(fresh = fresh.size, note = "Watching for a poll")
            }
            Phase.POLL -> {
                val back = waiting || (baseline.isNotEmpty() && (ws - baseline).size <= 1 && sim(ws, baseline) >= 0.8f)
                if (back) {
                    pendingQ = 0
                    if (++calm >= CONFIRM) {
                        phase = Phase.ARMED
                        calm = 0
                        learnBase(body, ws)
                        return out(learned = true, note = "Poll closed: watching")
                    }
                    return out(note = "Poll closing?")
                }
                calm = 0
                if (eachQuestion) {
                    val fresh = ws - pollWords
                    if (fresh.size >= 6 && fresh.size >= ws.size * 0.5f) {
                        if (++pendingQ >= confirm) {
                            pollWords = ws
                            pendingQ = 0
                            return out(alarm = true, fresh = fresh.size, note = "New question")
                        }
                        return out(fresh = fresh.size, note = "Poll open (checking for a new question)")
                    }
                    pendingQ = 0
                }
                pollWords = ws          // small changes: answering, results coming in
                return out(note = "Poll open")
            }
            Phase.LOOKING -> return out(note = "Open your Poll Everywhere page")
        }
    }

    private fun learnBase(body: List<Line>, ws: Set<String>) {
        baseline = ws
        // Header lines near the top: the presenter's name, the pollev.com address. Words long enough to mean something.
        val heads = body.filter { it.top < 0.35f }.map { words(it.text.lowercase()) }
            .filter { it.size >= 2 || (it.size == 1 && it.first().length >= 6) }
            .take(6)
        if (heads.isNotEmpty()) anchors = heads
    }

    companion object {
        private const val STATUS_BAR = 0.035f      // the clock and icons along the top edge change all the time
        private const val CONFIRM = 2              // looks in a row before believing a change (1 in fast mode)

        /** Poll Everywhere's "nothing to answer yet" messages (any of these, lower case). */
        val WAITING = listOf(
            "waiting for", "waiting on", "presentation to begin", "will appear here", "isn't presenting",
            "is not presenting", "not currently presenting", "no active", "hasn't started", "has not started",
            "check back", "stand by",
        )

        /** Words a poll screen has (only counted once the waiting message has gone). */
        val KEYWORDS = listOf(
            "submit", "respond", "response", "responses", "skip", "vote", "upvote", "select", "answer",
            "choose", "send", "clear", "type your", "tap", "click",
        )

        /** Letters-only words of two or more letters: numbers (clock, battery, counts) don't count. */
        fun words(s: String): Set<String> =
            Regex("[a-z][a-z']+").findAll(s.lowercase()).map { it.value.trim('\'') }.filter { it.length >= 2 }.toSet()

        fun sim(a: Set<String>, b: Set<String>): Float {
            if (a.isEmpty() && b.isEmpty()) return 1f
            val inter = a.count { it in b }
            return inter.toFloat() / (a.size + b.size - inter)
        }
    }
}

package com.pollwatch

import android.content.Context
import android.graphics.RectF
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

class Prefs(ctx: Context) {
    private val p = ctx.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** The Poll Everywhere page to open when watching starts, e.g. pollev.com/yourprof (blank: open it yourself). */
    var link: String
        get() = p.getString("link", "") ?: ""
        set(v) = p.edit().putString("link", v.trim()).apply()

    var sound: Boolean
        get() = p.getBoolean("sound", true)
        set(v) = p.edit().putBoolean("sound", v).apply()

    var vibrate: Boolean
        get() = p.getBoolean("vibrate", true)
        set(v) = p.edit().putBoolean("vibrate", v).apply()

    /** Ring again when the presenter moves straight to another question. */
    var eachQuestion: Boolean
        get() = p.getBoolean("each_question", true)
        set(v) = p.edit().putBoolean("each_question", v).apply()

    /** Re-open the saved link every 30 s while no poll is up, in case the page stops updating by itself. */
    var refresh: Boolean
        get() = p.getBoolean("refresh", false)
        set(v) = p.edit().putBoolean("refresh", v).apply()

    /** Look twice as often and ring on the first look that shows a poll (about 1 s instead of 3; more false alarms). */
    var fast: Boolean
        get() = p.getBoolean("fast", false)
        set(v) = p.edit().putBoolean("fast", v).apply()

    /** The taps that reload your class in the Poll Everywhere app (taught from the floating button's menu). */
    var reloadSteps: List<Step>
        get() = Step.list(p.getString("reload_steps", "[]") ?: "[]")
        set(v) = p.edit().putString("reload_steps", Step.save(v)).apply()

    /**
     * The emergency answer: if the alarm hasn't been silenced after [autoPickS] seconds, tap a random choice on a
     * multiple-choice poll (you can change it). Needs the accessibility service. Off unless you turn it on.
     */
    var autoPick: Boolean
        get() = p.getBoolean("auto_pick", false)
        set(v) = p.edit().putBoolean("auto_pick", v).apply()

    var autoPickS: Int
        get() = p.getInt("auto_pick_s", 5).coerceIn(1, 30)
        set(v) = p.edit().putInt("auto_pick_s", v.coerceIn(1, 30)).apply()

    /**
     * 1.7: turn the screen down to its lowest brightness after this many seconds of watching with no poll up
     * (0 = never), and back up when a poll opens. The page keeps being read: only the backlight changes.
     */
    var dimAfterS: Int
        get() = p.getInt("dim_after_s", 30).coerceIn(0, 600)
        set(v) = p.edit().putInt("dim_after_s", v.coerceIn(0, 600)).apply()

    /** Keep a text log of what was read (and a picture at each alarm) on the phone, for tuning. */
    var log: Boolean
        get() = p.getBoolean("log", true)
        set(v) = p.edit().putBoolean("log", v).apply()

    var buttonX: Float
        get() = p.getFloat("button_x", 0.55f)
        set(v) = p.edit().putFloat("button_x", v).apply()

    var buttonY: Float
        get() = p.getFloat("button_y", 0.08f)
        set(v) = p.edit().putFloat("button_y", v).apply()
}

/** Shared between the service, the watcher and the floating button. */
class UiState {
    var running by mutableStateOf(false)
    var vibrateOnly by mutableStateOf(false)      // mirrors the setting, for the button's menu
    var phase by mutableStateOf(Phase.LOOKING)
    var note by mutableStateOf("")
    var onScreen by mutableStateOf(true)
    var alarming by mutableStateOf(false)
    var menuOpen by mutableStateOf(false)
    var polls by mutableIntStateOf(0)
    var status by mutableStateOf("")
    @Volatile var buttonRect: RectF? = null      // the floating button (fractions of the screen): left out of the reading
}

/** Whether Poll Watch's own settings screen is in front (it's not read: it mentions Poll Everywhere itself). */
object App {
    @Volatile var inFront = false
}

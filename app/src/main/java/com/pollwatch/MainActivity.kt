package com.pollwatch

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import kotlinx.coroutines.launch
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

class MainActivity : ComponentActivity() {
    private val askNotify = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}
    private var overlayOk by mutableStateOf(false)
    private var clicksOn by mutableStateOf(false)
    private var steps by mutableStateOf<List<Step>>(emptyList())
    private val testAlarm by lazy { Alarm(this) }
    private var testing by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) askNotify.launch(Manifest.permission.POST_NOTIFICATIONS)
        setContent { MaterialTheme(colorScheme = darkColorScheme()) { Screen() } }
    }

    override fun onResume() {
        super.onResume()
        App.inFront = true
        overlayOk = Settings.canDrawOverlays(this)
        clicksOn = ClickService.instance != null
        steps = Prefs(this).reloadSteps
    }

    override fun onPause() {
        App.inFront = false
        if (testing) { testAlarm.stop(); testing = false }
        super.onPause()
    }

    @Composable
    private fun Screen() {
        val prefs = remember { Prefs(this) }
        var link by remember { mutableStateOf(prefs.link) }
        var sound by remember { mutableStateOf(prefs.sound) }
        var vibrate by remember { mutableStateOf(prefs.vibrate) }
        var each by remember { mutableStateOf(prefs.eachQuestion) }
        var log by remember { mutableStateOf(prefs.log) }
        var refresh by remember { mutableStateOf(prefs.refresh) }
        var fast by remember { mutableStateOf(prefs.fast) }
        var autoPick by remember { mutableStateOf(prefs.autoPick) }
        var autoPickS by remember { mutableStateOf(prefs.autoPickS.toFloat()) }
        var dim by remember { mutableStateOf(prefs.dimAfterS > 0) }

        Column(
            Modifier.fillMaxSize().background(Color(0xFF121417)).safeDrawingPadding()
                .verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("Poll Watch", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Color.White)
            Text(
                "Watches your Poll Everywhere page on this phone and sounds an alarm when a poll opens. " +
                    "It only looks at the screen: it never taps, types or answers anything, and nothing leaves the phone.",
                color = Color(0xFFB0BEC5), fontSize = 14.sp,
            )

            if (!overlayOk) Card {
                Text("Step 1: allow \"Display over other apps\"", color = Color.White, fontWeight = FontWeight.Bold)
                Text("Needed for the floating button that keeps the screen on and shows the alarm.", color = Color(0xFFB0BEC5), fontSize = 13.sp)
                Button(onClick = {
                    startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                }) { Text("Allow") }
            }

            OutlinedTextField(
                value = link,
                onValueChange = { link = it; prefs.link = it },
                label = { Text("Your class link (optional)") },
                placeholder = { Text("pollev.com/yourprof") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth(),
            )
            val found = remember(link, overlayOk) {
                when {
                    PollApp.pkg(this@MainActivity) == null -> "Poll Everywhere app: not found. Install it to use Poll Watch."
                    link.isBlank() -> "Poll Everywhere app: found. Without a link you open your class in it yourself (taught reload taps still work)."
                    PollApp.classIntent(this@MainActivity, link) != null -> "Poll Everywhere app: found, and it opens this link. Start goes straight to your class."
                    else -> "Poll Everywhere app: found, but it doesn't take this link, so start and reload can't open your class. Check the link."
                }
            }
            Text(found, color = Color(0xFF90A4AE), fontSize = 12.sp)

            Text("When a poll opens", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    "Alarm + vibrate" to (true to true),
                    "Vibrate only" to (false to true),
                    "Alarm only" to (true to false),
                ).forEach { (name, mode) ->
                    val on = sound == mode.first && vibrate == mode.second
                    val pick = { sound = mode.first; vibrate = mode.second; prefs.sound = mode.first; prefs.vibrate = mode.second }
                    if (on) Button(onClick = pick, modifier = Modifier.weight(1f)) { Text(name, fontSize = 12.sp) }
                    else OutlinedButton(onClick = pick, modifier = Modifier.weight(1f)) { Text(name, fontSize = 12.sp) }
                }
            }
            Text("The alarm uses the alarm volume, so it rings even on silent. You can also switch from the floating button's menu.", color = Color(0xFF90A4AE), fontSize = 12.sp)
            Toggle("Ring again for each new question", each) { each = it; prefs.eachQuestion = it }
            Toggle("Fast alarm: rings about 1 s after a poll opens instead of 3 (more false alarms)", fast) { fast = it; prefs.fast = it }
            Toggle("Dim the screen 30 s after watching starts, until a poll opens (tap the button to brighten it)", dim) {
                dim = it; prefs.dimAfterS = if (it) 30 else 0
            }
            Card {
                Toggle("Emergency answer", autoPick) { autoPick = it; prefs.autoPick = it }
                Text(
                    "If you haven't silenced the alarm after ${autoPickS.toInt()} s, it taps a random choice on a multiple-choice poll " +
                        "(and Submit, if there is one) so you're counted before the poll closes. Change it with the trash icon when you get there. " +
                        "Typed questions are left to you. Needs the reload taps accessibility service (below).",
                    color = Color(0xFFB0BEC5), fontSize = 12.sp,
                )
                Slider(
                    value = autoPickS, onValueChange = { autoPickS = it; prefs.autoPickS = it.toInt() },
                    valueRange = 1f..20f, steps = 18, enabled = autoPick,
                )
            }
            Toggle("Reload your class every 30 s (only while no poll is up)", refresh) { refresh = it; prefs.refresh = it }
            Card {
                Text("Reload by tapping", color = Color.White, fontWeight = FontWeight.Bold)
                Text(
                    if (clicksOn) "Tapping is on." else
                        "Off. Turn on \"Poll Watch reload taps\" in Accessibility settings (Samsung: Installed apps). " +
                            "If Android says it's a restricted setting: App info \u2192 \u22ee \u2192 Allow restricted settings, then try again.",
                    color = Color(0xFFB0BEC5), fontSize = 13.sp,
                )
                if (!clicksOn) OutlinedButton(onClick = {
                    startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                }) { Text("Open Accessibility settings") }
                Text(
                    if (steps.isEmpty()) "No taps taught yet. While watching, tap the floating button \u2192 Teach reload taps, then tap Home and your class in Poll Everywhere."
                    else "Reload taps: " + steps.joinToString(" \u2192 ") { it.label() },
                    color = Color(0xFFCFD8DC), fontSize = 13.sp,
                )
                if (steps.isNotEmpty()) OutlinedButton(onClick = { prefs.reloadSteps = emptyList(); steps = emptyList() }) { Text("Forget taps") }
                Text(
                    "Without taught taps, the reload opens your class link in the app instead (if the app takes it). " +
                        "Taps only happen in Poll Everywhere, only while no poll is open; Poll Watch never answers a poll.",
                    color = Color(0xFF90A4AE), fontSize = 12.sp,
                )
            }
            Toggle("Keep a log on the phone (for tuning)", log) { log = it; prefs.log = it }

            Button(
                enabled = overlayOk,
                onClick = {
                    startForegroundService(Intent(this@MainActivity, WatchService::class.java).setAction(WatchService.ACTION_START))
                },
                modifier = Modifier.fillMaxWidth().height(52.dp),
            ) { Text("Start watching", fontSize = 17.sp) }

            OutlinedButton(
                onClick = {
                    if (testing) { testAlarm.stop(); testing = false }
                    else { testAlarm.start(sound, vibrate); testing = true }
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(if (testing) "Stop test" else "Test alarm") }

            Card {
                val (vName, vCode) = remember { Updater.installed(this@MainActivity) }
                var upd by remember { mutableStateOf("Version $vName (build $vCode)") }
                var checking by remember { mutableStateOf(false) }
                val scope = rememberCoroutineScope()
                Text("Updates", color = Color.White, fontWeight = FontWeight.Bold)
                Text(upd, color = Color(0xFFB0BEC5), fontSize = 13.sp)
                OutlinedButton(enabled = !checking, onClick = {
                    checking = true
                    upd = "Checking for an update…"
                    scope.launch {
                        var apk: java.io.File? = null
                        upd = Updater.check(this@MainActivity) { apk = it }
                        apk?.let { f -> Updater.install(this@MainActivity, f)?.let { upd += "\n\n" + it } }
                        checking = false
                    }
                }) { Text("Check for update") }
                var shared by remember { mutableStateOf("") }
                OutlinedButton(onClick = { shared = try { LogShare.share(this@MainActivity) } catch (e: Exception) { "Couldn't share the log: ${e.message}" } }) { Text("Share log") }
                Text("Sends what Poll Watch read in your last sessions and what the emergency answer saw (as a zip), so it can be fixed.", color = Color(0xFF90A4AE), fontSize = 12.sp)
                if (shared.isNotEmpty()) Text(shared, color = Color(0xFFB0BEC5), fontSize = 12.sp)
            }

            Card {
                Text("How to use it", color = Color.White, fontWeight = FontWeight.Bold)
                listOf(
                    "Tap Start watching, then Start on Android's screen-capture prompt.",
                    "Have your class open in the Poll Everywhere app (it opens by itself if you saved the link) while no poll is up. " +
                        "Poll Watch learns that screen as \"no poll\"; the button turns green: Watching.",
                    "Leave the page on screen. The screen stays on while watching (turn the brightness down to save battery).",
                    "When a poll opens the phone rings and the button flashes red: tap it to silence. It stops by itself after a minute.",
                    "If it learned the wrong screen, tap the button and choose \"This screen has no poll\" while the waiting page is up.",
                ).forEachIndexed { i, t -> Text("${i + 1}. $t", color = Color(0xFFCFD8DC), fontSize = 13.sp) }
            }
            Spacer(Modifier.height(20.dp))
        }
    }

    @Composable
    private fun Card(content: @Composable () -> Unit) {
        Column(
            Modifier.fillMaxWidth().background(Color(0xFF1E2227), RoundedCornerShape(14.dp)).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) { content() }
    }

    @Composable
    private fun Toggle(text: String, on: Boolean, set: (Boolean) -> Unit) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(text, color = Color.White, fontSize = 15.sp, modifier = Modifier.weight(1f))
            Switch(checked = on, onCheckedChange = set)
        }
    }
}

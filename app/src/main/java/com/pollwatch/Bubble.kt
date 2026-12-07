package com.pollwatch

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** The floating button: what Poll Watch is doing, and big and flashing while the alarm rings. */
@Composable
fun Bubble(
    s: UiState,
    onTap: () -> Unit,
    onDrag: (Float, Float) -> Unit,
    onLearn: () -> Unit,
    onReload: () -> Unit,
    onTeach: () -> Unit,
    onTest: () -> Unit,
    onTryPick: () -> Unit,
    onStop: () -> Unit,
    onSettings: () -> Unit,
    onVibrateOnly: () -> Unit,
    onClose: () -> Unit,
) {
    val flash by rememberInfiniteTransition(label = "flash").animateFloat(
        0.45f, 1f, infiniteRepeatable(tween(350), RepeatMode.Reverse), label = "flash",
    )
    val (bg, dot, label) = when {
        s.alarming -> Triple(Color(0xFFD32F2F), Color.White, "POLL!  Tap to silence")
        !s.running -> Triple(Color(0xEE263238), Color(0xFF90A4AE), "▶ Start Poll Watch")
        s.phase == Phase.POLL -> Triple(Color(0xEE6A1B9A), Color(0xFFE1BEE7), "Poll open")
        s.phase == Phase.LOOKING -> Triple(Color(0xEE37474F), Color(0xFFFFD54F), "Open Poll Everywhere")
        !s.onScreen -> Triple(Color(0xEE37474F), Color(0xFFFF8A65), "Not on screen")
        else -> Triple(Color(0xEE1B5E20), Color(0xFF69F0AE), "Watching")
    }
    Column(Modifier.padding(6.dp)) {
        Row(
            Modifier
                .alpha(if (s.alarming) flash else 1f)
                .background(bg, RoundedCornerShape(50))
                .pointerInput(Unit) { detectTapGestures(onTap = { onTap() }, onLongPress = { s.menuOpen = !s.menuOpen }) }
                .pointerInput(Unit) { detectDragGestures { change, drag -> change.consume(); onDrag(drag.x, drag.y) } }
                .padding(horizontal = if (s.alarming) 22.dp else 14.dp, vertical = if (s.alarming) 16.dp else 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(10.dp).background(dot, CircleShape))
            Spacer(Modifier.width(8.dp))
            Text(label, color = Color.White, fontSize = if (s.alarming) 20.sp else 14.sp, fontWeight = FontWeight.Bold)
            if (s.polls > 0 && !s.alarming) {
                Spacer(Modifier.width(8.dp))
                Text("${s.polls}", color = Color(0xFFE1BEE7), fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }
        if (s.menuOpen) {
            Column(
                Modifier.padding(top = 4.dp).widthIn(max = 260.dp)
                    .background(Color(0xF0202124), RoundedCornerShape(12.dp)).padding(vertical = 4.dp)
            ) {
                if (s.note.isNotBlank()) Text(s.note, color = Color(0xFFB0BEC5), fontSize = 12.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp))
                if (s.running) Item("This screen has no poll", onLearn)
                Item("Teach reload taps", onTeach)
                if (s.running) Item("Reload class page now", onReload)
                Item(if (s.vibrateOnly) "Switch to alarm + vibrate" else "Switch to vibrate only", onVibrateOnly)
                Item("Test alarm", onTest)
                Item("Try emergency answer now", onTryPick)
                if (s.running) Item("Stop watching", onStop)
                Item("Settings", onSettings)
                Item("Close", onClose)
            }
        }
    }
}

@Composable
private fun Item(text: String, onClick: () -> Unit) {
    Text(
        text, color = Color.White, fontSize = 15.sp,
        modifier = Modifier.clickable { onClick() }.padding(horizontal = 14.dp, vertical = 10.dp),
    )
}

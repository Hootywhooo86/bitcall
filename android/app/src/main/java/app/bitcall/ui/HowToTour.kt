package app.bitcall.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.bitcall.data.Settings

private class TourStep(val icon: String, val title: String, val lines: List<String>)

private val STEPS = listOf(
    TourStep("👋", "HI, I'M BIT!", listOf(
        "Welcome to Bitcall. I'll show you the hidden tricks. It takes 30 seconds.",
        "I live on the keypad and wake up when you miss calls.",
    )),
    TourStep("⌨", "KEYPAD TRICKS", listOf(
        "Long-press 1 → voicemail.",
        "Long-press 2–9 → speed dial (or set one).",
        "Long-press 0 → +   ·   * → pause   ·   # → wait.",
        "Type letters to search contacts: 6-6-6 finds MOM.",
    )),
    TourStep("🎤", "VOICE DIAL", listOf(
        "Tap the 🎤 on the keypad and say \"Call Mom\".",
        "Add \"on speaker\" to start the call on speaker.",
        "🚗 in the top bar turns on driving mode: giant buttons.",
    )),
    TourStep("🕘", "RECENTS", listOf(
        "Swipe a call → right to call back, ← left to text.",
        "Tap a call for ⏰ reminders, 🔎 number lookup, block and more.",
        "Type questions in ASK: \"who called me last week?\"",
        "Pull down to refresh (watch the coin).",
    )),
    TourStep("👥", "PEOPLE", listOf(
        "Tap a contact for everything about them.",
        "☆ to make them a favorite: they show in ★ FAVES, the widget and shortcuts.",
        "Give favorites their own chiptune ringtone and colour.",
    )),
    TourStep("📞", "DURING A CALL", listOf(
        "Swipe the handset up to answer, down to decline.",
        "🎧 AUDIO picks phone, speaker, headphones or Bluetooth.",
        "The screen turns off at your ear, so no cheek-presses.",
        "⏳ HOLD FOR ME waits on hold for you.",
    )),
    TourStep("🧠", "AI: PHONE OR CLOUD", listOf(
        "On-device AI is private: voicemail summaries, notes, smart search.",
        "☁ Cloud boost is optional: paste your own FREE Groq or OpenRouter key for a smarter model.",
        "Both live in ⚙ Settings → Bitcall AI.",
    )),
    TourStep("✨", "EXTRAS", listOf(
        "Long-press the Bitcall icon for shortcuts to your favorites.",
        "Add the Bitcall favorites widget to your home screen.",
        "Replay this tour any time: ⚙ Settings → How-to tour.",
    )),
)

/**
 * First-run tour: Bit walks through the hidden tricks on pixel cards. The AI step has buttons
 * straight to the AI settings.
 */
@Composable
fun HowToTour(onOpenAi: (cloud: Boolean) -> Unit) {
    val p = LocalPalette.current
    var step by remember { mutableIntStateOf(0) }
    val pop = remember { Animatable(0.6f) }
    LaunchedEffect(step) { pop.snapTo(0.85f); pop.animateTo(1f, spring(dampingRatio = 0.5f)) }
    fun done() = Settings.update { it.copy(tourSeen = true) }
    val s = STEPS[step]

    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.72f))
            // Swallow taps so nothing behind the tour gets pressed.
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            Modifier.widthIn(max = 520.dp).fillMaxWidth().navigationBarsPadding().padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.size(80.dp)) { PixelAvatar("Bit the mascot", null, 72.dp) }
            Card(Modifier.fillMaxWidth().padding(top = 8.dp).scale(pop.value)) {
                Text("${s.icon} ${s.title}", style = px(14, p.accent, glow = p.accent))
                s.lines.forEach { Text("▸ $it", style = px(10, p.text), modifier = Modifier.padding(top = 8.dp)) }
                if (step == STEPS.indexOfFirst { it.icon == "🧠" }) {
                    Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PixelChip("🧠 ON-DEVICE AI", false) { done(); onOpenAi(false) }
                        PixelChip("☁ CLOUD BOOST", false) { done(); onOpenAi(true) }
                    }
                }
                // Progress dots.
                Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    STEPS.indices.forEach { i ->
                        Box(Modifier.size(if (i == step) 12.dp else 8.dp).clip(pixelShape(2.dp)).background(if (i <= step) p.accent else p.dim.copy(alpha = 0.5f)))
                    }
                }
                Row(Modifier.fillMaxWidth().padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("SKIP", style = px(9, p.dim), modifier = Modifier.clickable { done() }.padding(8.dp))
                    Spacer(Modifier.weight(1f))
                    if (step > 0) { PixelChip("◀ BACK", false) { step-- }; Spacer(Modifier.size(8.dp)) }
                    PixelChip(if (step == STEPS.lastIndex) "LET'S GO! ▶" else "NEXT ▶", true) {
                        if (step == STEPS.lastIndex) done() else step++
                    }
                }
            }
        }
    }
}

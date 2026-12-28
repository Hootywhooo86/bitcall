package app.bitcall.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.bitcall.data.Settings

/** [lines] are (sprite, sentence). [ai] adds the two buttons that open the AI settings. */
private class TourStep(val title: String, val says: String, val anim: String, val lines: List<Pair<String, String>>, val ai: Boolean = false)

private val STEPS = listOf(
    TourStep("HI, I'M BIT!", "Welcome! Want a quick look around?", "wave", listOf(
        "phone" to "Type a number, or letters: 6-6-6 finds MOM.",
        "mic" to "Tap the microphone and say \"Call Mom\".",
        "copy" to "Copied a text with a number in it? Tap PASTE.",
        "keypad" to "Hold 1 for voicemail. Hold 2 to 9 for speed dial.",
    )),
    TourStep("YOUR CALLS", "Swipe a call! It's fun.", "idle", listOf(
        "forward" to "Swipe right to call back.",
        "back" to "Swipe left to send a text.",
        "note" to "Tap a call to add a note, block it and more.",
    )),
    TourStep("YOUR PEOPLE", "Star the ones you love.", "wave", listOf(
        "star" to "Favourites are one tap away, and ring even in Do Not Disturb.",
        "music" to "Give each person their own tune and colour.",
        "car" to "Driving? The car button makes everything huge.",
    )),
    TourStep("WHEN IT RINGS", "I get a bit excited here.", "panic", listOf(
        "arrow_up" to "Swipe the handset up to answer, down to decline. Or use the big buttons.",
        "speaker" to "AUDIO picks speaker, headphones or Bluetooth.",
        "hourglass" to "Notes, recording and HOLD FOR ME are under MORE.",
    )),
    TourStep("MY ROOM", "Bring snacks. And hats.", "wave", listOf(
        "phone" to "Calls earn XP and coins. Three little quests a day.",
        "trophy" to "Dress me up, move me to the moon, fill the trophy shelf.",
        "palette" to "Not for you? Turn the game off in Settings, Theme.",
    )),
    TourStep("BONUS: AI HELPERS", "All optional. Off for now!", "idle", listOf(
        "brain" to "On this phone: private voicemail summaries and tidy notes.",
        "cloud" to "Cloud boost: add your own free Groq or OpenRouter key for a smarter model.",
        "gear" to "Find both in Settings, and this tour too.",
    ), ai = true),
)

/** First-run tour: Bit shows a few short things. SKIP is always on screen, and so are the buttons. */
@Composable
fun HowToTour(onOpenAi: (cloud: Boolean) -> Unit) {
    val p = LocalPalette.current
    var step by rememberSaveable { mutableIntStateOf(0) }
    val s = STEPS[step.coerceIn(STEPS.indices)]
    fun done() = Settings.update { it.copy(tourSeen = true) }
    BackHandler { if (step > 0) step-- else done() }

    BoxWithConstraints(
        Modifier.fillMaxSize().background(p.bg)
            // Swallow taps so nothing behind the tour gets pressed.
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
    ) {
        val sideways = maxWidth > maxHeight
        if (sideways) Row(Modifier.fillMaxSize()) {
            Stage(s, Modifier.weight(0.42f).fillMaxHeight())
            Column(Modifier.weight(0.58f).fillMaxHeight().safeDrawingPadding().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(s.title, style = px(18, p.accent), modifier = Modifier.weight(1f))
                    Skip(Modifier, ::done)
                }
                Lines(s, Modifier.weight(1f), title = false, small = true, ::done, onOpenAi)
                Nav(step, { step = it }, ::done)
            }
        } else Column(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxWidth().weight(0.42f)) {
                Stage(s, Modifier.fillMaxSize())
                Skip(Modifier.align(Alignment.TopEnd).safeDrawingPadding().padding(12.dp), ::done)
            }
            Column(Modifier.fillMaxWidth().weight(0.58f).navigationBarsPadding().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Lines(s, Modifier.weight(1f), title = true, small = false, ::done, onOpenAi)
                Nav(step, { step = it }, ::done)
            }
        }
    }
}

/** Bit on his hill, talking. */
@Composable
private fun Stage(s: TourStep, modifier: Modifier) {
    Box(modifier, contentAlignment = Alignment.BottomCenter) {
        SceneBackdrop(Modifier.fillMaxSize().clipToBounds())
        Column(Modifier.padding(bottom = 10.dp, start = 12.dp, end = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            SpeechBubble(s.says, Modifier.padding(start = 72.dp).widthIn(max = 260.dp))
            BitSprite(s.anim, size = 128.dp)
        }
    }
}

@Composable
private fun Skip(modifier: Modifier, onSkip: () -> Unit) {
    val p = LocalPalette.current
    PixelButton(p.surface2, modifier.heightIn(min = 48.dp), onClick = onSkip) { Text("SKIP", style = px(11, p.text), modifier = Modifier.padding(horizontal = 18.dp)) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Lines(s: TourStep, modifier: Modifier, title: Boolean, small: Boolean, done: () -> Unit, onOpenAi: (Boolean) -> Unit) {
    val p = LocalPalette.current
    val scroll = rememberScrollState()
    LaunchedEffect(s) { scroll.scrollTo(0) }
    Column(modifier.fillMaxWidth().verticalScroll(scroll), verticalArrangement = Arrangement.spacedBy(if (small) 8.dp else 12.dp)) {
        if (title) Text(s.title, style = px(18, p.accent))
        s.lines.forEach { (icon, text) ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PixelIcon(icon, size = if (small) 32.dp else 48.dp)
                Text(text, style = px(12, p.text), modifier = Modifier.weight(1f))
            }
        }
        if (s.ai) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            BigChip("🧠 AI ON THIS PHONE") { done(); onOpenAi(false) }
            BigChip("☁ CLOUD BOOST") { done(); onOpenAi(true) }
        }
    }
}

/** Progress squares and the two big buttons, always in the same place. */
@Composable
private fun Nav(step: Int, onStep: (Int) -> Unit, done: () -> Unit) {
    val p = LocalPalette.current
    val last = step == STEPS.lastIndex
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Canvas(Modifier.align(Alignment.CenterHorizontally).size(96.dp, 12.dp).semantics { contentDescription = "Step ${step + 1} of ${STEPS.size}" }) {
            val d = size.height
            val gap = (size.width - d * STEPS.size) / (STEPS.size - 1)
            repeat(STEPS.size) { i -> drawRect(if (i <= step) p.accent else p.surface2, Offset(Math.round(i * (d + gap)).toFloat(), 0f), Size(d, d)) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (step > 0) PixelButton(p.surface2, Modifier.weight(0.4f).heightIn(min = 60.dp), onClick = { onStep(step - 1) }) { Text("BACK", style = px(12, p.text)) }
            PixelButton(p.good, Modifier.weight(0.6f).heightIn(min = 60.dp), onClick = { if (last) done() else onStep(step + 1) }) {
                Text(if (last) "LET'S GO!" else "NEXT", style = px(13, onColor(p.good)))
            }
        }
    }
}

package app.bitcall.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.bitcall.data.Settings
import app.bitcall.ears.CallEars
import app.bitcall.ears.EarMode
import app.bitcall.ears.EarResult
import app.bitcall.ears.EarTest
import app.bitcall.ears.bestEars
import kotlinx.coroutines.delay

/** Settings page: sets up Shizuku one step at a time, always showing just the step that's next. */
@Composable
internal fun EarsSettings() {
    val p = LocalPalette.current
    val s = LocalBitSettings.current
    val context = LocalContext.current
    var state by remember { mutableStateOf(CallEars.state(context)) }
    LaunchedEffect(Unit) { while (true) { state = CallEars.state(context); delay(1_000) } }

    Info("Lets Bitcall hear both sides of a call with the phone at your ear or on headphones. Transcripts, summaries, recordings and Hold for Me then work without the speaker.", "earpiece")
    Info("Android only allows this through Shizuku, a free helper app you set up once. It turns on Android's wireless debugging, a developer setting, so only allow apps you trust in it.", "shield")
    when (state) {
        CallEars.State.TOO_OLD -> Info("This needs Android 12 or newer.", "warning")
        CallEars.State.NOT_INSTALLED -> {
            Label("STEP 1 OF 4: GET SHIZUKU")
            Info("Install it, then come back here.")
            Chips { BigChip("⬇ GET SHIZUKU", true) { safeStart(context, Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/download/"))) } }
        }
        CallEars.State.NOT_RUNNING -> {
            Label("STEP 2 OF 4: START IT")
            Info("Open Shizuku and follow \"Start via Wireless debugging\". You need Wi-Fi for this. After your phone restarts, start it again the same way.")
            Chips { BigChip("▶ OPEN SHIZUKU", true) { context.packageManager.getLaunchIntentForPackage(CallEars.SHIZUKU)?.let { safeStart(context, it) } ?: toast(context, "Couldn't open Shizuku.") } }
        }
        CallEars.State.NOT_ALLOWED -> {
            Label("STEP 3 OF 4: ALLOW BITCALL")
            Info("If no question pops up, open Shizuku and switch Bitcall on under authorized apps.")
            Chips { BigChip("✓ ALLOW", true) { CallEars.askPermission() } }
        }
        CallEars.State.READY -> if (s.earsMode.isEmpty()) {
            Label("STEP 4 OF 4: TEST IT IN A CALL")
            Info("Call a friend who has a minute. During the call tap MORE, then EAR TEST. It only measures how loud each side is and keeps nothing.")
        } else {
            Label("IT WORKS")
            Text("Bitcall can hear your calls.", style = px(11, p.text))
        }
    }
    if (s.earsMode.isNotEmpty()) {
        Info("The other person is always told. Your call goes to speaker for a few seconds while the notice is spoken, then back to where it was.", "info")
        Chips { BigChip("↺ TEST AGAIN / TURN OFF") { Settings.update { it.copy(earsMode = "") } } }
    }
}

/** The ear test itself, inside a call. */
@Composable
internal fun EarTestPanel() {
    val p = LocalPalette.current
    val context = LocalContext.current
    val t by EarTest.progress.collectAsStateWithLifecycle()
    Card(Modifier.fillMaxWidth()) {
        PanelTitle("earpiece", "EAR TEST")
        Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            when {
                t.running -> {
                    Text(t.ask, style = px(12, p.text))
                    Meter("YOU", t.youLevel)
                    Meter("THEM", t.themLevel)
                    Text("Way ${t.step} of ${EarMode.entries.size}", style = px(9, p.dim))
                }
                t.done -> {
                    Text(verdict(t.results), style = px(12, if (bestEars(t.results)?.both == true) p.good else p.text))
                    BigChip("🔄 TEST AGAIN") { EarTest.start(context) }
                    if (bestEars(t.results)?.both != true) BigChip("📋 COPY REPORT") {
                        context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Bitcall ear test", EarTest.report(t.results)))
                        toast(context, "Copied. Paste it to whoever is helping you.")
                    }
                }
                else -> {
                    Text("Can Bitcall hear this call without the speaker? Take it off speaker, then start. Nothing is saved.", style = px(10, p.text))
                    BigChip("▶ START", true) { EarTest.start(context) }
                }
            }
        }
    }
}

private fun verdict(results: List<EarResult>): String {
    val best = bestEars(results)
    return when {
        best?.both == true -> "It works! Bitcall heard you both. Next call, tap MORE, then TRANSCRIBE or RECORD."
        best != null -> "Bitcall heard them, but not you. It'll use that. Test again if you didn't talk."
        results.any { it.you } -> "Bitcall only heard you. Test again while they talk. If it stays like this, turn off Wi-Fi calling and try once more."
        results.isNotEmpty() && results.all { it.problem != null } -> "It couldn't start: ${results.first().problem}"
        else -> "Bitcall heard nothing. This phone may be blocking it. Turn off Wi-Fi calling and try once more."
    }
}

@Composable
private fun Meter(label: String, level: Int) {
    val p = LocalPalette.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(label, style = px(11, p.text), modifier = Modifier.width(64.dp))
        Box(Modifier.weight(1f).height(24.dp).background(p.surface2)) {
            Box(Modifier.fillMaxHeight().fillMaxWidth((level / 3_000f).coerceIn(0f, 1f)).background(if (level >= 300) p.good else p.dim))
        }
    }
}

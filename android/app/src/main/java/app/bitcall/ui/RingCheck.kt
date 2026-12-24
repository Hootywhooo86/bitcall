package app.bitcall.ui

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import android.telecom.TelecomManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.bitcall.data.ContactsRepo
import app.bitcall.data.Settings
import app.bitcall.telecom.CallNotifications
import app.bitcall.telecom.CallTrace
import app.bitcall.telecom.RingPlan
import app.bitcall.telecom.Ringer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** One line of the ring-through checklist: ok = true ✓, false ✗ (with the fix), null = just information. */
data class RingCheckItem(val label: String, val ok: Boolean?, val detail: String, val fix: (() -> Unit)? = null, val fixLabel: String? = null)

/** Everything a favourite's call needs to get through phone DND, read live from the phone. */
fun ringChecks(context: Context): List<RingCheckItem> {
    val nm = context.getSystemService(NotificationManager::class.java)
    val audio = context.getSystemService(AudioManager::class.java)
    val telecom = context.getSystemService(TelecomManager::class.java)
    val filter = nm.currentInterruptionFilter
    val dndOn = filter != NotificationManager.INTERRUPTION_FILTER_ALL && filter != NotificationManager.INTERRUPTION_FILTER_UNKNOWN
    CallNotifications.favoriteChannel(context) // make sure it exists so its DND bypass can be read
    val bypass = nm.getNotificationChannel(CallNotifications.CH_FAVORITE)?.canBypassDnd() == true
    val alarmsAllowed = if (Build.VERSION.SDK_INT >= 31) {
        nm.consolidatedNotificationPolicy.priorityCategories and NotificationManager.Policy.PRIORITY_CATEGORY_ALARMS != 0
    } else true
    val alarmVol = audio.getStreamVolume(AudioManager.STREAM_ALARM)
    fun open(action: String, pkgExtra: Boolean = false, pkgData: Boolean = false): () -> Unit = {
        safeStart(context, Intent(action).apply {
            if (pkgExtra) putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName)
            if (pkgData) data = android.net.Uri.parse("package:" + context.packageName)
        })
    }
    return listOfNotNull(
        RingCheckItem("Bitcall is your phone app", telecom.defaultDialerPackage == context.packageName,
            "Only the default phone app rings for calls."),
        RingCheckItem("Let favourites through", Settings.now.dndAllowFavorites, "The switch above."),
        RingCheckItem("Phone Do Not Disturb", null, RingPlan.filterName(filter)),
        RingCheckItem("Do Not Disturb access", nm.isNotificationPolicyAccessGranted,
            "Lets the call screen pop up.", open(android.provider.Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS), "ALLOW"),
        RingCheckItem("Call screen shows during Do Not Disturb", bypass,
            if (bypass) "Favourites' calls pop up even during Do Not Disturb." else "Needs Do Not Disturb access first.",
            open(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS, pkgExtra = true), "OPEN"),
        if (Build.VERSION.SDK_INT >= 34) RingCheckItem("Full-screen incoming calls", nm.canUseFullScreenIntent(),
            "Lets a call take over the screen.", open(android.provider.Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, pkgData = true), "ALLOW") else null,
        RingCheckItem("Do Not Disturb lets alarms through", if (dndOn) alarmsAllowed else null,
            if (dndOn) (if (alarmsAllowed) "Favourites ring on the alarm sound, so this must be on." else "Turn on Alarms in your phone's Do Not Disturb settings.")
            else "Checked while Do Not Disturb is on.",
            open(android.provider.Settings.ACTION_ZEN_MODE_PRIORITY_SETTINGS), "OPEN"),
        RingCheckItem("Alarm volume", alarmVol > 0, "$alarmVol of ${audio.getStreamMaxVolume(AudioManager.STREAM_ALARM)}. Favourites ring this loud during Do Not Disturb."),
        RingCheckItem("Ringtone", null, if (Settings.now.chipRingtone) "Chiptune" else "Your phone's own ringtone. Works the same way."),
    )
}

private class RingState(val checks: List<RingCheckItem>, val traces: List<String>)

@Composable
fun RingThroughCheck() {
    val p = LocalPalette.current
    val s = LocalBitSettings.current
    val context = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    OnResume { tick++ }
    var testResult by rememberSaveable { mutableStateOf<String?>(null) }
    var number by rememberSaveable { mutableStateOf("") }
    val now by produceState<RingState?>(null, tick, testResult, s.dndAllowFavorites, s.chipRingtone) {
        value = withContext(Dispatchers.IO) { RingState(ringChecks(context), CallTrace.recent(context)) }
    }
    // Looked up once typing pauses; null while there's nothing to say yet.
    val verdict by produceState<Pair<Boolean, String>?>(null, number, s.dndAllowFavorites) {
        value = null
        if (number.count { it.isDigit() } < 3) return@produceState
        delay(350)
        val c = withContext(Dispatchers.IO) { ContactsRepo.lookup(context, number) }
        value = when {
            c == null -> false to "Not in your contacts, so they follow your phone's Do Not Disturb."
            c.starred && s.dndAllowFavorites -> true to "${c.name} is a favourite and rings through."
            c.starred -> false to "${c.name} is a favourite, but \"Let favourites through\" is off."
            else -> false to "${c.name} isn't a favourite. Tap their star in People."
        }
    }

    Column(Modifier.fillMaxWidth().padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("WILL IT RING?", style = px(10, p.accent))
        Text("What a favourite's call needs to reach you during Do Not Disturb.", style = px(8, p.dim))
        now?.checks?.forEach { c ->
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PixelIcon(when (c.ok) { true -> "check"; false -> "close"; null -> "info" }, label = when (c.ok) { true -> "OK"; false -> "Needs fixing"; null -> null })
                Column(Modifier.weight(1f)) {
                    Text(c.label, style = px(10, p.text))
                    Text(c.detail, style = px(8, p.dim))
                }
                if (c.ok == false && c.fix != null) BigChip(c.fixLabel ?: "FIX", true) { c.fix.invoke() }
            }
        }

        Row { BigChip("🔔 TEST RING (5 SEC)", color = p.good) { testResult = Ringer.test(context); app.bitcall.game.GameStore.event("ring_check_done") } }
        testResult?.let { Text("$it That's how a favourite rings right now.", style = px(9, p.text)) }

        Text("CHECK SOMEONE'S NUMBER", style = px(9, p.accent), modifier = Modifier.padding(top = 10.dp))
        PixelTextField(
            number, { number = it }, Modifier.fillMaxWidth(), placeholder = "Their phone number", onClear = { number = "" },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
        )
        verdict?.let { (ok, text) ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PixelIcon(if (ok) "check" else "close"); Text(text, style = px(9, p.text), modifier = Modifier.weight(1f))
            }
        }

        Text("LAST CALLS", style = px(9, p.accent), modifier = Modifier.padding(top = 10.dp))
        val traces = now?.traces.orEmpty()
        if (traces.isEmpty()) Text("No incoming calls yet.", style = px(8, p.dim))
        traces.forEach { Text(it, style = px(8, p.dim)) }
    }
}

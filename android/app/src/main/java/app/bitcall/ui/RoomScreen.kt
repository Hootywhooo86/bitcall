package app.bitcall.ui

import android.view.HapticFeedbackConstants
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.bitcall.data.CallEntry
import app.bitcall.data.Contact
import app.bitcall.data.Phone
import app.bitcall.game.BitTalk
import app.bitcall.game.GameSave
import app.bitcall.game.GameStore
import app.bitcall.game.MAX_LEVEL
import app.bitcall.game.QUESTS
import app.bitcall.game.Quest
import app.bitcall.game.WEEK_GOAL
import app.bitcall.game.WeekState
import app.bitcall.game.levelFor
import app.bitcall.game.levelProgress
import kotlinx.coroutines.delay

/** Pages of Bit's Room. */
private enum class RoomTab(val label: String, val icon: String, val ours: Boolean) {
    ROOM("ROOM", "house", true), WARDROBE("WARDROBE", "shirt", true), TROPHIES("TROPHIES", "trophy", false), YEAR("YEAR", "calendar", false)
}

internal val Palette.gold: Color get() = if (dark) Color(0xFFFFD147) else text

/**
 * Where Bit lives: his place, three small quests, his wardrobe, the trophy shelf and the year in
 * calls. [onAction] gets a destination: "recents", "voicemail", "people", "settings:ringcheck",
 * "settings:speed" or "settings:sounds". It never dials.
 */
@Composable
fun RoomScreen(contacts: List<Contact>, calls: List<CallEntry>, onBack: () -> Unit, onOpenContact: (Long) -> Unit, onAction: (String) -> Unit) {
    val save by GameStore.state.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(RoomTab.ROOM) }
    BackHandler { if (tab == RoomTab.ROOM) onBack() else tab = RoomTab.ROOM }
    LaunchedEffect(tab) { if (tab == RoomTab.YEAR) GameStore.event("year_opened") }

    fun go(q: Quest) {
        when (q.id) {
            "catch_up", "tune", "paint" -> q.target?.toLongOrNull()?.let(onOpenContact) ?: onAction("people")
            "return_call" -> contacts.firstOrNull { c -> c.numbers.any { Phone.key(it) == q.target } }?.let { onOpenContact(it.id) } ?: onAction("recents")
            "voicemail" -> onAction("voicemail")
            "star" -> onAction("people")
            "speed_dial" -> onAction("settings:speed")
            "ring_check" -> onAction("settings:ringcheck")
            "restyle" -> tab = RoomTab.WARDROBE
            "look_back" -> tab = RoomTab.YEAR
            else -> onAction("recents")
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 600.dp
        val flat = wide && maxHeight < 480.dp // a phone on its side: one bar for everything
        Column(Modifier.fillMaxSize()) {
            if (flat) Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                PixelIconButton("back", "Back", onClick = onBack)
                RoomTabs(tab, Modifier.weight(1f), inline = true) { tab = it }
                CoinCounter(save.coins, Modifier.padding(start = 8.dp))
            } else {
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    PixelIconButton("back", "Back", onClick = onBack)
                    Text("BIT'S ROOM", style = px(16, LocalPalette.current.text), modifier = Modifier.weight(1f).padding(start = 4.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    CoinCounter(save.coins)
                }
                RoomTabs(tab, Modifier.fillMaxWidth().padding(horizontal = 8.dp), inline = wide) { tab = it }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when (tab) {
                    RoomTab.ROOM -> RoomPage(save, calls, wide, ::go)
                    RoomTab.WARDROBE -> WardrobePage(save, wide, onAction)
                    RoomTab.TROPHIES -> TrophyPage(save, contacts)
                    RoomTab.YEAR -> YearPage(calls, contacts)
                }
            }
        }
    }
}

@Composable
private fun RoomTabs(tab: RoomTab, modifier: Modifier, inline: Boolean, onPick: (RoomTab) -> Unit) {
    val p = LocalPalette.current
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        RoomTab.entries.forEach { t ->
            val on = t == tab
            val art: @Composable () -> Unit = { if (t.ours) RoomIcon(t.icon) else PixelIcon(t.icon) }
            val label: @Composable () -> Unit = { Text(t.label, style = px(9, if (on) p.text else p.dim), maxLines = 1, overflow = TextOverflow.Clip) }
            Box(
                Modifier.weight(1f).heightIn(min = 52.dp).selectable(on, role = Role.Tab) { onPick(t) }
                    .drawBehind {
                        val a = ap().toFloat()
                        if (on) { drawRect(p.surface2); drawRect(p.gold, size = Size(size.width, 2 * a)) }
                    }.padding(vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (inline) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) { art(); label() }
                else Column(horizontalAlignment = Alignment.CenterHorizontally) { art(); label() }
            }
        }
    }
}

/** Coins in the bank. New ones are counted in with a ping and a spinning coin. */
@Composable
internal fun CoinCounter(coins: Int, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val ready by GameStore.ready.collectAsStateWithLifecycle()
    var shown by rememberSaveable { mutableIntStateOf(-1) }
    val turn = remember { mutableIntStateOf(0) }
    LaunchedEffect(coins, ready) {
        if (!ready || shown < 0) { if (ready) shown = coins; return@LaunchedEffect }
        val from = shown
        if (from == coins) return@LaunchedEffect
        if (coins > from) GameStore.sfx("coin")
        for (k in 1..8) { shown = from + (coins - from) * k / 8; turn.intValue = k % 4; delay(65) }
    }
    Row(
        modifier.drawBehind { pixelPanel(darken(p.surface, if (p.dark) 0.6f else 0.95f), lighten(p.surface2, 0.2f), darken(p.bg, 0.7f), inset = true) }
            .padding(horizontal = 10.dp, vertical = 6.dp).clearAndSetSemantics { contentDescription = "$coins coins" },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Canvas(Modifier.size(32.dp)) { drawSprite(Outfits.icon("coin_${turn.intValue}")) }
        Text("${if (shown < 0) coins else shown}", style = px(13, p.text))
    }
}

// --- the room -------------------------------------------------------------------------------------

@Composable
private fun RoomPage(save: GameSave, calls: List<CallEntry>, wide: Boolean, onQuest: (Quest) -> Unit) {
    var pats by remember { mutableIntStateOf(0) } // taps on Bit, or the quest's PAT button
    val pat = { pats++; GameStore.pat() }
    val act = { q: Quest -> if (q.id == "pat_bit") pat() else onQuest(q) }
    if (wide) Row(Modifier.fillMaxSize().padding(8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            BitAtHome(save, calls, pats, Modifier.weight(1f).fillMaxWidth(), pat)
            LevelBar(save.xp)
        }
        Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) { QuestBoard(save, act); WeekLights(save) }
    } else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        BitAtHome(save, calls, pats, Modifier.fillMaxWidth().height(330.dp), pat)
        LevelBar(save.xp)
        QuestBoard(save, act)
        WeekLights(save)
    }
}

private val SQUASH_X = floatArrayOf(1.10f, 1.16f, 1.08f, 0.95f, 0.97f, 1.04f, 1f)
private val SQUASH_Y = floatArrayOf(0.88f, 0.80f, 0.90f, 1.08f, 1.05f, 0.97f, 1f)
private val HOP = intArrayOf(0, 0, 0, 4, 6, 3, 0)
private const val PAT_STEPS = 12

/** Bit in his chosen place. Tap him: he squashes, hops, and hearts go up. */
@Composable
private fun BitAtHome(save: GameSave, calls: List<CallEntry>, pats: Int, modifier: Modifier, onPat: () -> Unit) {
    val view = LocalView.current
    val step = remember { mutableIntStateOf(PAT_STEPS) }
    val hour = remember(save.day) { java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY) }
    val missed = remember(calls) { BitTalk.openMissed(calls, System.currentTimeMillis()) }
    var turn by rememberSaveable { mutableIntStateOf(0) }
    var hello by remember { mutableStateOf(true) }
    var happy by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(1600); hello = false }
    LaunchedEffect(Unit) { while (true) { delay(9000); turn++ } }
    LaunchedEffect(pats) {
        if (pats == 0) return@LaunchedEffect
        happy = true
        GameStore.sfx("pat")
        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        for (k in 0..PAT_STEPS) { step.intValue = k; delay(70) }
        delay(900); happy = false
    }
    val asleep = hour >= 23 || hour < 5
    val anim = when { happy || hello -> "wave"; asleep -> "sleep"; else -> "idle" }
    val line = when {
        happy -> BitTalk.onPat(pats - 1)
        asleep && !hello && turn % 2 == 0 -> "Zzz... zzz... ring ring... zzz..."
        else -> BitTalk.line(save, missed, hour, if (asleep) turn / 2 else turn)
    }
    BoxWithConstraints(modifier.drawBehind { pixelBlock(Color(0xFF0B0A1A), 0f, 0f, size.width, size.height, ap().toFloat()) }.padding(ART_PX * 2).clipToBounds()) {
        SceneBackdrop(Modifier.matchParentSize(), place = placeOf(save.place), towers = 0)
        val big = minOf(maxWidth * 0.8f, maxHeight * 0.78f, 384.dp).coerceAtLeast(96.dp)
        Box(
            Modifier.align(Alignment.BottomCenter).size(big)
                .offset { IntOffset(0, -HOP.getOrElse(step.intValue) { 0 } * Math.round(4 * density)) }
                .graphicsLayer {
                    val k = step.intValue
                    transformOrigin = TransformOrigin(0.5f, 0.97f)
                    scaleX = SQUASH_X.getOrElse(k) { 1f }; scaleY = SQUASH_Y.getOrElse(k) { 1f }
                }
                .clickable(remember { MutableInteractionSource() }, null, onClickLabel = "Pat Bit", role = Role.Button, onClick = onPat)
                .clearAndSetSemantics { contentDescription = "Bit. Tap to pat him." },
        ) { DressedBit(anim, size = big) }
        val heart = Sprites.icon("heart")
        Canvas(Modifier.align(Alignment.BottomCenter).size(big).graphicsLayer {}) {
            val k = step.intValue
            if (k in 1 until PAT_STEPS) {
                val a = ap()
                for (i in 0 until 5) {
                    val t = k - i
                    if (t < 0 || t > 8) continue
                    val s = if (t < 1 || t > 7) 16 * a / 2 else if (i % 2 == 0) 32 * a / 2 else 16 * a
                    val x = size.width * floatArrayOf(.18f, .74f, .06f, .86f, .5f)[i] + (if (t / 2 % 2 == 0) 0 else 2 * a) - s / 2
                    val y = size.height * floatArrayOf(.45f, .40f, .62f, .60f, .28f)[i] - t * 4 * a
                    drawImage(heart, dstOffset = IntOffset(x.toInt() / a * a, y.toInt() / a * a), dstSize = androidx.compose.ui.unit.IntSize(s, s), filterQuality = androidx.compose.ui.graphics.FilterQuality.None)
                }
            }
        }
        // Just over his head, higher up when there's a lot to say.
        Column(Modifier.matchParentSize().padding(8.dp), verticalArrangement = Arrangement.Bottom, horizontalAlignment = Alignment.CenterHorizontally) {
            SpeechBubble(line, Modifier.padding(start = big * 0.2f).widthIn(max = 340.dp).clickable(remember { MutableInteractionSource() }, null) { turn++ })
            Spacer(Modifier.height(big * (if (save.outfit[app.bitcall.game.Slot.HEAD] == null) 0.66f else 0.92f)))
        }
    }
}

internal fun placeOf(name: String): Place = Place.entries.firstOrNull { it.name == name } ?: Place.CITY

/** "LV 7" and a row of chunky blocks that fill up one after another. */
@Composable
internal fun LevelBar(xp: Int, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val level = levelFor(xp)
    val (have, need) = levelProgress(xp)
    val target = if (level == MAX_LEVEL) 20 else (have * 20 / need).coerceAtLeast(if (have > 0) 1 else 0)
    val lit = remember { mutableIntStateOf(0) }
    LaunchedEffect(target) { while (lit.intValue != target) { lit.intValue += if (target > lit.intValue) 1 else -1; delay(35) } }
    val on = remember(p.good) { rampOf(p.good) }
    val off = remember(p.surface2) { rampOf(p.surface2) }
    val top = level == MAX_LEVEL
    Card(modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = if (top) "Level $level, the top" else "Level $level. $have of $need XP to the next." }) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text("LEVEL $level", style = px(16, p.gold))
            Text(if (top) "TOP OF THE HILL!" else "$have / $need XP", style = px(10, p.dim), modifier = Modifier.weight(1f).padding(bottom = 2.dp), textAlign = TextAlign.End)
        }
        Canvas(Modifier.padding(top = 6.dp).fillMaxWidth().height(24.dp)) {
            val a = ap().toFloat()
            pixelBlock(Color(0xFF0B0A1A), 0f, 0f, size.width, size.height, a, 1)
            val w = Math.floor(((size.width - 4 * a) / 20 / a).toDouble()).toFloat() * a
            val x0 = Math.floor(((size.width - w * 20) / 2).toDouble()).toFloat()
            for (i in 0 until 20) {
                val r = if (i < lit.intValue) on else off
                val x = x0 + i * w
                val h = size.height - 4 * a
                drawRect(if (i < lit.intValue) r.shadow else r.outline, Offset(x, 2 * a), Size(w - a, h))
                drawRect(if (i < lit.intValue) r.mid else r.shadow, Offset(x, 2 * a), Size(w - a, h - 2 * a))
                if (i < lit.intValue) { drawRect(r.light, Offset(x, 2 * a), Size(w - a, a)); drawRect(r.glint, Offset(x, 2 * a), Size(a, 2 * a)) }
            }
        }
    }
}

// --- quests ---------------------------------------------------------------------------------------

@Composable
private fun QuestBoard(save: GameSave, onQuest: (Quest) -> Unit) {
    val p = LocalPalette.current
    val day = save.day
    val quests = day?.quests.orEmpty()
    // Which stamps this screen has already shown, so a quest finished elsewhere lands with a thump here.
    var stamped by rememberSaveable { mutableStateOf(quests.filter { it.done }.joinToString(",") { it.id }) }
    val done = quests.filter { it.done }.map { it.id }
    LaunchedEffect(done) {
        if (done.any { it !in stamped.split(',') }) { delay(250); GameStore.sfx("quest") }
        stamped = done.joinToString(",")
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("TODAY'S QUESTS", style = px(12, p.text), modifier = Modifier.weight(1f))
        if (day != null && quests.isNotEmpty()) Text("${done.size}/${quests.size}", style = px(12, p.gold))
    }
    if (quests.isEmpty()) Card(Modifier.fillMaxWidth()) { Text("I'm looking for quests. Back in a moment!", style = px(10, p.dim)) }
    quests.forEachIndexed { i, q -> QuestCard(q, canSwap = day?.rerolled == false && !q.done, onSwap = { GameStore.reroll(i) }) { onQuest(q) } }
    if (quests.isNotEmpty()) Card(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            RoomIcon(if (day?.bonusPaid == true) "chest_open" else "chest", size = 48.dp)
            Text(if (day?.bonusPaid == true) "All three done. What a day!" else "Finish all three", style = px(10, p.text), modifier = Modifier.weight(1f))
            CoinTag(15)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QuestCard(q: Quest, canSwap: Boolean, onSwap: () -> Unit, onGo: () -> Unit) {
    val p = LocalPalette.current
    val def = QUESTS[q.id] ?: return
    val drop = remember(q.id) { mutableIntStateOf(if (q.done) 0 else 3) }
    LaunchedEffect(q.done) { if (q.done) while (drop.intValue > 0) { delay(80); drop.intValue-- } else drop.intValue = 3 }
    Card(Modifier.fillMaxWidth()) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(64.dp).drawBehind { pixelPanel(if (p.dark) darken(p.surface, 0.6f) else p.surface2, lighten(p.surface2, 0.2f), darken(p.bg, 0.7f), inset = true) }, contentAlignment = Alignment.Center) { PixelIcon(def.icon, size = 48.dp) }
            Column(Modifier.weight(1f)) {
                Text(def.title(q.label), style = px(12, p.text))
                Text(if (q.done) "Done! Thank you." else def.hint, style = px(10, p.dim))
            }
            if (canSwap) PixelIconButton("refresh", "Swap this quest for another. Once a day.", onClick = onSwap)
        }
        FlowRow(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CoinTag(def.coins)
                Text("+${def.xp} XP", style = px(11, p.good))
            }
            if (q.done) Row(
                Modifier.heightIn(min = 48.dp).graphicsLayer { val s = 1f + drop.intValue * 0.5f; scaleX = s; scaleY = s }.padding(end = 6.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) { PixelIcon("check"); Text("DONE", style = px(12, p.good)) }
            else PixelButton(p.accent, Modifier.widthIn(min = 120.dp).heightIn(min = 52.dp), onClick = onGo) { Text(def.button, style = px(11, onColor(p.accent)), modifier = Modifier.padding(horizontal = 14.dp)) }
        }
    }
}

/** Seven lamps, Monday to Sunday. Three lit ones open the chest; dark ones mean nothing at all. */
@Composable
private fun WeekLights(save: GameSave) {
    val p = LocalPalette.current
    val today = save.day?.epochDay ?: return
    val week = save.week ?: WeekState(app.bitcall.game.weekStart(today))
    val lit = week.litDays.size
    Card(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("THIS WEEK", style = px(12, p.text), modifier = Modifier.weight(1f))
            RoomIcon(if (week.chestPaid) "chest_open" else "chest", size = 48.dp)
            CoinTag(30, Modifier.padding(start = 8.dp))
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp).clearAndSetSemantics { contentDescription = "$lit days lit this week" }) {
            listOf("M", "T", "W", "T", "F", "S", "S").forEachIndexed { i, d ->
                val day = week.monday + i
                val on = day in week.litDays
                Column(
                    Modifier.weight(1f).drawBehind { if (day == today) pixelBlock(p.surface2, 0f, 0f, size.width, size.height, ap().toFloat()) }.padding(vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (on) PixelIcon("bulb") else PixelIcon("bulb", ramp = "steel")
                    Text(d, style = px(10, if (on) p.gold else p.dim))
                }
            }
        }
        Text(
            when {
                week.chestPaid -> "The chest is open! A new one comes on Monday."
                else -> "A chat or a quest lights a lamp. ${WEEK_GOAL - lit} more ${if (WEEK_GOAL - lit == 1) "opens" else "open"} the chest."
            }, style = px(10, p.dim),
        )
    }
}

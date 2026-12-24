package app.bitcall.game

import android.provider.CallLog
import app.bitcall.data.BitSettings
import app.bitcall.data.CallEntry
import app.bitcall.data.CallMemo
import app.bitcall.data.Contact
import app.bitcall.data.Phone
import java.time.Instant
import java.time.ZoneId
import kotlin.math.sqrt
import kotlin.random.Random

/*
 * The rules of Bit's Room, all pure functions. Conversations give XP, quests give coins, coins
 * dress Bit. Unanswered calls pay nothing, calling the same person again pays nothing extra, and
 * nothing is ever taken away. [reduce] can be fed the same call log any number of times.
 */

const val MAX_LEVEL = 50
const val PAID_PEOPLE_PER_DAY = 5
const val WEEK_GOAL = 3
const val PATS_PER_DAY = 5
private const val DAY_MS = 86_400_000L
private const val KEEP_DAYS = 35
private const val KEEP_MS = KEEP_DAYS * DAY_MS

/** Everything [reduce] looks at. [calls] must be a successful read; never pass "empty" for "couldn't read". */
data class GameInput(
    val now: Long, val zone: ZoneId, val calls: List<CallEntry>, val contacts: List<Contact> = emptyList(),
    val memos: List<CallMemo> = emptyList(), val settings: BitSettings = BitSettings(), val unheardVoicemail: Boolean = false,
    val events: Set<String> = emptySet(),
    val recentsSeen: Long = 0,                  // when Recents was last opened
    val legacyLevel: Int = 0,                   // level shown by the old XP card, if any
    val ignored: Set<String> = emptySet(),      // the phone's own voicemail number and the like
)

// --- time -----------------------------------------------------------------------------------------

fun localDay(ms: Long, zone: ZoneId): Int = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate().toEpochDay().toInt()

/** The Monday on or before [epochDay]. */
fun weekStart(epochDay: Int): Int = epochDay - Math.floorMod(epochDay + 3, 7)

// --- levels ---------------------------------------------------------------------------------------

fun totalXpFor(level: Int): Int = level.coerceIn(1, MAX_LEVEL).let { 10 * (it - 1) * (it + 4) }
fun levelFor(xp: Int): Int = (1..MAX_LEVEL).last { totalXpFor(it) <= xp }

/** (xp into this level, xp the level needs). Equal once the top level is reached. */
fun levelProgress(xp: Int): Pair<Int, Int> {
    val l = levelFor(xp)
    if (l == MAX_LEVEL) return 1 to 1
    return (xp - totalXpFor(l)) to (totalXpFor(l + 1) - totalXpFor(l))
}

// --- calls ----------------------------------------------------------------------------------------

private val EMERGENCY = setOf("911", "112", "999", "000", "110", "118", "119", "933", "988")

private fun countable(number: String?, spam: Set<String>, ignored: Set<String>): Boolean {
    val k = Phone.key(number)
    return k.length >= 3 && k !in EMERGENCY && k !in spam && k !in ignored
}

fun isConversation(c: CallEntry, spam: Set<String> = emptySet(), ignored: Set<String> = emptySet()): Boolean =
    (c.type == CallLog.Calls.INCOMING_TYPE || c.type == CallLog.Calls.OUTGOING_TYPE) && c.durationSec >= 20 && countable(c.number, spam, ignored)

/** Fixed tiers, so the end-of-call card and the call log can't disagree by a rounding. */
fun callTier(durationSec: Long): Int = when {
    durationSec >= 20 * 60 -> 25
    durationSec >= 5 * 60 -> 15
    durationSec >= 20 -> 10
    else -> 0
}

/** XP a conversation adds given what was [paid] that day: only the improvement, for at most five people. */
fun callReward(durationSec: Long, key: String, paid: Map<String, Int>): Int {
    val before = paid[key] ?: if (paid.size >= PAID_PEOPLE_PER_DAY) return 0 else 0
    return (callTier(durationSec) - before).coerceAtLeast(0)
}

/** The day a call counts for. Flying west never opens the same day twice. */
private fun gameDay(s: GameSave, at: Long, zone: ZoneId): Int {
    val day = localDay(at, zone)
    return if (at >= s.lastPaidAt) maxOf(day, s.paid.keys.maxOrNull() ?: day) else day
}

/** What the reducer is going to pay for a call with [number] ending now; null when that's nothing. */
fun previewCallXp(s: GameSave, durationSec: Long, number: String?, now: Long, zone: ZoneId, spam: Set<String> = emptySet(), ignored: Set<String> = emptySet()): Int? {
    if (durationSec < 20 || !countable(number, spam, ignored)) return null
    return callReward(durationSec, Phone.key(number), s.paid[gameDay(s, now, zone)].orEmpty()).takeIf { it > 0 }
}

private fun callKey(c: CallEntry) = "${c.date}:${Phone.key(c.number)}"

// --- quests ---------------------------------------------------------------------------------------

enum class QuestKind { SOCIAL, SETUP, HELP, EASY }

/** One line of the quest book. [%] in [title] is replaced by the quest's label. */
class QuestDef(val id: String, val kind: QuestKind, val icon: String, private val text: String, val hint: String, val button: String, val xp: Int = 15, val coins: Int = 10) {
    fun title(label: String) = text.replace("%", label.ifBlank { "someone" })
}

val QUESTS: Map<String, QuestDef> = listOf(
    QuestDef("catch_up", QuestKind.SOCIAL, "heart", "Catch up with %", "Talk for a minute. It counts whoever calls.", "OPEN", 30, 15),
    QuestDef("return_call", QuestKind.SOCIAL, "call_missed", "Get back to %", "Call, text or set a reminder.", "OPEN"),
    QuestDef("clear_missed", QuestKind.HELP, "recents", "Check your missed calls", "Have a look in Recents.", "LOOK"),
    QuestDef("add_note", QuestKind.HELP, "note", "Jot down a call note", "Add a line about a recent call.", "OPEN"),
    QuestDef("voicemail", QuestKind.HELP, "voicemail", "Hear a new voicemail", "Someone left you a message.", "LISTEN"),
    QuestDef("name_number", QuestKind.HELP, "person_add", "Put a name to %", "You've talked twice. Save them?", "OPEN"),
    QuestDef("star", QuestKind.SETUP, "star", "Star a favourite", "Your people, one tap away.", "PEOPLE"),
    QuestDef("tune", QuestKind.SETUP, "music", "Pick a ringtone for %", "Know who it is by ear.", "OPEN"),
    QuestDef("paint", QuestKind.SETUP, "palette", "Paint %", "Choose a colour for their Bit.", "OPEN"),
    QuestDef("speed_dial", QuestKind.SETUP, "bolt", "Set a speed dial", "Hold one key to call.", "SET UP"),
    QuestDef("spam_sweep", QuestKind.HELP, "shield", "Flag %", "Looks like spam to me.", "OPEN"),
    QuestDef("ring_check", QuestKind.SETUP, "bell", "Run a Ring Check", "Make sure you'll hear calls.", "START"),
    QuestDef("pat_bit", QuestKind.EASY, "wave", "Say hi to Bit", "Give him a pat.", "PAT"),
    QuestDef("restyle", QuestKind.EASY, "gift", "Try a new look", "Change Bit's outfit or his view.", "DRESS UP"),
    QuestDef("look_back", QuestKind.EASY, "calendar", "Look back at your year", "Your calls in a few fun numbers.", "SEE IT"),
).associateBy { it.id }

/** Notes a person typed: not the AI summary, and not just the transcript copied over. */
fun hasOwnNotes(m: CallMemo): Boolean {
    val own = m.notes.substringBefore("✨ SUMMARY").trim()
    return own.isNotEmpty() && own != m.transcript.trim()
}

private fun style(s: GameSave, i: GameInput) =
    listOf(i.settings.palette, s.place, Slot.entries.joinToString(",") { s.outfit[it].orEmpty() }).joinToString("|")

private fun snapshot(s: GameSave, i: GameInput) = Snapshot(
    i.contacts.count { it.starred }, i.settings.contactTunes.size, i.settings.contactColors.size, i.settings.speedDial.size, i.settings.spamNumbers.size, style(s, i),
)

/** Every quest that makes sense right now, already-finished ones left out. */
fun eligibleQuests(s: GameSave, i: GameInput): List<Quest> {
    val spam = i.settings.spamNumbers
    val today = localDay(i.now, i.zone)
    val hour = Instant.ofEpochMilli(i.now).atZone(i.zone).hour
    val known = HashMap<String, Contact>().apply { i.contacts.forEach { c -> c.numbers.forEach { putIfAbsent(Phone.key(it), c) } } }
    val byKey = i.calls.filter { it.date <= i.now }.groupBy { Phone.key(it.number) }
    fun talks(c: CallEntry) = isConversation(c, spam, i.ignored)
    val out = ArrayList<Quest>()
    fun add(id: String, target: String? = null, label: String = "", since: Long = i.now) { out += Quest(id, target, label, since) }

    if (hour in 9..19) i.contacts.filter { it.starred }.mapNotNull { c ->
        val last = c.numbers.mapNotNull { s.lastTalk[Phone.key(it)] }.maxOrNull() ?: return@mapNotNull null
        if (i.now - last < 14 * DAY_MS || s.catchUpShown[c.id]?.let { today - it in 0..6 } == true) null else c to last
    }.minByOrNull { it.second }?.let { (c, _) -> add("catch_up", c.id.toString(), c.name) }

    i.calls.filter { it.type == CallLog.Calls.MISSED_TYPE && it.date <= i.now && i.now - it.date <= 3 * DAY_MS }
        .sortedByDescending { it.date }
        .firstOrNull { m ->
            val k = Phone.key(m.number)
            k in known && countable(m.number, spam, i.ignored) && byKey[k].orEmpty().none { it.date > m.date && talks(it) }
        }?.let { m -> Phone.key(m.number).let { k -> add("return_call", k, known.getValue(k).name, m.date) } }

    if (i.calls.any { it.type == CallLog.Calls.MISSED_TYPE && it.date > i.recentsSeen && it.date <= i.now }) add("clear_missed")
    val yesterday = i.now - DAY_MS
    if (i.calls.any { it.date in yesterday..i.now && talks(it) } && i.memos.none { it.start >= yesterday && hasOwnNotes(it) }) add("add_note", since = yesterday)
    if (i.unheardVoicemail) add("voicemail")
    byKey.entries.filter { (k, cs) -> k !in known && cs.count(::talks) >= 2 }.maxByOrNull { it.value.maxOf { c -> c.date } }
        ?.let { add("name_number", it.key, Phone.pretty(it.value.first().number)) }
    // Many short calls, all from their side, from a number you don't know.
    byKey.entries.firstOrNull { (k, cs) -> k !in known && countable(cs[0].number, spam, i.ignored) && cs.size >= 4 && cs.all { !it.outgoing && it.durationSec < 15 } }
        ?.let { add("spam_sweep", it.key, Phone.pretty(it.value.first().number)) }

    val stars = i.contacts.filter { it.starred }
    if (i.contacts.isNotEmpty() && stars.size < 5) add("star")
    stars.firstOrNull { it.name !in i.settings.contactTunes }?.let { add("tune", it.id.toString(), it.name) }
    (stars + i.contacts).firstOrNull { it.photoUri == null && it.name !in i.settings.contactColors }?.let { add("paint", it.id.toString(), it.name) }
    if (i.contacts.isNotEmpty() && (2..9).any { it !in i.settings.speedDial }) add("speed_dial")
    if (i.now - s.lastRingCheck > 30 * DAY_MS) add("ring_check")
    add("pat_bit"); add("restyle"); add("look_back")
    return out.filterNot { questDone(it, s, i) }
}

/** Three quests: at most one about a person, one setup job, and always at least one easy one. */
fun pickQuests(eligible: List<Quest>, seed: Long): List<Quest> {
    val pool = eligible.shuffled(Random(seed))
    val out = ArrayList<Quest>()
    fun kind(q: Quest) = QUESTS.getValue(q.id).kind
    pool.firstOrNull { kind(it) == QuestKind.SOCIAL }?.let { out += it }
    for (q in pool) if (out.size < 2 && kind(q) != QuestKind.EASY && fits(q, out)) out += q
    for (q in pool) if (out.size < 3 && kind(q) == QuestKind.EASY && fits(q, out)) out += q
    for (q in pool) if (out.size < 3 && fits(q, out)) out += q
    return out
}

private fun fits(q: Quest, with: List<Quest>): Boolean {
    val k = QUESTS.getValue(q.id).kind
    return with.none { it.id == q.id } && (k == QuestKind.HELP || k == QuestKind.EASY || with.none { QUESTS.getValue(it.id).kind == k })
}

fun questDone(q: Quest, s: GameSave, i: GameInput): Boolean {
    val day = s.day
    val events = day?.events.orEmpty()
    val start = day?.start ?: snapshot(s, i)
    val spam = i.settings.spamNumbers
    fun talked(keys: Set<String>, atLeast: Long) =
        i.calls.any { it.date > q.since && it.date <= i.now + 300_000 && it.durationSec >= atLeast && Phone.key(it.number) in keys && isConversation(it, spam, i.ignored) }
    return when (q.id) {
        "catch_up" -> i.contacts.firstOrNull { it.id.toString() == q.target }?.let { c -> talked(c.numbers.map(Phone::key).toSet(), 60) } == true
        "return_call" -> q.target != null && ("text:${q.target}" in events || "remind:${q.target}" in events || talked(setOf(q.target), 20))
        "clear_missed" -> "recents_opened" in events || i.recentsSeen >= q.since
        "add_note" -> i.memos.any { it.start >= q.since && hasOwnNotes(it) }
        "voicemail" -> events.any { it.startsWith("voicemail_played") }
        "name_number" -> i.contacts.any { c -> c.numbers.any { Phone.key(it) == q.target } }
        "star" -> i.contacts.count { it.starred } > start.starred
        "tune" -> i.settings.contactTunes.size > start.tunes
        "paint" -> i.settings.contactColors.size > start.colors
        "speed_dial" -> i.settings.speedDial.size > start.speedDials
        "spam_sweep" -> q.target in spam || "block:${q.target}" in events
        "ring_check" -> "ring_check_done" in events
        "pat_bit" -> "pat" in events
        "restyle" -> style(s, i) != start.style
        "look_back" -> "year_opened" in events
        else -> false
    }
}

/** Swaps one unfinished quest for another, once a day. Unchanged when it can't. */
fun reroll(s: GameSave, index: Int, i: GameInput): GameSave {
    val day = s.day ?: return s
    val old = day.quests.getOrNull(index) ?: return s
    if (day.rerolled || old.done) return s
    val rest = day.quests.filterIndexed { n, _ -> n != index }
    val next = eligibleQuests(s, i).filter { q -> q.id != old.id && fits(q, rest) }.shuffled(Random(day.epochDay * 37L + index)).firstOrNull() ?: return s
    return noteCatchUp(s.copy(day = day.copy(rerolled = true, quests = day.quests.mapIndexed { n, q -> if (n == index) next else q })), day.epochDay)
}

private fun noteCatchUp(s: GameSave, today: Int): GameSave {
    val id = s.day?.quests?.firstOrNull { it.id == "catch_up" }?.target?.toLongOrNull() ?: return s
    return s.copy(catchUpShown = s.catchUpShown.filterValues { today - it in 0..KEEP_DAYS } + (id to today))
}

// --- shop -----------------------------------------------------------------------------------------

enum class ItemType { OUTFIT, PLACE, TUNE }

/** [ref] is the outfit id in outfits.json, the Place name, or the index into ChipSound.TUNES. */
data class ShopItem(val id: String, val name: String, val type: ItemType, val level: Int, val price: Int, val slot: Slot? = null, val ref: String = id)

val SHOP: List<ShopItem> = listOf(
    ShopItem("head_cap", "Red cap", ItemType.OUTFIT, 1, 0, Slot.HEAD),
    ShopItem("head_party", "Party hat", ItemType.OUTFIT, 2, 40, Slot.HEAD),
    ShopItem("head_headset", "Headset", ItemType.OUTFIT, 3, 60, Slot.HEAD),
    ShopItem("head_beanie", "Beanie", ItemType.OUTFIT, 5, 90, Slot.HEAD),
    ShopItem("head_wizard", "Wizard hat", ItemType.OUTFIT, 9, 160, Slot.HEAD),
    ShopItem("head_crown", "Crown", ItemType.OUTFIT, 20, 400, Slot.HEAD),
    ShopItem("face_glasses", "Round glasses", ItemType.OUTFIT, 2, 40, Slot.FACE),
    ShopItem("face_shades", "Shades", ItemType.OUTFIT, 4, 80, Slot.FACE),
    ShopItem("face_moustache", "Moustache", ItemType.OUTFIT, 6, 100, Slot.FACE),
    ShopItem("body_scarf", "Scarf", ItemType.OUTFIT, 3, 60, Slot.BODY),
    ShopItem("body_hoodie", "Hoodie", ItemType.OUTFIT, 7, 140, Slot.BODY),
    ShopItem("body_cape", "Cape", ItemType.OUTFIT, 12, 220, Slot.BODY),
    ShopItem("body_space", "Space suit", ItemType.OUTFIT, 18, 350, Slot.BODY),
    ShopItem("held_flower", "Flower", ItemType.OUTFIT, 2, 40, Slot.HELD),
    ShopItem("held_balloon", "Balloon", ItemType.OUTFIT, 5, 80, Slot.HELD),
    ShopItem("held_cans", "Tin-can phone", ItemType.OUTFIT, 8, 140, Slot.HELD),
    ShopItem("held_sword", "Pixel sword", ItemType.OUTFIT, 14, 260, Slot.HELD),
    ShopItem("place_city", "Signal Hill", ItemType.PLACE, 1, 0, ref = "CITY"),
    ShopItem("place_forest", "Forest", ItemType.PLACE, 3, 80, ref = "FOREST"),
    ShopItem("place_seaside", "Seaside", ItemType.PLACE, 6, 140, ref = "SEASIDE"),
    ShopItem("place_moon", "Moon base", ItemType.PLACE, 12, 300, ref = "MOON_BASE"),
    ShopItem("tune_starlight", "Starlight", ItemType.TUNE, 4, 80, ref = "6"),
    ShopItem("tune_sewer", "Sewer Run", ItemType.TUNE, 7, 120, ref = "7"),
    ShopItem("tune_victory", "Victory Lap", ItemType.TUNE, 10, 160, ref = "8"),
    ShopItem("tune_boss", "Final Boss", ItemType.TUNE, 16, 280, ref = "9"),
)
private val SHOP_BY_ID = SHOP.associateBy { it.id }
fun shopItem(id: String?): ShopItem? = SHOP_BY_ID[id]

fun owns(s: GameSave, item: ShopItem) = item.id in s.owned || (item.type == ItemType.PLACE && item.price == 0)
fun canBuy(s: GameSave, item: ShopItem) = !owns(s, item) && levelFor(s.xp) >= item.level && s.coins >= item.price

/** Buys and puts it on. Unchanged when it's locked, owned already or too expensive. */
fun buy(s: GameSave, id: String): GameSave {
    val item = shopItem(id) ?: return s
    if (!canBuy(s, item)) return s
    return equip(s.copy(coins = s.coins - item.price, owned = s.owned + id, counters = s.counters.copy(coinsSpent = s.counters.coinsSpent + item.price)), id)
}

/** Wears an owned item, takes it off when it's already on, or moves Bit to an owned place. */
fun equip(s: GameSave, id: String): GameSave {
    val item = shopItem(id) ?: return s
    if (!owns(s, item)) return s
    return when (item.type) {
        ItemType.OUTFIT -> item.slot!!.let { slot -> s.copy(outfit = if (s.outfit[slot] == id) s.outfit - slot else s.outfit + (slot to id)) }
        ItemType.PLACE -> s.copy(place = item.ref)
        ItemType.TUNE -> s
    }
}

/** A pat. The first five a day count towards Best Friends. */
fun pat(s: GameSave): GameSave {
    val day = s.day ?: return s
    val n = day.events.count { it.startsWith("pat:") } + 1
    val events = day.events + "pat"
    if (n > PATS_PER_DAY) return s.copy(day = day.copy(events = events))
    return s.copy(day = day.copy(events = events + "pat:$n"), counters = s.counters.copy(pats = s.counters.pats + 1))
}

fun shown(s: GameSave, pendingId: String): GameSave = s.copy(pending = s.pending - pendingId)

// --- trophies -------------------------------------------------------------------------------------

class Trophy(val id: String, val name: String, val how: String, val icon: String, val coins: Int, val goal: Int, val ramp: String? = null, private val count: (GameSave, GameInput?) -> Int) {
    fun progress(s: GameSave, i: GameInput? = null) = if (id in s.achievements) goal else count(s, i).coerceIn(0, goal)
    fun met(s: GameSave, i: GameInput) = count(s, i) >= goal
}

val TROPHIES: List<Trophy> = listOf(
    Trophy("first_hello", "First Hello", "Have a conversation", "chat", 25, 1) { s, _ -> s.counters.conversations },
    Trophy("chatterbox", "Chatterbox", "Have 50 conversations", "phone", 50, 50) { s, _ -> s.counters.conversations },
    Trophy("switchboard", "Switchboard", "Have 250 conversations", "headphones", 100, 250) { s, _ -> s.counters.conversations },
    Trophy("hour_power", "Hour Power", "Talk for 1 hour in all", "hourglass", 25, 60) { s, _ -> (s.counters.talkSec / 60).toInt() },
    Trophy("marathon", "Marathon", "Talk for 10 hours in all", "flame", 50, 600) { s, _ -> (s.counters.talkSec / 60).toInt() },
    Trophy("boss_call", "Boss Call", "One call of an hour", "dragon", 50, 60) { s, _ -> (s.counters.longestSec / 60).toInt() },
    Trophy("small_circle", "Small Circle", "Talk to 5 people", "people", 25, 5) { s, _ -> s.people.size },
    Trophy("village", "Village", "Talk to 25 people", "building", 50, 25) { s, _ -> s.people.size },
    Trophy("long_time", "Long Time No See", "Finish a catch-up quest", "heart", 25, 1) { s, _ -> s.counters.catchUps },
    Trophy("bridge_builder", "Bridge Builder", "Finish 10 catch-up quests", "merge", 100, 10) { s, _ -> s.counters.catchUps },
    Trophy("called_back", "Called Back", "Get back to 10 missed calls", "call_out", 50, 10) { s, _ -> s.counters.callsReturned },
    Trophy("scribe", "Scribe", "Write a call note", "edit", 25, 1) { s, _ -> s.notedMemos.size },
    Trophy("librarian", "Librarian", "Write 25 call notes", "note", 50, 25) { s, _ -> s.notedMemos.size },
    Trophy("message_received", "Message Received", "Hear voicemail on 5 days", "voicemail", 25, 5) { s, _ -> s.counters.voicemailsHeard },
    Trophy("shield_up", "Shield Up", "Flag 5 numbers as spam", "shield", 25, 5) { _, i -> i?.settings?.spamNumbers?.size ?: 0 },
    Trophy("star_map", "Star Map", "Star 5 favourites", "star", 25, 5) { _, i -> i?.contacts?.count { it.starred } ?: 0 },
    Trophy("quick_draw", "Quick Draw", "Set 4 speed dials", "bolt", 25, 4) { _, i -> i?.settings?.speedDial?.size ?: 0 },
    Trophy("helping_hand", "Helping Hand", "Finish 25 quests", "wave", 50, 25) { s, _ -> s.counters.questsDone },
    Trophy("perfect_day", "Perfect Day", "Finish all 3 quests in a day", "check", 25, 1) { s, _ -> s.counters.perfectDays },
    Trophy("golden_month", "Golden Month", "Open 4 weekly chests", "gift", 100, 4) { s, _ -> s.counters.weekChests },
    Trophy("dressed_up", "Dressed Up", "Fill all 4 outfit slots", "sparkle", 25, 4) { s, _ -> s.outfit.size },
    Trophy("best_friends", "Best Friends", "Pat Bit 50 times, 5 a day", "medal", 25, 50) { s, _ -> s.counters.pats },
    Trophy("level_10", "Level 10", "Reach level 10", "trophy", 50, 10) { s, _ -> levelFor(s.xp) },
    Trophy("level_25", "Level 25", "Reach level 25", "gamepad", 100, 25) { s, _ -> levelFor(s.xp) },
)
fun trophy(id: String): Trophy? = TROPHIES.firstOrNull { it.id == id }

fun newAchievements(s: GameSave, i: GameInput): List<Trophy> = TROPHIES.filter { it.id !in s.achievements && it.met(s, i) }

/** [quiet]: earned before the game started, so no coins and no fanfare. */
private fun award(s: GameSave, i: GameInput, quiet: Boolean): GameSave = newAchievements(s, i).fold(s) { a, t ->
    a.copy(achievements = a.achievements + (t.id to i.now), coins = a.coins + if (quiet) 0 else t.coins, pending = if (quiet) a.pending else a.pending + "ach:${t.id}")
}

// --- paying out -----------------------------------------------------------------------------------

private fun gain(s: GameSave, xp: Int, coins: Int = 0): GameSave {
    val before = levelFor(s.xp)
    val after = levelFor(s.xp + xp)
    return s.copy(
        xp = s.xp + xp, coins = s.coins + coins + 25 * (after - before),
        pending = if (after > before) s.pending.filterNot { it.startsWith("level:") } + "level:$after" else s.pending,
    )
}

/** One conversation or one quest lights up a day. Three in a Monday-to-Sunday week open the chest. */
private fun light(s: GameSave, day: Int): GameSave {
    val monday = weekStart(day)
    val w = s.week?.takeIf { it.monday >= monday } ?: WeekState(monday)
    if (w.monday > monday || day in w.litDays) return s.copy(week = w)
    val lit = w.copy(litDays = w.litDays + day)
    val out = s.copy(week = lit, counters = s.counters.copy(litDays = s.counters.litDays + 1))
    if (lit.litDays.size < WEEK_GOAL || lit.chestPaid) return out
    return gain(out.copy(week = lit.copy(chestPaid = true), counters = out.counters.copy(weekChests = out.counters.weekChests + 1)), 20, 30)
}

private fun remember(s: GameSave, c: CallEntry): GameSave {
    val k = Phone.key(c.number)
    val n = s.counters
    return s.copy(
        people = s.people + k, lastTalk = s.lastTalk + (k to maxOf(c.date, s.lastTalk[k] ?: 0)),
        counters = n.copy(conversations = n.conversations + 1, talkSec = n.talkSec + c.durationSec, longestSec = maxOf(n.longestSec, c.durationSec)),
    )
}

private fun countCall(s: GameSave, c: CallEntry, i: GameInput): GameSave {
    val seen = s.copy(seenCalls = s.seenCalls + callKey(c))
    if (!isConversation(c, i.settings.spamNumbers, i.ignored)) return seen
    val a = remember(seen, c)
    if (c.date <= s.importedAt) return a // from before the game: remembered, not paid
    val day = gameDay(a, c.date, i.zone)
    val k = Phone.key(c.number)
    val paid = a.paid[day].orEmpty()
    val xp = callReward(c.durationSec, k, paid)
    val b = if (xp == 0) a else a.copy(paid = a.paid + (day to paid + (k to (paid[k] ?: 0) + xp)), lastPaidAt = maxOf(a.lastPaidAt, c.date))
    return light(if (xp == 0) b else gain(b, xp), day)
}

private fun settleQuests(s: GameSave, i: GameInput): GameSave {
    var a = s
    s.day?.quests?.forEachIndexed { n, q ->
        if (q.done || !questDone(q, a, i)) return@forEachIndexed
        val def = QUESTS.getValue(q.id)
        val c = a.counters
        val day = a.day!!
        a = a.copy(
            day = day.copy(quests = day.quests.mapIndexed { m, o -> if (m == n) o.copy(done = true) else o }),
            counters = c.copy(
                questsDone = c.questsDone + 1, catchUps = c.catchUps + if (q.id == "catch_up") 1 else 0,
                callsReturned = c.callsReturned + if (q.id == "return_call") 1 else 0,
            ),
        )
        a = light(gain(a, def.xp, def.coins), day.epochDay)
    }
    val day = a.day ?: return a
    if (day.bonusPaid || day.quests.size < 3 || day.quests.any { !it.done }) return a
    return gain(a.copy(day = day.copy(bonusPaid = true), counters = a.counters.copy(perfectDays = a.counters.perfectDays + 1)), 10, 15)
}

private fun applyEvents(s: GameSave, i: GameInput): GameSave {
    val day = s.day ?: return s
    val fresh = i.events - day.events
    if (fresh.isEmpty()) return s
    val firstVoicemail = fresh.any { it.startsWith("voicemail_played") } && day.events.none { it.startsWith("voicemail_played") }
    return s.copy(
        day = day.copy(events = day.events + fresh), lastRingCheck = if ("ring_check_done" in fresh) i.now else s.lastRingCheck,
        counters = if (firstVoicemail) s.counters.copy(voicemailsHeard = s.counters.voicemailsHeard + 1) else s.counters,
    )
}

/** The level the old XP card would have shown for this log. */
fun oldStatsLevel(calls: List<CallEntry>): Int {
    val made = calls.count { it.outgoing }
    val answered = calls.count { it.type == CallLog.Calls.INCOMING_TYPE && it.durationSec > 0 }
    return sqrt((made * 10 + answered * 5 + calls.sumOf { it.durationSec } / 60 * 2) / 50.0).toInt() + 1
}

/** Brings in everything from before the game: a head start in levels, trophies already earned, no fanfare. */
fun importLegacy(s: GameSave, i: GameInput): GameSave {
    val old = i.calls.filter { it.date <= i.now + 300_000 && callKey(it) !in s.seenCalls }
    var a = s.copy(importedAt = if (s.importedAt == 0L) i.now else s.importedAt, watermark = maxOf(s.watermark, i.now - KEEP_MS))
    a = a.copy(xp = maxOf(a.xp, totalXpFor(minOf(20, maxOf(1, oldStatsLevel(i.calls), i.legacyLevel)))))
    for (c in old) if (isConversation(c, i.settings.spamNumbers, i.ignored)) a = remember(a, c)
    a = a.copy(seenCalls = a.seenCalls + old.map(::callKey), notedMemos = a.notedMemos + i.memos.filter(::hasOwnNotes).map { it.id })
    return award(a, i, quiet = true)
}

/** After the clock was wrong by days, moves "today" back to the real date without handing anything out again. */
private fun fixClock(s: GameSave, i: GameInput): GameSave {
    val today = localDay(i.now, i.zone)
    var a = s
    val day = a.day
    if (day != null && day.epochDay > today + 2) a = a.copy(day = day.copy(epochDay = today))
    val w = a.week
    if (w != null && w.monday > weekStart(today) + 7) a = a.copy(week = WeekState(weekStart(today), emptySet(), w.chestPaid))
    if (a.paid.keys.any { it > today + 2 }) {
        val (wrong, right) = a.paid.entries.partition { it.key > today + 2 }
        val merged = right.associate { it.key to it.value }.toMutableMap()
        for ((_, m) in wrong) merged[today] = (merged[today].orEmpty().toList() + m.toList()).groupBy({ it.first }, { it.second }).mapValues { it.value.max() }
        a = a.copy(paid = merged, lastPaidAt = minOf(a.lastPaidAt, i.now))
    }
    if (a.watermark > i.now) a = a.copy(watermark = i.now - KEEP_MS, seenCalls = a.seenCalls + i.calls.map(::callKey))
    if (a.importedAt > i.now) a = a.copy(importedAt = i.now)
    return a
}

/**
 * Feeds the phone's current state into the save. Idempotent: `reduce(reduce(s, i), i) == reduce(s, i)`.
 * Calls are counted once by date and number, quests and trophies pay once, and a deleted call
 * changes nothing.
 */
fun reduce(save: GameSave, i: GameInput): GameSave {
    var s = if (save.importedAt == 0L) save else fixClock(save, i)
    fun unseen() = i.calls.filter { it.date > s.watermark && it.date <= i.now + 300_000 && callKey(it) !in s.seenCalls }
        .distinctBy(::callKey).sortedBy { it.date }
    // First run, or the log came up empty the first time: whatever is older than the game is history.
    if (s.importedAt == 0L || (s.counters.conversations == 0 && unseen().any { it.date <= s.importedAt })) {
        s = importLegacy(s, if (s.importedAt == 0L) i else i.copy(calls = i.calls.filter { it.date <= s.importedAt }))
    }
    val unseen = unseen()
    val (before, after) = unseen.partition { it.date <= s.importedAt }
    if (before.isNotEmpty()) s = award(before.fold(s) { a, c -> countCall(a, c, i) }, i.copy(contacts = emptyList(), settings = BitSettings()), quiet = true)

    val today = localDay(i.now, i.zone)
    val yesterdays = s.day?.takeIf { it.epochDay < today }?.epochDay
    val (early, late) = after.partition { yesterdays != null && localDay(it.date, i.zone) <= yesterdays }
    s = early.fold(s) { a, c -> countCall(a, c, i) }
    if (yesterdays != null) // last look at yesterday, so an evening call still finishes its quest
        s = settleQuests(s, i.copy(events = emptySet(), calls = i.calls.filter { localDay(it.date, i.zone) <= yesterdays }))
    s = late.fold(s) { a, c -> countCall(a, c, i) }

    if (s.day == null || yesterdays != null) {
        s = s.copy(day = DayState(today, start = snapshot(s, i)))
        s = noteCatchUp(s.copy(day = s.day!!.copy(quests = pickQuests(eligibleQuests(s, i), today * 31L + s.importedAt))), today)
    }
    if (s.week.let { it == null || it.monday < weekStart(today) }) s = s.copy(week = WeekState(weekStart(today)))
    s = applyEvents(s, i)
    val noted = i.memos.filter { hasOwnNotes(it) && it.id !in s.notedMemos }.map { it.id }
    if (noted.isNotEmpty() && s.notedMemos.size < 500) s = s.copy(notedMemos = s.notedMemos + noted)
    s = settleQuests(s, i)
    s = award(s, i, quiet = false)

    // Forget what's too old to come back.
    val mark = maxOf(s.watermark, i.now - KEEP_MS)
    return s.copy(
        watermark = mark, seenCalls = s.seenCalls.filterTo(LinkedHashSet()) { (it.substringBefore(':').toLongOrNull() ?: 0) > mark },
        paid = s.paid.filterKeys { it > today - KEEP_DAYS },
    )
}

/** A clean start: level 1, nothing owned, and calls made before now don't count. */
fun freshStart(now: Long) = GameSave(importedAt = now, watermark = now)

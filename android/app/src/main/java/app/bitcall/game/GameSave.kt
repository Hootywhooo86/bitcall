package app.bitcall.game

import org.json.JSONArray
import org.json.JSONObject

/*
 * Everything Bit's Room remembers. The call log is only ever an input: once a call is counted here,
 * clearing the log, reinstalling the SIM or reading the same rows again can't change anything.
 * xp and the counters never go down.
 */

enum class Slot { HEAD, FACE, BODY, HELD }

data class Counters(
    val conversations: Int = 0, val talkSec: Long = 0, val longestSec: Long = 0,
    val questsDone: Int = 0, val perfectDays: Int = 0, val catchUps: Int = 0,
    val callsReturned: Int = 0, val voicemailsHeard: Int = 0,
    val litDays: Int = 0, val weekChests: Int = 0, val coinsSpent: Int = 0, val pats: Int = 0,
)

/** What the phone looked like when the day began, so "add one more" quests can tell. */
data class Snapshot(
    val starred: Int = 0, val tunes: Int = 0, val colors: Int = 0,
    val speedDials: Int = 0, val spam: Int = 0, val style: String = "",
)

/** [target] is a contact id or phone key, [label] who it's about, [since] when it started to count. */
data class Quest(val id: String, val target: String? = null, val label: String = "", val since: Long = 0, val done: Boolean = false)

data class DayState(
    val epochDay: Int, // local date
    val quests: List<Quest> = emptyList(),
    val rerolled: Boolean = false, val bonusPaid: Boolean = false,
    val events: Set<String> = emptySet(),
    val start: Snapshot = Snapshot(),
)

data class WeekState(val monday: Int, val litDays: Set<Int> = emptySet(), val chestPaid: Boolean = false)

data class GameSave(
    val version: Int = 1,
    val importedAt: Long = 0,                     // 0 = the first import hasn't happened
    val xp: Int = 0,
    val coins: Int = 0,
    val counters: Counters = Counters(),
    val people: Set<String> = emptySet(),         // Phone.key of everyone talked to
    val lastTalk: Map<String, Long> = emptyMap(), // Phone.key -> ms
    val seenCalls: Set<String> = emptySet(),      // "date:phoneKey", the last 35 days
    val watermark: Long = 0,                      // calls at or before this are never looked at again
    val paid: Map<Int, Map<String, Int>> = emptyMap(), // game day -> Phone.key -> best call XP, 35 days
    val lastPaidAt: Long = 0,
    val notedMemos: Set<String> = emptySet(),     // memo ids that had your own notes
    val lastRingCheck: Long = 0,
    val day: DayState? = null,
    val week: WeekState? = null,
    val catchUpShown: Map<Long, Int> = emptyMap(), // contact id -> epoch day
    val achievements: Map<String, Long> = emptyMap(), // id -> earned at
    val owned: Set<String> = emptySet(),
    val outfit: Map<Slot, String> = emptyMap(),
    val place: String = "CITY",
    val pending: List<String> = emptyList(),      // celebrations not shown yet: "level:7", "ach:first_hello"
)

/** Unknown fields are ignored and missing ones get their defaults, so old and new saves both load. */
object GameCodec {
    fun encode(s: GameSave): String = JSONObject().apply {
        put("version", s.version); put("importedAt", s.importedAt); put("xp", s.xp); put("coins", s.coins)
        put("counters", s.counters.run {
            JSONObject().put("conversations", conversations).put("talkSec", talkSec).put("longestSec", longestSec)
                .put("questsDone", questsDone).put("perfectDays", perfectDays).put("catchUps", catchUps)
                .put("callsReturned", callsReturned).put("voicemailsHeard", voicemailsHeard).put("litDays", litDays)
                .put("weekChests", weekChests).put("coinsSpent", coinsSpent).put("pats", pats)
        })
        put("people", arr(s.people)); put("lastTalk", obj(s.lastTalk)); put("seenCalls", arr(s.seenCalls)); put("watermark", s.watermark)
        put("paid", obj(s.paid.mapValues { obj(it.value) })); put("lastPaidAt", s.lastPaidAt)
        put("notedMemos", arr(s.notedMemos)); put("lastRingCheck", s.lastRingCheck)
        s.day?.let { d ->
            put("day", JSONObject().put("epochDay", d.epochDay).put("rerolled", d.rerolled).put("bonusPaid", d.bonusPaid).put("events", arr(d.events))
                .put("start", d.start.run {
                    JSONObject().put("starred", starred).put("tunes", tunes).put("colors", colors).put("speedDials", speedDials).put("spam", spam).put("style", style)
                })
                .put("quests", JSONArray().apply {
                    d.quests.forEach { q ->
                        put(JSONObject().put("id", q.id).put("label", q.label).put("since", q.since).put("done", q.done).apply { q.target?.let { put("target", it) } })
                    }
                }))
        }
        s.week?.let { put("week", JSONObject().put("monday", it.monday).put("chestPaid", it.chestPaid).put("litDays", arr(it.litDays))) }
        put("catchUpShown", obj(s.catchUpShown)); put("achievements", obj(s.achievements)); put("owned", arr(s.owned))
        put("outfit", obj(s.outfit.mapKeys { it.key.name })); put("place", s.place); put("pending", arr(s.pending))
    }.toString()

    /** Throws if [text] isn't a save at all; [GameStore] then keeps the damaged file aside. */
    fun decode(text: String): GameSave {
        val j = JSONObject(text)
        require(j.has("importedAt") || j.has("xp") || j.has("version")) { "not a save" }
        val c = j.optJSONObject("counters") ?: JSONObject()
        return GameSave(
            version = j.optInt("version", 1), importedAt = j.optLong("importedAt"), xp = j.optInt("xp").coerceAtLeast(0), coins = j.optInt("coins").coerceAtLeast(0),
            counters = Counters(
                c.optInt("conversations"), c.optLong("talkSec"), c.optLong("longestSec"), c.optInt("questsDone"), c.optInt("perfectDays"), c.optInt("catchUps"),
                c.optInt("callsReturned"), c.optInt("voicemailsHeard"), c.optInt("litDays"), c.optInt("weekChests"), c.optInt("coinsSpent"), c.optInt("pats"),
            ),
            people = strings(j, "people").toSet(),
            lastTalk = map(j, "lastTalk", { it }) { o, k -> o.optLong(k) },
            seenCalls = strings(j, "seenCalls").toSet(), watermark = j.optLong("watermark"),
            paid = map(j, "paid", { it.toIntOrNull() }) { o, k -> map(o, k, { it }) { p, who -> p.optInt(who) } }, lastPaidAt = j.optLong("lastPaidAt"),
            notedMemos = strings(j, "notedMemos").toSet(), lastRingCheck = j.optLong("lastRingCheck"),
            day = j.optJSONObject("day")?.let { d ->
                val st = d.optJSONObject("start") ?: JSONObject()
                val qs = d.optJSONArray("quests") ?: JSONArray()
                DayState(
                    d.optInt("epochDay"),
                    (0 until qs.length()).mapNotNull { qs.optJSONObject(it) }.filter { it.optString("id") in QUESTS }.map {
                        Quest(it.optString("id"), if (it.has("target")) it.optString("target") else null, it.optString("label"), it.optLong("since"), it.optBoolean("done"))
                    },
                    d.optBoolean("rerolled"), d.optBoolean("bonusPaid"), strings(d, "events").toSet(),
                    Snapshot(st.optInt("starred"), st.optInt("tunes"), st.optInt("colors"), st.optInt("speedDials"), st.optInt("spam"), st.optString("style")),
                )
            },
            week = j.optJSONObject("week")?.let { w ->
                val l = w.optJSONArray("litDays") ?: JSONArray()
                WeekState(w.optInt("monday"), (0 until l.length()).map { l.optInt(it) }.toSet(), w.optBoolean("chestPaid"))
            },
            catchUpShown = map(j, "catchUpShown", { it.toLongOrNull() }) { o, k -> o.optInt(k) },
            achievements = map(j, "achievements", { it }) { o, k -> o.optLong(k) },
            owned = strings(j, "owned").toSet(),
            outfit = map(j, "outfit", { k -> Slot.entries.firstOrNull { it.name == k } }) { o, k -> o.optString(k) },
            place = j.optString("place", "CITY").ifEmpty { "CITY" }, pending = strings(j, "pending"),
        )
    }

    private fun arr(c: Collection<*>) = JSONArray().apply { c.forEach { put(it) } }
    private fun obj(m: Map<*, *>) = JSONObject().apply { m.forEach { (k, v) -> put(k.toString(), v) } }
    private fun strings(o: JSONObject, name: String): List<String> = o.optJSONArray(name)?.let { a -> List(a.length()) { a.optString(it) } }.orEmpty()
    private fun <K : Any, V> map(o: JSONObject, name: String, key: (String) -> K?, value: (JSONObject, String) -> V): Map<K, V> {
        val m = o.optJSONObject(name) ?: return emptyMap()
        val out = LinkedHashMap<K, V>()
        for (k in m.keys()) key(k)?.let { out[it] = value(m, k) }
        return out
    }
}

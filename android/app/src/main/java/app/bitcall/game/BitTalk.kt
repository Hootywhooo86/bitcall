package app.bitcall.game

import android.provider.CallLog
import app.bitcall.data.CallEntry
import app.bitcall.data.Phone

/** What Bit says in his room. Always kind: never a word about days or calls someone skipped. */
object BitTalk {
    private val PATS = listOf("Hehe!", "That tickles!", "Right on the antenna.", "Again! Again!", "Best. Human. Ever.", "Boop!", "*happy dial tone*")

    fun onPat(n: Int): String = PATS[Math.floorMod(n, PATS.size)]

    /** Missed calls from the last day that nobody has got back to yet. */
    fun openMissed(calls: List<CallEntry>, now: Long): Int {
        val talked = HashMap<String, Long>()
        for (c in calls) if (c.durationSec > 0) Phone.key(c.number).let { k -> talked[k] = maxOf(talked[k] ?: 0, c.date) }
        return calls.filter { it.type == CallLog.Calls.MISSED_TYPE && now - it.date in 0..86_400_000L && (talked[Phone.key(it.number)] ?: 0) < it.date }
            .map { Phone.key(it.number) }.distinct().size
    }

    /** A line for now; [turn] moves on to the next one each time he's asked. */
    fun line(s: GameSave, missed: Int, hour: Int, turn: Int): String {
        val quests = s.day?.quests.orEmpty()
        val left = quests.filter { !it.done }
        val out = ArrayList<String>()
        if (missed > 0) out += if (missed == 1) "Someone rang while you were busy. Shall we look?" else "$missed people rang while you were busy. Shall we look?"
        if (quests.isNotEmpty() && left.isEmpty()) out += "All three quests! I'm doing a little dance."
        out += when (hour) {
            in 5..10 -> "Good morning! The signal's lovely today."
            in 11..16 -> "Hi there! Nice of you to drop in."
            in 17..21 -> "Evening! Put your feet up."
            else -> "It's late. I'll keep the line warm."
        }
        left.firstOrNull()?.let { q ->
            out += when (q.id) {
                "catch_up" -> "I wonder how ${first(q)} is doing."
                "return_call" -> "${first(q)} would love to hear from you."
                "add_note" -> "Want to jot something down before we forget?"
                "restyle" -> "Do you think I'd suit a hat?"
                "pat_bit" -> "Psst. I like pats."
                "look_back" -> "Shall we look at the photo album? Well. Call album."
                "voicemail" -> "There's a message waiting for you."
                else -> "I found a little quest for us."
            }
        }
        SHOP.firstOrNull { it.price > 0 && canBuy(s, it) }?.let { out += "We have coins! That ${it.name.lowercase()} is calling me." }
        out += "Every good chat powers up my room."
        return out[Math.floorMod(turn, out.size)]
    }

    private fun first(q: Quest) = q.label.substringBefore(' ').ifBlank { "someone" }
}

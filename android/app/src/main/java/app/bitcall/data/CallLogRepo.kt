package app.bitcall.data

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.provider.BlockedNumberContract
import android.provider.CallLog
import android.content.ContentValues
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.sqrt

data class CallEntry(
    val id: Long,
    val number: String,
    val name: String?,
    val type: Int,
    val date: Long,
    val durationSec: Long,
) {
    /** You didn't get to it. A call you turned down yourself is [declined], not missed. */
    val missed get() = type == CallLog.Calls.MISSED_TYPE
    val declined get() = type == CallLog.Calls.REJECTED_TYPE
    val outgoing get() = type == CallLog.Calls.OUTGOING_TYPE
}

data class CallStats(
    val xp: Int,
    val level: Int,
    val levelProgress: Float,
    val made: Int,
    val answered: Int,
    val missed: Int,
    val talkMinutes: Long,
    val streakDays: Int,
    val badges: List<String>,
)

object CallLogRepo {
    private val COLUMNS = arrayOf(
        CallLog.Calls._ID, CallLog.Calls.NUMBER, CallLog.Calls.CACHED_NAME, CallLog.Calls.TYPE, CallLog.Calls.DATE, CallLog.Calls.DURATION,
    )

    suspend fun recent(context: Context, limit: Int = 300): List<CallEntry> = recentOrNull(context, limit).orEmpty()

    /** The newest [limit] calls, or null if the call log couldn't be read (which isn't "no calls"). */
    suspend fun recentOrNull(context: Context, limit: Int = 300): List<CallEntry>? = withContext(Dispatchers.IO) {
        if (limit <= 0) return@withContext emptyList()
        // The call log takes its limit from the address; the Bundle limit is the general Android way.
        // Providers may ignore either, so rows are counted while reading too.
        val limited = CallLog.Calls.CONTENT_URI.buildUpon()
            .appendQueryParameter(CallLog.Calls.LIMIT_PARAM_KEY, limit.toString()).build()
        read(context, limited, null, null, limit) ?: read(context, CallLog.Calls.CONTENT_URI, null, null, limit)
    }

    /** Every call after [afterMs], newest first and with no row cap. Null if the call log couldn't be read. */
    suspend fun since(context: Context, afterMs: Long): List<CallEntry>? = withContext(Dispatchers.IO) {
        read(context, CallLog.Calls.CONTENT_URI, "${CallLog.Calls.DATE} > ?", arrayOf(afterMs.toString()), null)
    }

    private fun read(context: Context, uri: Uri, where: String?, args: Array<String>?, limit: Int?): List<CallEntry>? = runCatching {
        val query = Bundle().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, "${CallLog.Calls.DATE} DESC")
            where?.let { putString(ContentResolver.QUERY_ARG_SQL_SELECTION, it) }
            args?.let { putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, it) }
            limit?.let { putInt(ContentResolver.QUERY_ARG_LIMIT, it) }
        }
        context.contentResolver.query(uri, COLUMNS, query, null)?.use { c ->
            buildList {
                while ((limit == null || size < limit) && c.moveToNext()) add(
                    CallEntry(c.getLong(0), c.getString(1).orEmpty(), c.getString(2), c.getInt(3), c.getLong(4), c.getLong(5))
                )
            }
        }
    }.getOrNull()

    fun delete(context: Context, id: Long) {
        runCatching { context.contentResolver.delete(CallLog.Calls.CONTENT_URI, "${CallLog.Calls._ID}=?", arrayOf(id.toString())) }
    }

    /** XP: 10 per call made, 5 per call answered, 2 per minute talked. */
    fun stats(calls: List<CallEntry>): CallStats {
        val made = calls.count { it.outgoing }
        val answered = calls.count { it.type == CallLog.Calls.INCOMING_TYPE && it.durationSec > 0 }
        val missed = calls.count { it.missed }
        val minutes = calls.sumOf { it.durationSec } / 60
        val xp = (made * 10 + answered * 5 + minutes * 2).toInt()
        val levelF = sqrt(xp / 50.0)
        val level = levelF.toInt() + 1
        val day = 86_400_000L
        val days = calls.filter { it.outgoing }.map { it.date / day }.distinct().sortedDescending()
        var streak = 0
        var expect = System.currentTimeMillis() / day
        for (d in days) {
            if (d == expect || (streak == 0 && d == expect - 1)) { streak++; expect = d - 1 } else if (d < expect) break
        }
        val badges = buildList {
            if (made >= 1) add("👾 FIRST DIAL")
            if (made >= 100) add("🕹 100 CALLS")
            if (minutes >= 60) add("⏱ 1 HOUR TALKER")
            if (minutes >= 600) add("🏆 MARATHON")
            if (streak >= 7) add("🔥 7-DAY STREAK")
            if (calls.any { it.durationSec >= 3600 }) add("🐉 BOSS CALL (1H+)")
        }
        return CallStats(xp, level, (levelF - levelF.toInt()).toFloat(), made, answered, missed, minutes, streak, badges)
    }
}

/** "Call Wrapped": a year of calls in a few fun numbers. */
data class Wrapped(
    val year: Int,
    val calls: Int,
    val minutes: Long,
    val top: List<Pair<String, Int>>,          // name or number → calls
    val longest: Pair<String, Long>?,           // who → seconds
    val busiestDay: String?,
    val missed: Int,
) {
    fun shareText() = buildString {
        append("📞 My $year in Bitcall\n")
        append("$calls calls · $minutes minutes talking\n")
        if (top.isNotEmpty()) append("Top callers: " + top.joinToString { "${it.first} (${it.second})" } + "\n")
        longest?.let { append("Longest call: ${it.first}, ${it.second / 60} min\n") }
        busiestDay?.let { append("Busiest day: $it\n") }
        append("#Bitcall")
    }
}

object WrappedStats {
    fun of(calls: List<CallEntry>, year: Int = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)): Wrapped {
        val cal = java.util.Calendar.getInstance()
        val mine = calls.filter { cal.timeInMillis = it.date; cal.get(java.util.Calendar.YEAR) == year }
        val who = { e: CallEntry -> e.name ?: Phone.pretty(e.number) }
        val talked = mine.filter { it.durationSec > 0 }
        val top = talked.groupingBy(who).eachCount().entries.sortedByDescending { it.value }.take(3).map { it.key to it.value }
        val longest = mine.maxByOrNull { it.durationSec }?.takeIf { it.durationSec > 0 }?.let { who(it) to it.durationSec }
        val days = arrayOf("Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday")
        val busiest = mine.groupingBy { cal.timeInMillis = it.date; cal.get(java.util.Calendar.DAY_OF_WEEK) }.eachCount()
            .maxByOrNull { it.value }?.key?.let { days[it - 1] }
        return Wrapped(year, mine.size, mine.sumOf { it.durationSec } / 60, top, longest, busiest, mine.count { it.missed })
    }
}

/** System block list. Telecom enforces it automatically; only the default dialer may edit it. */
object Blocklist {
    fun all(context: Context): List<Pair<Long, String>> = runCatching {
        context.contentResolver.query(
            BlockedNumberContract.BlockedNumbers.CONTENT_URI,
            arrayOf(BlockedNumberContract.BlockedNumbers.COLUMN_ID, BlockedNumberContract.BlockedNumbers.COLUMN_ORIGINAL_NUMBER),
            null, null, null,
        )?.use { c -> buildList { while (c.moveToNext()) add(c.getLong(0) to c.getString(1)) } }
    }.getOrNull().orEmpty()

    fun block(context: Context, number: String): Boolean = runCatching {
        context.contentResolver.insert(
            BlockedNumberContract.BlockedNumbers.CONTENT_URI,
            ContentValues().apply { put(BlockedNumberContract.BlockedNumbers.COLUMN_ORIGINAL_NUMBER, number) },
        ) != null
    }.getOrDefault(false)

    fun unblock(context: Context, number: String) {
        runCatching { BlockedNumberContract.unblock(context, number) }
    }
}

package app.bitcall.telecom

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.CallLog
import android.telecom.TelecomManager
import app.bitcall.R
import app.bitcall.data.ContactsRepo
import app.bitcall.data.Phone
import app.bitcall.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Missed-call notifications. Android asks the default phone app to post these (and to clear them),
 * so without this receiver there'd be no "Missed call" notification at all.
 */
class MissedCallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TelecomManager.ACTION_SHOW_MISSED_CALLS_NOTIFICATION) return
        val count = intent.getIntExtra(TelecomManager.EXTRA_NOTIFICATION_COUNT, 0)
        // Only the notification: telling Telecom "seen" here makes it send this very broadcast again, forever.
        if (count <= 0) { MissedCalls.dismiss(context); return }
        val number = intent.getStringExtra(TelecomManager.EXTRA_NOTIFICATION_PHONE_NUMBER)
        val app = context.applicationContext
        val pending = goAsync()
        MissedCalls.io.launch { try { MissedCalls.show(app, count, number) } finally { pending?.finish() } }
    }
}

object MissedCalls {
    const val CH_MISSED = "missed"
    const val CH_REMINDER = "reminders"
    private const val ID_MISSED = 20
    internal val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Looks the caller's name up: call off the main thread. */
    fun show(context: Context, count: Int, number: String?) {
        val name = ContactsRepo.lookup(context, number)?.name
        val who = name ?: number?.let(Phone::pretty) ?: "Unknown"
        val n = Notification.Builder(context, CH_MISSED)
            .setSmallIcon(R.drawable.ic_stat_call)
            .setContentTitle(if (count == 1) "Missed call" else "$count missed calls")
            .setContentText(if (count == 1) who else "Latest: $who")
            .setCategory(Notification.CATEGORY_MISSED_CALL)
            .setAutoCancel(true)
            .setContentIntent(openRecents(context))
        if (!number.isNullOrBlank()) {
            n.addAction(Notification.Action.Builder(null, "Call back", callIntent(context, number, 30)).build())
            n.addAction(Notification.Action.Builder(null, "Text", PendingIntent.getActivity(
                context, 31, Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", number, null)),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )).build())
            n.addAction(Notification.Action.Builder(null, "Remind me in 1 hr", PendingIntent.getBroadcast(
                context, 32,
                Intent(context, ReminderReceiver::class.java).setAction(ReminderReceiver.SNOOZE)
                    .putExtra(ReminderReceiver.NUMBER, number).putExtra(ReminderReceiver.NAME, who),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )).build())
        }
        runCatching { context.getSystemService(NotificationManager::class.java).notify(ID_MISSED, n.build()) }
    }

    /** Takes the notification down and nothing else. */
    fun dismiss(context: Context) = context.getSystemService(NotificationManager::class.java).cancel(ID_MISSED)

    /** Clear the notification and mark missed calls as seen (opening Recents does this). Safe on any thread. */
    fun cancel(context: Context) {
        dismiss(context)
        val app = context.applicationContext
        io.launch { markSeen(app) }
    }

    @android.annotation.SuppressLint("MissingPermission") // allowed for the default phone app, which Bitcall is
    internal fun markSeen(context: Context) {
        runCatching { context.getSystemService(TelecomManager::class.java).cancelMissedCallsNotification() }
        runCatching {
            context.contentResolver.update(
                CallLog.Calls.CONTENT_URI,
                ContentValues().apply { put(CallLog.Calls.NEW, 0); put(CallLog.Calls.IS_READ, 1) },
                "${CallLog.Calls.TYPE}=? AND ${CallLog.Calls.NEW}=1", arrayOf(CallLog.Calls.MISSED_TYPE.toString()),
            )
        }
    }

    fun openRecents(context: Context): PendingIntent = PendingIntent.getActivity(
        context, 33, Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_TAB, "RECENTS")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** Dials [number] (notification buttons can't place calls directly). */
    fun callIntent(context: Context, number: String, code: Int): PendingIntent = PendingIntent.getActivity(
        context, code, CallNumberActivity.intent(context, number),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}

/** "Call X back" reminders, set from a missed call or from Recents. */
class ReminderReceiver : BroadcastReceiver() {
    companion object {
        const val SNOOZE = "app.bitcall.REMIND_LATER"
        const val FIRE = "app.bitcall.REMIND_NOW"
        const val NUMBER = "number"
        const val NAME = "name"

        fun schedule(context: Context, number: String, name: String, inMinutes: Int) {
            val at = System.currentTimeMillis() + inMinutes * 60_000L
            val pi = PendingIntent.getBroadcast(
                context, number.hashCode(),
                // The address keeps reminders for different numbers apart even if their codes collide.
                Intent(context, ReminderReceiver::class.java).setAction(FIRE).setData(Uri.fromParts("tel", number, null)).putExtra(NUMBER, number).putExtra(NAME, name),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            // Inexact is fine for "about an hour", and needs no special alarm permission.
            context.getSystemService(AlarmManager::class.java).setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        val number = intent.getStringExtra(NUMBER) ?: return
        val name = intent.getStringExtra(NAME) ?: Phone.pretty(number)
        when (intent.action) {
            SNOOZE -> {
                schedule(context, number, name, 60)
                MissedCalls.dismiss(context)
                val app = context.applicationContext
                val pending = goAsync()
                MissedCalls.io.launch { try { MissedCalls.markSeen(app) } finally { pending?.finish() } }
            }
            FIRE -> {
                val n = Notification.Builder(context, MissedCalls.CH_REMINDER)
                    .setSmallIcon(R.drawable.ic_stat_call)
                    .setContentTitle("Call $name back")
                    .setContentText("You asked to be reminded.")
                    .setAutoCancel(true)
                    .setContentIntent(MissedCalls.callIntent(context, number, number.hashCode() + 1))
                    .addAction(Notification.Action.Builder(null, "Call now", MissedCalls.callIntent(context, number, number.hashCode() + 2)).build())
                    .build()
                runCatching { context.getSystemService(NotificationManager::class.java).notify(number.hashCode(), n) }
            }
        }
    }
}

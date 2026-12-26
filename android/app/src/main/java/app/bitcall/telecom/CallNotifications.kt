package app.bitcall.telecom

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Person
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.telecom.Call
import app.bitcall.R
import app.bitcall.data.Phone
import app.bitcall.data.Settings
import app.bitcall.ui.InCallActivity

object CallNotifications {
    const val CH_INCOMING = "incoming"
    // ★ favorites: allowed to show over phone Do Not Disturb (Android honours this once bitcall has DND access).
    const val CH_FAVORITE = "incoming_favorite"
    const val CH_ONGOING = "ongoing"
    const val CH_ASSIST = "assist"
    const val CH_RECORDER = "recorder"
    private const val ID_CALL = 1
    private const val ID_ASSIST = 2
    const val ID_RECORDER = 7
    /** Ringing calls get ids from here up, one each, so a second caller pops up as a new notification. */
    private const val ID_RINGING = 1000

    /** The app has just started, so no call is on screen yet: anything still showing is left over. */
    private fun cancelStale(nm: NotificationManager) = runCatching {
        nm.activeNotifications.map { it.id }
            .filter { it == ID_CALL || it == ID_ASSIST || it == ID_RECORDER || it in ID_RINGING until ID_RINGING + 1000 }
            .forEach(nm::cancel)
    }

    /** Called once, when the app starts. */
    fun createChannels(context: Context) {
        cancelStale(context.getSystemService(NotificationManager::class.java))
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannels(listOf(
            // Bitcall plays its own ringtone, so the incoming channel itself is silent.
            NotificationChannel(CH_INCOMING, "Incoming calls", NotificationManager.IMPORTANCE_HIGH).apply { setSound(null, null); enableVibration(false) },
            NotificationChannel(CH_ONGOING, "Ongoing calls", NotificationManager.IMPORTANCE_LOW),
            NotificationChannel(CH_ASSIST, "Call Assist alerts", NotificationManager.IMPORTANCE_HIGH),
            NotificationChannel(CH_RECORDER, "Call recording", NotificationManager.IMPORTANCE_LOW),
            NotificationChannel(MissedCalls.CH_MISSED, "Missed calls", NotificationManager.IMPORTANCE_DEFAULT),
            NotificationChannel(MissedCalls.CH_REMINDER, "Call-back reminders", NotificationManager.IMPORTANCE_HIGH),
        ))
    }

    private fun action(context: Context, action: String, code: Int) = PendingIntent.getBroadcast(
        context, code, Intent(context, CallActionReceiver::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    fun openCallScreen(context: Context): PendingIntent = PendingIntent.getActivity(
        context, 0, Intent(context, InCallActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** Silent like CH_INCOMING (bitcall rings itself) but may bypass phone DND. Re-sent each time so
     *  the bypass turns on as soon as DND access is granted. */
    fun favoriteChannel(context: Context): String {
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CH_FAVORITE, "Incoming calls from ★ favorites", NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(null, null); enableVibration(false); setBypassDnd(true)
            }
        )
        return CH_FAVORITE
    }

    private class Ringing(val id: Int, var channel: String)
    private val ringing = LinkedHashMap<Call, Ringing>()
    private var nextId = 0
    /** What each id shows now, so an unchanged call isn't posted again (Android limits how often). */
    private val shown = HashMap<Int, Any>()
    /** The ringing call's notification as last posted, for the service that keeps the ringtone audible. */
    private var ringingNow: Pair<Int, Notification>? = null
    fun ringingNotification(): Pair<Int, Notification>? = ringingNow?.takeIf { it.first in shown }

    /**
     * Makes the notifications match the calls: one "ongoing" for [current], one for the [incoming]
     * call. Main thread only.
     */
    fun sync(context: Context, current: CallUi?, incoming: CallUi?) {
        val nm = context.getSystemService(NotificationManager::class.java)
        ringing.keys.filter { it !== incoming?.call }.forEach { c -> ringing.remove(c)?.let { nm.cancel(it.id); shown.remove(it.id) } }
        if (current == null) { nm.cancel(ID_CALL); shown.remove(ID_CALL) }
        else post(nm, ID_CALL, look(current)) { ongoing(context, current) }
        if (incoming == null) return
        val channel = incomingChannel(context, incoming)
        val r = ringing.getOrPut(incoming.call) { Ringing(ID_RINGING + nextId++ % 1000, channel) }
        if (r.channel != channel) { // now known to be a favorite: post afresh so it may pass DND
            nm.cancel(r.id); shown.remove(r.id); r.channel = channel
        }
        post(nm, r.id, look(incoming)) { plain -> incoming(context, incoming, channel, callStyle = !plain) }
    }

    private fun look(ui: CallUi): Any = listOf(ui.name, ui.number, ui.starred, ui.state, ui.enemy, ui.connectTime)

    private fun post(nm: NotificationManager, id: Int, look: Any, build: (plain: Boolean) -> Notification) {
        if (shown[id] == look) return
        fun send(n: Notification) { nm.notify(id, n); if (id >= ID_RINGING) ringingNow = id to n }
        runCatching { send(build(false)) }
            .recoverCatching { send(build(true)) } // some phones refuse the call style
            .onSuccess { shown[id] = look }
    }

    private fun incomingChannel(context: Context, ui: CallUi) =
        if (ui.starred && Settings.now.dndAllowFavorites) favoriteChannel(context) else CH_INCOMING

    /**
     * True when Android won't open the call screen from the notification: notifications are off, the
     * channel is off, or (Android 14+) full-screen notifications aren't allowed.
     */
    fun cannotOpenCallScreen(context: Context, ui: CallUi): Boolean {
        val nm = context.getSystemService(NotificationManager::class.java)
        if (!nm.areNotificationsEnabled()) return true
        if (Build.VERSION.SDK_INT >= 34 && !nm.canUseFullScreenIntent()) return true
        return nm.getNotificationChannel(incomingChannel(context, ui))?.importance == NotificationManager.IMPORTANCE_NONE
    }

    private fun who(ui: CallUi) = ui.name ?: Phone.pretty(ui.number)

    private fun base(context: Context, ui: CallUi, channel: String) = Notification.Builder(context, channel)
        .setSmallIcon(R.drawable.ic_stat_call)
        // Who's calling, so the phone's own DND rules ("starred contacts") can match the call too.
        .addPerson(Person.Builder().setName(ui.name ?: ui.number).setUri("tel:" + ui.number).build())
        .setContentTitle(who(ui))
        .setCategory(Notification.CATEGORY_CALL)
        .setOngoing(true)
        .setContentIntent(openCallScreen(context))

    private fun ongoing(context: Context, ui: CallUi): Notification = base(context, ui, CH_ONGOING)
        .setContentText(if (ui.state == Call.STATE_HOLDING) "On hold" else "Ongoing call")
        .apply { if (ui.connectTime > 0) setUsesChronometer(true).setWhen(ui.connectTime) }
        .addAction(Notification.Action.Builder(null, "Hang up", action(context, CallActionReceiver.HANGUP, 3)).build())
        .build()

    private fun incoming(context: Context, ui: CallUi, channel: String, callStyle: Boolean): Notification {
        val b = base(context, ui, channel)
            .setContentText(if (ui.enemy) "Likely spam" else "Incoming call")
            .setOnlyAlertOnce(true) // later updates (a photo, a name) don't pop up again
            .setFullScreenIntent(openCallScreen(context), true)
        val decline = action(context, CallActionReceiver.DECLINE, 1)
        // Answer opens the call screen directly (Android 12+ blocks receiver→activity trampolines).
        val answer = PendingIntent.getActivity(
            context, 2,
            Intent(context, InCallActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(InCallActivity.EXTRA_ANSWER, true),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        if (Build.VERSION.SDK_INT >= 31 && callStyle) {
            // Android 12+ call style: caller's name big, red/green Decline and Answer buttons.
            val person = Person.Builder().setName(who(ui)).setUri("tel:" + ui.number).setImportant(ui.starred).build()
            b.setStyle(Notification.CallStyle.forIncomingCall(person, decline, answer))
        } else {
            b.addAction(Notification.Action.Builder(null, "Decline", decline).build())
            b.addAction(Notification.Action.Builder(null, "Answer", answer).build())
        }
        return b.build()
    }

    fun humanOnLine(context: Context) {
        val n = Notification.Builder(context, CH_ASSIST)
            .setSmallIcon(R.drawable.ic_stat_call)
            .setContentTitle("Someone's on the line!")
            .setContentText("Hold for Me heard a person. Tap to jump back in.")
            .setAutoCancel(true)
            .setContentIntent(openCallScreen(context))
            .build()
        runCatching { context.getSystemService(NotificationManager::class.java).notify(ID_ASSIST, n) }
    }

    fun cancel(context: Context) {
        sync(context, null, null)
        context.getSystemService(NotificationManager::class.java).cancel(ID_ASSIST)
    }
}

class CallActionReceiver : BroadcastReceiver() {
    companion object {
        const val DECLINE = "app.bitcall.DECLINE"
        const val HANGUP = "app.bitcall.HANGUP"
    }

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            // Decline is for the call that's ringing, never for the one you're talking on.
            DECLINE -> CallManager.declineRinging()
            HANGUP -> CallManager.hangup()
        }
    }
}

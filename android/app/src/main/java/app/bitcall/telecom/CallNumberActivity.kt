package app.bitcall.telecom

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import app.bitcall.data.Phone

/**
 * Invisible: places one call and closes. Notifications, reminders, the widget and home-screen
 * shortcuts use it. Not exported, so no other app can make Bitcall dial a number by itself.
 */
class CallNumberActivity : Activity() {
    companion object {
        private const val ACTION = "app.bitcall.PLACE_CALL"

        /** The number is the intent's address, so two numbers never share one PendingIntent. */
        fun intent(context: Context, number: String): Intent =
            Intent(context, CallNumberActivity::class.java).setAction(ACTION)
                .setData(Uri.fromParts("tel", number, null))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Only on a fresh start: being recreated must never dial again.
        if (savedInstanceState == null) intent?.data?.schemeSpecificPart?.let { Phone.call(this, it) }
        finish()
    }
}

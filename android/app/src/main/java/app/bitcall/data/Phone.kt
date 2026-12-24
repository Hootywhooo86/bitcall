package app.bitcall.data

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.telecom.TelecomManager
import android.telephony.PhoneNumberUtils
import android.widget.Toast
import app.bitcall.telecom.CallManager
import java.util.Locale

object Phone {
    /** Stable key for matching numbers across formats: last 10 digits. */
    fun key(number: String?): String =
        number.orEmpty().filter { it.isDigit() }.takeLast(10)

    fun pretty(number: String?): String {
        if (number.isNullOrBlank()) return "Unknown"
        return PhoneNumberUtils.formatNumber(number, Locale.getDefault().country) ?: number
    }

    fun isSpam(number: String?): Boolean =
        !Emergency.neverSpam(number) && key(number).let { it.isNotEmpty() && it in Settings.now.spamNumbers }

    /**
     * Places a call. Returns false only if nothing could be started (the user has been told why).
     * Without the Phone permission the phone's own dialer opens with the number filled in.
     */
    fun call(context: Context, number: String, speaker: Boolean = false): Boolean {
        if (number.isBlank()) return false
        val voicemail = number == "voicemail"
        val emergency = Emergency.isNumber(context, number)
        val uri = if (voicemail) Uri.fromParts("voicemail", "", null)
        else Uri.fromParts("tel", if (emergency) number else assisted(context, number), null)
        if (emergency) Emergency.markCall(context)
        if (speaker) CallManager.speakerOnConnect = true
        // An emergency number is always tried: Android may allow it even without the permission.
        if (emergency || context.checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED) {
            val placed = runCatching {
                @Suppress("MissingPermission")
                context.getSystemService(TelecomManager::class.java).placeCall(uri, Bundle())
            }.isSuccess
            if (placed) return true
        }
        CallManager.speakerOnConnect = false
        val opened = runCatching {
            // Bitcall answers ACTION_DIAL too, so name the phone's own dialer.
            val system = context.getSystemService(TelecomManager::class.java).systemDialerPackage
                ?.takeIf { it != context.packageName } ?: error("no system dialer")
            context.startActivity(Intent(Intent.ACTION_DIAL, uri).setPackage(system).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.isSuccess
        say(context, if (opened) "Bitcall can't call without the Phone permission. Tap call here instead."
        else "Can't call. Allow the Phone permission for Bitcall in Android settings.")
        return opened
    }

    private fun say(context: Context, text: String) {
        val app = context.applicationContext
        Handler(Looper.getMainLooper()).post { Toast.makeText(app, text, Toast.LENGTH_LONG).show() }
    }

    private val T9 = mapOf(
        'a' to '2', 'b' to '2', 'c' to '2', 'd' to '3', 'e' to '3', 'f' to '3',
        'g' to '4', 'h' to '4', 'i' to '4', 'j' to '5', 'k' to '5', 'l' to '5',
        'm' to '6', 'n' to '6', 'o' to '6', 'p' to '7', 'q' to '7', 'r' to '7', 's' to '7',
        't' to '8', 'u' to '8', 'v' to '8', 'w' to '9', 'x' to '9', 'y' to '9', 'z' to '9',
    )

    fun t9(name: String): String =
        name.lowercase().map { T9[it] ?: if (it.isDigit()) it else ' ' }.joinToString("")

    /** T9 match: typed digits start any word of the name, or appear in the number. */
    fun t9Matches(digits: String, name: String, number: String): Boolean {
        if (digits.isEmpty()) return false
        if (number.filter { it.isDigit() }.contains(digits)) return true
        val words = t9(name).split(' ').filter { it.isNotEmpty() }
        return words.any { it.startsWith(digits) } || t9(name).replace(" ", "").startsWith(digits)
    }

    /**
     * Assisted dialing: while roaming outside Canada/US, a 10-digit home number gets +1 so it
     * still connects (the way Google's dialer does it).
     */
    fun assisted(context: Context, number: String): String {
        if (!Settings.now.assistedDialing || number.startsWith("+") || number.startsWith("*") || number.startsWith("#")) return number
        val digits = number.filter { it.isDigit() }
        if (digits.length != 10) return number
        val tm = context.getSystemService(android.telephony.TelephonyManager::class.java) ?: return number
        val home = tm.simCountryIso.lowercase()
        val here = tm.networkCountryIso.lowercase()
        return if (home in setOf("ca", "us") && here.isNotEmpty() && here !in setOf("ca", "us")) "+1$digits" else number
    }
}

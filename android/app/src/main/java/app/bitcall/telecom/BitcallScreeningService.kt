package app.bitcall.telecom

import android.telecom.Call
import android.telecom.CallScreeningService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Android's official call-screening hook. Runs before the phone rings: rejects flagged spam,
 * silences unknown callers / quiet-hours calls. The decision is re-used when the call arrives.
 *
 * Android gives up after about 5 seconds, so this always answers well before that; if looking the
 * caller up is slow, the call is let through.
 */
class BitcallScreeningService : CallScreeningService() {
    private companion object {
        const val LIMIT_MS = 2_500L
        // Outlives the service, so the answer is sent even if Android unbinds early.
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }

    override fun onScreenCall(details: Call.Details) {
        if (details.callDirection != Call.Details.DIRECTION_INCOMING) {
            respondToCall(details, CallResponse.Builder().build())
            return
        }
        val work = scope.async { runCatching { CallPolicy.resolve(applicationContext, details) }.getOrNull() }
        scope.launch {
            // await() with a limit: a stuck contacts query can't be interrupted, only walked away from.
            val d = (withTimeoutOrNull(LIMIT_MS) { work.await() } ?: CallPolicy.UNKNOWN_CALLER).decision
            runCatching {
                respondToCall(
                    details,
                    CallResponse.Builder()
                        .setDisallowCall(d.reject)
                        .setRejectCall(d.reject)
                        .setSkipCallLog(false)
                        .setSkipNotification(d.reject)
                        .setSilenceCall(d.silence)
                        .build(),
                )
            }
        }
    }
}

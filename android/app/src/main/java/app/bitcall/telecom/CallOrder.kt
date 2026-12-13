package app.bitcall.telecom

import android.telecom.Call

/** Which call the screen focuses on when there's more than one. Pure, so it's unit-tested. */
object CallOrder {
    private val rank = mapOf(
        Call.STATE_ACTIVE to 0,
        Call.STATE_DIALING to 1, Call.STATE_CONNECTING to 1, Call.STATE_NEW to 1,
        Call.STATE_SELECT_PHONE_ACCOUNT to 1, Call.STATE_PULLING_CALL to 1,
        Call.STATE_RINGING to 2,
        Call.STATE_HOLDING to 3,
        Call.STATE_DISCONNECTING to 4,
    )

    fun primary(calls: List<CallUi>): CallUi? =
        calls.filter { it.state != Call.STATE_DISCONNECTED }.minByOrNull { rank[it.state] ?: 5 }

    /** A call ringing in while another call is the focus: call waiting. */
    fun waiting(calls: List<CallUi>): CallUi? {
        val p = primary(calls) ?: return null
        return calls.firstOrNull { it.state == Call.STATE_RINGING && it.call !== p.call }
    }

    /** The other call that's on hold, for the swap strip. */
    fun held(calls: List<CallUi>): CallUi? {
        val p = primary(calls) ?: return null
        return calls.firstOrNull { it.state == Call.STATE_HOLDING && it.call !== p.call }
    }
}

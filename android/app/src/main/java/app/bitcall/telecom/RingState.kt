package app.bitcall.telecom

/** What an incoming call should sound like right now. Pure, so it's unit-tested. */
enum class RingMode {
    NONE,
    /** The full ringtone. */
    RING,
    /** You're already on a call: a soft double beep. */
    BEEP;

    companion object {
        /**
         * [silenced]: you tapped Mute (or pressed a volume key), or a rule silenced the caller.
         * [busy]: any other call is going on, on hold, being dialled or just hanging up. Once that
         * call is gone the caller still waiting gets the real ringtone.
         */
        fun of(ringing: Boolean, silenced: Boolean, busy: Boolean): RingMode = when {
            !ringing || silenced -> NONE
            busy -> BEEP
            else -> RING
        }
    }
}

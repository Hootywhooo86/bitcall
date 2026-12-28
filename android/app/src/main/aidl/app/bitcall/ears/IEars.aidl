package app.bitcall.ears;

/** Bitcall's helper that runs with Shizuku's permission and hands over the sound of the call. */
interface IEars {
    /** Starts writing the call to [sound]. Returns "" when it's running, else what went wrong. */
    String start(int mode, in ParcelFileDescriptor sound) = 1;
    void stop() = 2;
    /** Shizuku calls this number to end the helper. */
    void destroy() = 16777114;
}

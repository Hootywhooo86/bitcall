package app.bitcall.telecom

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Turns the screen off while the phone is held to your ear during a call, so your cheek can't
 * press buttons — the same thing the stock dialer does. Uses Android's proximity screen-off wake
 * lock; on phones without it, reports [near] so the call screen can block touches itself.
 */
class ProximityGuard(context: Context) : SensorEventListener {
    private val power = context.getSystemService(PowerManager::class.java)
    private val lock: PowerManager.WakeLock? =
        if (power.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK))
            power.newWakeLock(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, "bitcall:proximity").apply { setReferenceCounted(false) }
        else null
    private val sensors = context.getSystemService(SensorManager::class.java)
    private val sensor: Sensor? = if (lock == null) sensors.getDefaultSensor(Sensor.TYPE_PROXIMITY) else null

    private val _near = MutableStateFlow(false)
    /** Only used on phones without the wake lock: true while something covers the sensor. */
    val near: StateFlow<Boolean> = _near

    private val main = Handler(Looper.getMainLooper())
    private val renew = Runnable { apply() }

    private var wanted = false
    private var visible = true
    private var listening = false

    /** Call with true while the call is on the earpiece and nothing on screen needs touch. */
    fun want(on: Boolean) {
        wanted = on
        apply()
    }

    /** Pause/resume with the screen (onStop/onStart). */
    fun active(visible: Boolean) {
        this.visible = visible
        if (visible) apply() else release()
    }

    private fun apply() {
        if (!wanted || !visible) { release(); return }
        if (lock != null) {
            // Expires by itself after an hour as a safety net; long calls renew it in good time.
            lock.acquire(HOLD_MS)
            main.removeCallbacks(renew)
            main.postDelayed(renew, RENEW_MS)
        } else if (sensor != null && !listening) {
            listening = sensors.registerListener(this, sensor, SensorManager.SENSOR_DELAY_NORMAL)
        }
    }

    fun release() {
        main.removeCallbacks(renew)
        // Wait until the phone leaves the ear, so the screen doesn't flash on against your cheek.
        if (lock?.isHeld == true) lock.release(PowerManager.RELEASE_FLAG_WAIT_FOR_NO_PROXIMITY)
        if (listening) { sensors.unregisterListener(this); listening = false }
        _near.value = false
    }

    override fun onSensorChanged(event: SensorEvent) {
        val max = event.sensor.maximumRange
        _near.value = event.values[0] < max.coerceAtMost(5f)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    private companion object {
        const val HOLD_MS = 60 * 60 * 1000L
        const val RENEW_MS = 50 * 60 * 1000L
    }
}

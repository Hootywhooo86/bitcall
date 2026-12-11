package app.bitcall.telecom

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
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
            power.newWakeLock(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, "bitcall:proximity")
        else null
    private val sensors = context.getSystemService(SensorManager::class.java)
    private val sensor: Sensor? = if (lock == null) sensors.getDefaultSensor(Sensor.TYPE_PROXIMITY) else null

    private val _near = MutableStateFlow(false)
    /** Only used on phones without the wake lock: true while something covers the sensor. */
    val near: StateFlow<Boolean> = _near

    private var wanted = false
    private var listening = false

    /** Call with true while the call is on the earpiece and nothing on screen needs touch. */
    fun want(on: Boolean) {
        wanted = on
        apply()
    }

    /** Pause/resume with the screen (onStop/onStart). */
    fun active(visible: Boolean) {
        if (visible) apply() else release()
    }

    private fun apply() {
        if (!wanted) { release(); return }
        if (lock != null) {
            if (!lock.isHeld) lock.acquire(60 * 60 * 1000L) // auto-releases after an hour as a safety net
        } else if (sensor != null && !listening) {
            listening = sensors.registerListener(this, sensor, SensorManager.SENSOR_DELAY_NORMAL)
        }
    }

    fun release() {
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
}

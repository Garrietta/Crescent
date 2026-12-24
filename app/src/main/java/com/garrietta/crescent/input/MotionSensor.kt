package com.garrietta.crescent.input

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import java.util.Arrays
import kotlin.math.acos
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Watches how the phone moves in the hand while somebody types, and only then: it starts with a
 * key and stops when none has come for a while. Reaching for a hard key makes the phone twist
 * toward the thumb and tilt away from its usual grip; both are measured around each tap and
 * turned into one "strain" number.
 */
class MotionSensor(context: Context) : SensorEventListener {
    private val sm: SensorManager? = context.getSystemService(SensorManager::class.java)
    private val gyro: Sensor? = sm?.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    private val gravity: Sensor? = sm?.getDefaultSensor(Sensor.TYPE_GRAVITY)
        ?: sm?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

    private val n = 512
    private val gT = LongArray(n)
    private val gMag = FloatArray(n)
    private var gHead = 0
    private var gCount = 0
    private val base = FloatArray(n)

    private val aT = LongArray(n)
    private val ax = FloatArray(n)
    private val ay = FloatArray(n)
    private val az = FloatArray(n)
    private var aHead = 0
    private var aCount = 0

    /** Slow-moving average of gravity: the user's "home grip" orientation. */
    private val home = FloatArray(3)
    private var homeValid = false
    private var running = false
    private var lastKey = 0L

    /** Whether anything wants to know: learning is on, or a typing test is running. */
    var wanted = false
        set(v) {
            field = v
            if (!v) stop()
        }

    /** A key was touched, or is about to be. */
    fun wake() {
        if (!wanted || sm == null) return
        lastKey = SystemClock.elapsedRealtimeNanos()
        if (running) return
        running = true
        gyro?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        gravity?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
    }

    fun stop() {
        if (!running) return
        running = false
        sm?.unregisterListener(this)
        gCount = 0
        aCount = 0
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    override fun onSensorChanged(e: SensorEvent) {
        if (e.timestamp - lastKey > IDLE_NS) {
            stop()
            return
        }
        when (e.sensor.type) {
            Sensor.TYPE_GYROSCOPE -> {
                val v = e.values
                gT[gHead] = e.timestamp
                gMag[gHead] = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2])
                gHead = (gHead + 1) % n
                if (gCount < n) gCount++
            }
            else -> {
                val v = e.values
                aT[aHead] = e.timestamp
                ax[aHead] = v[0]; ay[aHead] = v[1]; az[aHead] = v[2]
                aHead = (aHead + 1) % n
                if (aCount < n) aCount++
                if (!homeValid) {
                    home[0] = v[0]; home[1] = v[1]; home[2] = v[2]
                    homeValid = true
                } else {
                    val k = 0.004f // ~5 s time constant at 50 Hz
                    home[0] += k * (v[0] - home[0]); home[1] += k * (v[1] - home[1]); home[2] += k * (v[2] - home[2])
                }
            }
        }
    }

    /**
     * Strain around a tap that happened at [tapNs] (elapsedRealtimeNanos).
     * Call ~120 ms after the tap so the reaction is captured. NaN if no sensors.
     */
    fun strainAt(tapNs: Long): Double {
        if (!running || (gCount < 10 && aCount < 10)) return Double.NaN
        var jolt = 0.0
        if (gCount >= 10) {
            // baseline: median twist rate in the 2 s before the tap
            var quiet = 0
            var peak = 0.0
            var samples = 0
            for (i in 0 until gCount) {
                val idx = (gHead - 1 - i + n) % n
                val dt = gT[idx] - tapNs
                if (dt in -2_000_000_000L..-300_000_000L) base[quiet++] = gMag[idx]
                if (dt in -250_000_000L..100_000_000L) {
                    peak += gMag[idx]
                    samples++
                }
            }
            if (samples > 0) {
                Arrays.sort(base, 0, quiet)
                val b = if (quiet == 0) 0f else base[quiet / 2]
                jolt = max(0.0, peak / samples - b) // rad/s above the resting jitter
            }
        }
        var tiltDeg = 0.0
        if (aCount >= 10 && homeValid) {
            var best = -1
            var bestDt = Long.MAX_VALUE
            for (i in 0 until aCount) {
                val idx = (aHead - 1 - i + n) % n
                val d = kotlin.math.abs(aT[idx] - (tapNs + 60_000_000L))
                if (d < bestDt) { bestDt = d; best = idx }
            }
            if (best >= 0) {
                val gx = ax[best]; val gy = ay[best]; val gz = az[best]
                val a = sqrt(gx * gx + gy * gy + gz * gz)
                val h = sqrt(home[0] * home[0] + home[1] * home[1] + home[2] * home[2])
                if (a > 1e-3f && h > 1e-3f) {
                    val c = ((gx * home[0] + gy * home[1] + gz * home[2]) / (a * h)).toDouble().coerceIn(-1.0, 1.0)
                    tiltDeg = Math.toDegrees(acos(c))
                }
            }
        }
        return jolt + 0.02 * tiltDeg + 0.02
    }

    private companion object {
        /** This long without a key and the sensors rest. */
        const val IDLE_NS = 12_000_000_000L
    }
}

package com.panel.launcher.data

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset

/**
 * How far the phone is tilted from the way you're holding it, -1…1 on each axis, smoothed.
 * The resting angle adapts slowly, so it only reacts to movement, not to how you hold the phone.
 * Uses the gravity sensor (no permission); only runs while the home screen is showing.
 */
class TiltSensor(context: Context) : SensorEventListener {
    private val sm = context.getSystemService(SensorManager::class.java)
    private val sensor: Sensor? = sm?.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: sm?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    val tilt = mutableStateOf(Offset.Zero)
    private var baseX = Float.NaN
    private var baseY = Float.NaN
    private var running = false

    fun start() {
        if (running || sensor == null) return
        running = true
        sm?.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME)
    }

    fun stop() {
        if (!running) return
        running = false
        sm?.unregisterListener(this)
        tilt.value = Offset.Zero
        baseX = Float.NaN
    }

    override fun onSensorChanged(e: SensorEvent) {
        val x = e.values[0] / SensorManager.GRAVITY_EARTH
        val y = e.values[1] / SensorManager.GRAVITY_EARTH
        if (baseX.isNaN()) { baseX = x; baseY = y }
        baseX += (x - baseX) * 0.015f
        baseY += (y - baseY) * 0.015f
        val tx = ((x - baseX) * 3.5f).coerceIn(-1f, 1f)
        val ty = ((y - baseY) * 3.5f).coerceIn(-1f, 1f)
        val old = tilt.value
        tilt.value = Offset(old.x + (tx - old.x) * 0.2f, old.y + (ty - old.y) * 0.2f)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}

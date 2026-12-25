// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import de.faserf.automation.AutomationRule
import de.faserf.automation.SensorGestureKind
import de.faserf.automation.TriggerSpec
import de.faserf.common.FaserfLogger
import kotlin.math.sqrt

/**
 * Event-driven hardware sensor trigger monitor with zero idle battery overhead:
 * registers Android sensor listeners only while at least one enabled rule needs them.
 */
internal object AutomationSensorMonitor : SensorEventListener {
    private const val TAG = "AutoSensorMon"
    private const val SHAKE_DEBOUNCE_MS = 1_500L

    @Volatile private var sensorManager: SensorManager? = null
    @Volatile private var activeKinds: Set<SensorGestureKind> = emptySet()
    @Volatile private var lastShakeMs: Long = 0L

    fun syncWithRules(context: Context, rules: List<AutomationRule>) {
        val needed = rules
            .filter { it.enabled }
            .flatMap { it.triggers }
            .filterIsInstance<TriggerSpec.SensorGesture>()
            .map { it.kind }
            .toSet()
        if (needed == activeKinds) return
        val sm = (context.applicationContext.getSystemService(Context.SENSOR_SERVICE) as? SensorManager) ?: return
        sensorManager = sm
        sm.unregisterListener(this)
        activeKinds = needed
        if (needed.isEmpty()) {
            FaserfLogger.d(TAG, "No sensor rules active — all sensor listeners unregistered")
            return
        }
        if (SensorGestureKind.SHAKE in needed || SensorGestureKind.FACE_DOWN in needed) {
            sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let {
                sm.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL)
            }
        }
        if (SensorGestureKind.PROXIMITY_NEAR in needed) {
            sm.getDefaultSensor(Sensor.TYPE_PROXIMITY)?.let {
                sm.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL)
            }
        }
        if (SensorGestureKind.LIGHT_LUX_BELOW in needed) {
            sm.getDefaultSensor(Sensor.TYPE_LIGHT)?.let {
                sm.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL)
            }
        }
        FaserfLogger.i(TAG, "Registered sensor listeners for $needed")
    }

    override fun onSensorChanged(event: SensorEvent?) {
        event ?: return
        when (event.sensor.type) {
            Sensor.TYPE_ACCELEROMETER -> {
                val x = event.values.getOrElse(0) { 0f }
                val y = event.values.getOrElse(1) { 0f }
                val z = event.values.getOrElse(2) { 0f }
                val g = sqrt(x * x + y * y + z * z) - SensorManager.GRAVITY_EARTH
                val now = System.currentTimeMillis()
                if (SensorGestureKind.SHAKE in activeKinds && g > 11f && now - lastShakeMs > SHAKE_DEBOUNCE_MS) {
                    lastShakeMs = now
                    AutomationRuntimeBridge.dispatchSensorGesture(SensorGestureKind.SHAKE, g)
                }
                if (SensorGestureKind.FACE_DOWN in activeKinds && z < -8.5f) {
                    AutomationRuntimeBridge.dispatchSensorGesture(SensorGestureKind.FACE_DOWN, -z)
                }
            }
            Sensor.TYPE_PROXIMITY -> {
                val d = event.values.getOrElse(0) { 5f }
                if (SensorGestureKind.PROXIMITY_NEAR in activeKinds && d < 1f) {
                    AutomationRuntimeBridge.dispatchSensorGesture(SensorGestureKind.PROXIMITY_NEAR, d)
                }
            }
            Sensor.TYPE_LIGHT -> {
                val lux = event.values.getOrElse(0) { 100f }
                if (SensorGestureKind.LIGHT_LUX_BELOW in activeKinds) {
                    AutomationRuntimeBridge.dispatchSensorGesture(SensorGestureKind.LIGHT_LUX_BELOW, lux)
                }
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}

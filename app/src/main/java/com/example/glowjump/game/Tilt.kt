package com.example.glowjump.game

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sqrt

/** How much of each new sensor reading is blended into the filtered gravity vector. */
private const val Smoothing = 0.22f

/**
 * Streams the device tilt as a steering value in `-1..1`: negative steers left, positive steers
 * right, zero is level.
 *
 * The gravity sensor is used when the device has one, otherwise the raw accelerometer is
 * low-pass filtered. Devices without either report zero, and the touch controls take over.
 */
@Composable
fun rememberTiltInput(): State<Float> {
    val context = LocalContext.current
    val tilt = remember { mutableFloatStateOf(0f) }

    DisposableEffect(context) {
        val manager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val sensor = manager?.let {
            it.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: it.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        }
        val listener = object : SensorEventListener {
            private var x = 0f
            private var y = 0f
            private var z = 0f
            private var primed = false

            override fun onSensorChanged(event: SensorEvent) {
                val values = event.values
                if (!primed) {
                    x = values[0]
                    y = values[1]
                    z = values[2]
                    primed = true
                } else {
                    x += (values[0] - x) * Smoothing
                    y += (values[1] - y) * Smoothing
                    z += (values[2] - z) * Smoothing
                }
                tilt.floatValue = rollToInput(x, y, z)
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        if (manager != null && sensor != null) {
            manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_GAME)
        }
        onDispose { manager?.unregisterListener(listener) }
    }
    return tilt
}

/**
 * Turns a gravity vector in the device frame into a steering value.
 *
 * The device frame has `x` pointing to the right edge, `y` to the top edge and `z` out of the
 * screen. Rolling the phone clockwise, so its right edge dips, swings the reaction to gravity
 * towards `-x`, which is why the roll angle is measured from `-x`. Holding the phone upright in
 * portrait therefore steers by how far it is rolled away from vertical.
 */
internal fun rollToInput(x: Float, y: Float, z: Float): Float {
    val roll = Math.toDegrees(atan2(-x.toDouble(), sqrt(y * y + z * z).toDouble())).toFloat()
    val span = Tuning.TiltFullDeflectionDeg - Tuning.TiltDeadZoneDeg
    val strength =
        ((abs(roll) - Tuning.TiltDeadZoneDeg) / span).coerceIn(0f, 1f).pow(1.25f)
    return sign(roll) * strength
}

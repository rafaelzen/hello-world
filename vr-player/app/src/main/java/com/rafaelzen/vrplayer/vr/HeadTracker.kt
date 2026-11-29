package com.rafaelzen.vrplayer.vr

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Surface

/**
 * Turns the fused rotation sensor into a view rotation for a Y-up scene whose "forward" is -Z.
 * Without a usable sensor the matrix stays at identity and the view is driven by touch only.
 */
class HeadTracker(context: Context, private val displayRotation: () -> Int) : SensorEventListener {
    private val manager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val sensor: Sensor? = manager.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
        ?: manager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)

    private val raw = FloatArray(16)
    private val remapped = FloatArray(16)
    private val lock = Any()
    private var view = Mat4.identity()

    val available: Boolean get() = sensor != null

    /** True once the first reading has arrived; before that the view matrix is meaningless. */
    @Volatile var hasData = false
        private set

    fun start() {
        sensor?.let { manager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
    }

    fun stop() = manager.unregisterListener(this)

    /** World-to-eye rotation (column-major). */
    fun viewMatrix(): FloatArray = synchronized(lock) { view.copyOf() }

    override fun onSensorChanged(event: SensorEvent) {
        SensorManager.getRotationMatrixFromVector(raw, event.values)
        val (x, y) = when (displayRotation()) {
            Surface.ROTATION_90 -> SensorManager.AXIS_Y to SensorManager.AXIS_MINUS_X
            Surface.ROTATION_180 -> SensorManager.AXIS_MINUS_X to SensorManager.AXIS_MINUS_Y
            Surface.ROTATION_270 -> SensorManager.AXIS_MINUS_Y to SensorManager.AXIS_X
            else -> SensorManager.AXIS_X to SensorManager.AXIS_Y
        }
        SensorManager.remapCoordinateSystem(raw, x, y, remapped)
        // The sensor matrix is row-major screen->world; read as column-major it is world->screen,
        // which is exactly a GL view rotation. The sensor world is Z-up, the scene is Y-up.
        val m = Mat4.mul(remapped, Mat4.rotationX(90f))
        synchronized(lock) { view = m }
        hasData = true
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}

package com.scrcpy.remote.wear

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import android.view.MotionEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import kotlin.math.abs

/** True once something has been so for [holdMs], and false as soon as it no longer is. */
internal class Lasting(private val holdMs: Long) {
    private var since: Long? = null

    fun update(isSo: Boolean, now: Long): Boolean {
        val start = if (isSo) since ?: now else null
        since = start
        return start != null && now - start >= holdMs
    }
}

/**
 * Notices that nobody can be looking at the watch: the arm hangs down, or a sleeve covers the
 * screen. Touches are then ignored, and a page that keeps the screen on lets it go off. Not for the
 * mirrored screen or video, which are also watched with the arm in other places.
 */
internal class WristGuard(context: Context) : SensorEventListener {
    private val sensors: SensorManager? = context.getSystemService(SensorManager::class.java)
    private val hanging = Lasting(LOWERED_AFTER_MS)
    private val dark = Lasting(COVERED_AFTER_MS)
    private var light = Float.MAX_VALUE
    private var ignoresGesture = false

    var lowered by mutableStateOf(false)
        private set

    /** A dark room looks the same as a sleeve, so this only lets the screen go off as usual. */
    private var covered by mutableStateOf(false)

    val mayKeepScreenOn: Boolean get() = !lowered && !covered

    fun start() {
        val sensors = sensors ?: return
        val gravity = sensors.getDefaultSensor(Sensor.TYPE_GRAVITY)
            ?: sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            ?: return
        sensors.registerListener(this, gravity, SensorManager.SENSOR_DELAY_NORMAL)
        sensors.getDefaultSensor(Sensor.TYPE_LIGHT)
            ?.let { sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL) }
    }

    fun stop() {
        sensors?.unregisterListener(this)
        light = Float.MAX_VALUE
        update(sideways = 0f)
    }

    override fun onSensorChanged(event: SensorEvent) {
        // The light only reports its changes; gravity comes all the time and drives both.
        if (event.sensor.type == Sensor.TYPE_LIGHT) light = event.values[0] else update(event.values[0])
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    /** [sideways]: gravity along the forearm, all of it when the arm hangs down. */
    private fun update(sideways: Float) {
        val now = SystemClock.elapsedRealtime()
        // Coming back takes a clearer move than staying there, so that it does not flicker.
        lowered = hanging.update(abs(sideways) >= if (lowered) RAISED_BELOW else LOWERED_FROM, now)
        covered = dark.update(light < DARK_LUX, now)
    }

    /** True for a touch to be dropped. A gesture under way goes on, or its finger would stay down. */
    fun ignores(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) ignoresGesture = lowered
        return ignoresGesture
    }

    private companion object {
        /** In m/s2, out of 9.8. */
        const val LOWERED_FROM = 7.5f
        const val RAISED_BELOW = 6f
        const val LOWERED_AFTER_MS = 600L
        const val DARK_LUX = 1f
        const val COVERED_AFTER_MS = 8_000L
    }
}

internal val LocalWristGuard = staticCompositionLocalOf<WristGuard?> { null }

/** Hides [content] while touches are ignored, and says how to get it back. */
@Composable
internal fun WristGuarded(guard: WristGuard, content: @Composable () -> Unit) {
    MaterialTheme {
        CompositionLocalProvider(LocalWristGuard provides guard, content = content)
        if (guard.lowered) LoweredCover()
    }
}

@Composable
private fun LoweredCover() {
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        Text(
            stringResource(R.string.remote_raise_wrist),
            modifier = Modifier.padding(horizontal = 24.dp),
            style = MaterialTheme.typography.caption1,
            color = Color.Gray,
            textAlign = TextAlign.Center,
        )
    }
}

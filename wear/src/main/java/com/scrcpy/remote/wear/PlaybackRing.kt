package com.scrcpy.remote.wear

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material.MaterialTheme
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

/** Geometry of the progress around the screen. Fractions start at the top and go clockwise. */
internal object Ring {
    fun fractionAt(x: Float, y: Float): Float {
        val turn = (atan2(x, -y) / (2 * PI)).toFloat()
        return if (turn < 0) turn + 1f else turn
    }

    /** A finger that passes the top stays at the end it came from instead of jumping to the other. */
    fun follow(from: Float, to: Float): Float = when {
        abs(to - from) <= 0.5f -> to
        from > 0.5f -> 1f
        else -> 0f
    }

    /** True when a touch at [x], [y] from the middle is on the handle of a ring of that [radius]. */
    fun isOnHandle(x: Float, y: Float, radius: Float, fraction: Float, reach: Float): Boolean {
        val angle = 2 * PI * fraction
        val handleX = radius * sin(angle).toFloat()
        val handleY = -radius * cos(angle).toFloat()
        return hypot(x - handleX, y - handleY) <= reach && hypot(x, y) >= radius * 0.75f
    }
}

/** [fraction] of the song that was played. The handle only shows when it can be dragged. */
@Composable
internal fun ProgressRing(fraction: Float, seekable: Boolean, dragged: Boolean) {
    val track = MaterialTheme.colors.surface
    val color = MaterialTheme.colors.primary
    Canvas(Modifier.fillMaxSize()) {
        val inset = RING_INSET.toPx()
        val stroke = (if (dragged) 8.dp else 4.dp).toPx()
        val side = min(size.width, size.height) - 2 * inset
        val topLeft = Offset((size.width - side) / 2, (size.height - side) / 2)
        val arc = Size(side, side)
        drawArc(track, 0f, 360f, false, topLeft, arc, style = Stroke(4.dp.toPx()))
        drawArc(color, -90f, 360f * fraction, false, topLeft, arc, style = Stroke(stroke, cap = StrokeCap.Round))
        if (seekable) {
            val angle = 2 * PI * fraction
            val handle = Offset(
                center.x + side / 2 * sin(angle).toFloat(),
                center.y - side / 2 * cos(angle).toFloat(),
            )
            drawCircle(Color.White, (if (dragged) 8.dp else 5.5.dp).toPx(), handle)
        }
    }
}

/** The volume, from the bottom left to the top left just inside the progress. */
@Composable
internal fun VolumeArc(fraction: Float) {
    val track = MaterialTheme.colors.surface
    val color = MaterialTheme.colors.onBackground
    Canvas(Modifier.fillMaxSize()) {
        val inset = VOLUME_INSET.toPx()
        val side = min(size.width, size.height) - 2 * inset
        val topLeft = Offset((size.width - side) / 2, (size.height - side) / 2)
        val arc = Size(side, side)
        // Keeps the bar readable over a long title.
        drawArc(Color.Black, VOLUME_START, VOLUME_SWEEP, false, topLeft, arc, style = Stroke(12.dp.toPx(), cap = StrokeCap.Round))
        val stroke = Stroke(6.dp.toPx(), cap = StrokeCap.Round)
        drawArc(track, VOLUME_START, VOLUME_SWEEP, false, topLeft, arc, style = stroke)
        if (fraction > 0f) {
            drawArc(color, VOLUME_START, VOLUME_SWEEP * fraction.coerceAtMost(1f), false, topLeft, arc, style = stroke)
        }
    }
}

/**
 * Dragging the handle moves in the song, and swiping up anywhere else leaves for the home page.
 * Followed before the buttons get the touch, so that a tap still reaches the one under the finger.
 */
@Composable
internal fun Modifier.playerGestures(
    fraction: Float,
    seekable: Boolean,
    onDrag: (Float?) -> Unit,
    onSeek: (Float) -> Unit,
    onSwipeUp: () -> Unit,
): Modifier {
    val view = LocalView.current
    val current by rememberUpdatedState(fraction)
    val canSeek by rememberUpdatedState(seekable)
    val drag by rememberUpdatedState(onDrag)
    val seek by rememberUpdatedState(onSeek)
    val swipeUp by rememberUpdatedState(onSwipeUp)
    return pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val middle = Offset(size.width / 2f, size.height / 2f)
            val start = down.position - middle
            val radius = min(size.width, size.height) / 2f - RING_INSET.toPx()
            val onHandle = canSeek && Ring.isOnHandle(start.x, start.y, radius, current, HANDLE_REACH.toPx())
            // Wear OS would otherwise take a drag to the right for the gesture that goes back.
            if (onHandle) view.parent?.requestDisallowInterceptTouchEvent(true)
            var target: Float? = null
            try {
                while (true) {
                    val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                    val moved = change.position - down.position
                    if (!change.pressed) {
                        target?.let {
                            change.consume()
                            seek(it)
                        }
                        break
                    }
                    if (onHandle) {
                        if (target == null && moved.getDistance() <= viewConfiguration.touchSlop) continue
                        val finger = change.position - middle
                        val next = Ring.follow(target ?: current, Ring.fractionAt(finger.x, finger.y))
                        target = next
                        change.consume()
                        drag(next)
                    } else if (-moved.y > SWIPE_UP.toPx() && -moved.y > 2 * abs(moved.x)) {
                        change.consume()
                        swipeUp()
                        break
                    }
                }
            } finally {
                if (target != null) drag(null)
            }
        }
    }
}

private val RING_INSET = 5.dp
private val VOLUME_INSET = 15.dp

/** In degrees, clockwise from the right: 180 is the middle of the left side. */
private const val VOLUME_START = 140f
private const val VOLUME_SWEEP = 80f
private val HANDLE_REACH = 24.dp
private val SWIPE_UP = 40.dp

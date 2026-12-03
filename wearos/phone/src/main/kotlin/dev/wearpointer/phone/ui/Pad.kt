package dev.wearpointer.phone.ui

import android.os.SystemClock
import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.wearpointer.PointerRuntime
import dev.wearpointer.phone.R
import dev.wearpointer.phone.input.NotchCounter
import dev.wearpointer.phone.input.ScrollScale
import dev.wearpointer.phone.input.TouchUnits
import dev.wearpointer.proto.Packets
import kotlinx.coroutines.withTimeoutOrNull

/** The pad beside the scroll strip, which stands in for the watch bezel. */
@Composable
internal fun PadAndStrip(ui: PointerRuntime.UiState, modifier: Modifier) {
    Row(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        ClickPad(ui = ui, modifier = Modifier.weight(1f).fillMaxHeight())
        ScrollStrip(modifier = Modifier.width(56.dp).fillMaxHeight())
    }
}

/**
 * LASER and AIR: tap = left click, hold = drag, two-finger tap = right click.
 * TOUCH: the same, and sliding moves the cursor. Semantics follow the watch's
 * ClickPad and touchpadGestures (wearos/app/.../ui/RemoteScreen.kt).
 */
@Composable
private fun ClickPad(ui: PointerRuntime.UiState, modifier: Modifier) {
    var pressing by remember { mutableStateOf(false) }
    var dragging by remember { mutableStateOf(false) }
    var sliding by remember { mutableStateOf(false) }
    val holdProgress = remember { Animatable(0f) }
    val view = LocalView.current
    val metrics = LocalContext.current.resources.displayMetrics
    val units = remember(metrics.xdpi, metrics.ydpi, metrics.densityDpi) {
        TouchUnits(metrics.xdpi, metrics.ydpi, metrics.densityDpi)
    }
    val touchMode = ui.mode == PointerRuntime.Mode.TOUCH

    LaunchedEffect(pressing, dragging, sliding) {
        if (sliding) {
            holdProgress.snapTo(0f)
        } else if (pressing && !dragging) {
            holdProgress.snapTo(0f)
            holdProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = Packets.HOLD_TO_DRAG_MS.toInt(), easing = LinearEasing),
            )
        } else if (!pressing && !dragging) {
            holdProgress.snapTo(0f)
        }
    }

    val stopped = ui.status == "Stopped"
    val shape = RoundedCornerShape(24.dp)
    val surface = when {
        dragging -> SurfaceDrag
        ui.paused -> SurfacePaused
        pressing -> SurfaceElevated
        else -> SurfaceIdle
    }
    val border = when {
        dragging -> AccentEmerald
        ui.paused -> AccentAmber.copy(alpha = 0.65f)
        pressing -> BorderStrong
        else -> BorderSubtle
    }
    val title = stringResource(
        when {
            stopped -> R.string.pad_offline
            dragging -> R.string.pad_drag
            ui.paused -> R.string.pad_paused
            !ui.connected -> R.string.pad_standby
            touchMode -> R.string.pad_slide
            else -> R.string.pad_tap
        },
    )
    val hint = stringResource(
        when {
            stopped -> R.string.hint_start
            dragging -> if (touchMode) R.string.hint_drag_touch else R.string.hint_drag_release
            ui.paused -> if (ui.mode == PointerRuntime.Mode.ABSOLUTE) R.string.hint_paused_laser else R.string.hint_paused_clutch
            !ui.connected -> when (ui.role) {
                PointerRuntime.Role.WATCH_ADVERTISES -> R.string.hint_wait_ble
                PointerRuntime.Role.STANDARD_HID -> R.string.hint_wait_hid
                PointerRuntime.Role.DESKTOP_ADVERTISES -> R.string.hint_wait_alt
            }
            touchMode -> R.string.hint_touch
            else -> R.string.hint_pointer
        },
    )
    val reticle = when {
        stopped -> TextMuted
        dragging || ui.connected -> AccentEmerald
        ui.paused -> AccentAmber
        else -> TextSecondary
    }
    val description = stringResource(if (touchMode) R.string.pad_desc_touch else R.string.pad_desc_click)

    Column(
        modifier = modifier
            .clip(shape)
            .background(surface)
            .border(if (dragging) 1.5.dp else 1.dp, border, shape)
            .semantics { contentDescription = description }
            .pointerInput(touchMode, units) {
                padGestures(
                    touchMode = touchMode,
                    units = units,
                    onPressing = { pressing = it },
                    onSliding = { sliding = it },
                    onDragging = { dragging = it },
                    haptic = { view.performHapticFeedback(it) },
                )
            }
            .padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Canvas(modifier = Modifier.weight(1f).fillMaxWidth()) {
            val cx = size.width / 2f
            val cy = size.height / 2f
            val reachR = minOf(44.dp.toPx(), size.height / 2f - 6.dp.toPx(), size.width * 0.3f).coerceAtLeast(6.dp.toPx())
            val stroke = 1.dp.toPx()
            drawCircle(BorderStrong, radius = reachR, center = Offset(cx, cy), style = Stroke(width = stroke))
            val gap = 6.dp.toPx()
            val ext = 5.dp.toPx()
            drawLine(BorderStrong, Offset(cx - reachR - ext, cy), Offset(cx - gap, cy), stroke)
            drawLine(BorderStrong, Offset(cx + gap, cy), Offset(cx + reachR + ext, cy), stroke)
            drawLine(BorderStrong, Offset(cx, cy - reachR - ext), Offset(cx, cy - gap), stroke)
            drawLine(BorderStrong, Offset(cx, cy + gap), Offset(cx, cy + reachR + ext), stroke)
            val sweep = when {
                dragging -> 360f
                pressing -> holdProgress.value * 360f
                else -> 0f
            }
            if (sweep > 1f) {
                val arcR = reachR + 5.dp.toPx()
                drawArc(
                    color = AccentEmerald,
                    startAngle = -90f,
                    sweepAngle = sweep,
                    useCenter = false,
                    topLeft = Offset(cx - arcR, cy - arcR),
                    size = Size(arcR * 2f, arcR * 2f),
                    style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round),
                )
            }
            if (touchMode) return@Canvas
            // Where the aim points, within the reach the DPI gives (the watch draws the same puck).
            val reachDeg = (25f * Packets.BASE_DPI / ui.dpi.coerceAtLeast(Packets.MIN_DPI)).coerceIn(6f, 65f)
            val normX = (-ui.aimLeftCdeg / 100f / reachDeg).coerceIn(-1f, 1f)
            val normY = (-ui.aimUpCdeg / 100f / reachDeg).coerceIn(-1f, 1f)
            val mag = kotlin.math.hypot(normX, normY).coerceAtLeast(1f)
            val dot = Offset(cx + normX / mag * reachR, cy + normY / mag * reachR)
            drawCircle(reticle.copy(alpha = 0.24f), radius = 9.dp.toPx(), center = dot)
            drawCircle(reticle, radius = 4.5.dp.toPx(), center = dot)
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            fontFamily = FontFamily.Monospace,
            color = if (dragging) AccentEmerald else if (ui.paused) AccentAmber else TextPrimary,
            maxLines = 1,
        )
        Text(
            text = hint,
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
            textAlign = TextAlign.Center,
            maxLines = 2,
        )
    }
}

/**
 * One gesture on the pad. A touch that stays within the slop is a click on
 * release, or a drag lock after [Packets.HOLD_TO_DRAG_MS]. A second finger
 * before any slide or hold makes it a right click on release. In touchpad
 * mode, sliding moves the cursor (in millimetres of finger travel), and once
 * a drag is locked, sliding drags.
 */
private suspend fun PointerInputScope.padGestures(
    touchMode: Boolean,
    units: TouchUnits,
    onPressing: (Boolean) -> Unit,
    onSliding: (Boolean) -> Unit,
    onDragging: (Boolean) -> Unit,
    haptic: (Int) -> Unit,
) {
    val slopPx = TOUCH_SLOP_DP * density
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        down.consume()
        val downNs = SystemClock.elapsedRealtimeNanos()
        val holdDeadline = down.uptimeMillis + Packets.HOLD_TO_DRAG_MS
        onPressing(true)
        if (touchMode) PointerRuntime.touchFinger(true)
        var last = down.position
        var moved = false
        var holding = false
        var twoFinger = false
        try {
            while (true) {
                val waitingForHold = !moved && !holding && !twoFinger
                val event = if (waitingForHold) {
                    val remaining = holdDeadline - SystemClock.uptimeMillis()
                    if (remaining <= 0) null else withTimeoutOrNull(remaining) { awaitPointerEvent() }
                } else {
                    awaitPointerEvent()
                }
                if (event == null) {
                    holding = true
                    onDragging(true)
                    haptic(HapticFeedbackConstants.LONG_PRESS)
                    PointerRuntime.drag(down = true, eventNs = downNs)
                    continue
                }
                event.changes.forEach { it.consume() }
                if (event.changes.none { it.pressed }) {
                    if (!moved && !holding) {
                        if (twoFinger) {
                            haptic(HapticFeedbackConstants.KEYBOARD_TAP)
                            PointerRuntime.rightClick()
                        } else {
                            haptic(HapticFeedbackConstants.KEYBOARD_TAP)
                            PointerRuntime.leftClick(downNs)
                        }
                    }
                    break
                }
                if (!moved && !holding && event.changes.count { it.pressed } >= 2) twoFinger = true
                val change = event.changes.firstOrNull { it.id == down.id && it.pressed } ?: continue
                // Only the touchpad slides; the click pad, like the watch's, ignores
                // small finger drift and clicks on release.
                if (touchMode && !moved && !holding && !twoFinger &&
                    (change.position - down.position).getDistance() > slopPx
                ) {
                    moved = true
                    onSliding(true)
                }
                if (touchMode && !twoFinger && (moved || holding)) {
                    val delta = change.position - last
                    PointerRuntime.touchMove(units.mmX(delta.x), units.mmY(delta.y))
                    last = change.position
                }
            }
        } finally {
            if (holding) {
                PointerRuntime.drag(down = false, eventNs = SystemClock.elapsedRealtimeNanos() - 50_000_000L)
            }
            if (touchMode) PointerRuntime.touchFinger(false)
            onDragging(false)
            onSliding(false)
            onPressing(false)
        }
    }
}

/** The phone's bezel: slide up or down to scroll, with a tick per notch. */
@Composable
private fun ScrollStrip(modifier: Modifier) {
    val view = LocalView.current
    val notches = remember { NotchCounter() }
    val description = stringResource(R.string.scroll_desc)
    val shape = RoundedCornerShape(18.dp)
    Canvas(
        modifier = modifier
            .clip(shape)
            .background(SurfaceIdle)
            .border(1.dp, BorderSubtle, shape)
            .semantics { contentDescription = description }
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragStart = { notches.reset() },
                    onVerticalDrag = { change, dy ->
                        change.consume()
                        val px = ScrollScale.bezelPixels(dy, density)
                        PointerRuntime.scrollBy(px)
                        if (notches.add(px) > 0) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    },
                )
            },
    ) {
        val cx = size.width / 2f
        val grip = 14.dp.toPx()
        val step = 9.dp.toPx()
        for (i in -2..2) {
            val y = size.height / 2f + i * step
            drawLine(BorderStrong, Offset(cx - grip, y), Offset(cx + grip, y), 2.dp.toPx(), StrokeCap.Round)
        }
        val tri = 6.dp.toPx()
        val pad = 16.dp.toPx()
        drawPath(
            Path().apply {
                moveTo(cx, pad)
                lineTo(cx - tri, pad + tri)
                lineTo(cx + tri, pad + tri)
                close()
            },
            TextSecondary,
        )
        drawPath(
            Path().apply {
                moveTo(cx, size.height - pad)
                lineTo(cx - tri, size.height - pad - tri)
                lineTo(cx + tri, size.height - pad - tri)
                close()
            },
            TextSecondary,
        )
    }
}

/** Finger travel before a touch counts as a slide rather than a tap or hold. */
private const val TOUCH_SLOP_DP = 8f

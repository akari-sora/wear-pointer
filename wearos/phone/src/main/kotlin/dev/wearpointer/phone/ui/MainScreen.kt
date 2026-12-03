package dev.wearpointer.phone.ui

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.wearpointer.PointerRuntime
import dev.wearpointer.phone.R
import dev.wearpointer.phone.input.AimEdge
import dev.wearpointer.phone.input.PadRules
import dev.wearpointer.phone.input.PhoneStatus
import dev.wearpointer.phone.input.ScreenEdge

/** The pointer screen. Portrait stacks everything; a wide window puts the pad beside the controls. */
@Composable
internal fun MainScreen(
    ui: PointerRuntime.UiState,
    rotation: Int,
    onOpenSettings: () -> Unit,
    onStop: () -> Unit,
    onStart: () -> Unit,
) {
    val aiming = ui.mode != PointerRuntime.Mode.TOUCH
    val edge = AimEdge.forRotation(rotation)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                // Room for the aiming-edge marker on every side.
                .padding(EdgeMarkerRoom),
        ) {
            val wide = maxWidth > maxHeight && maxWidth >= 560.dp
            val stopped = ui.status == "Stopped"
            val viewport = maxHeight
            if (wide) {
                // Landscape: status and mode on the left, the pad with its buttons on the right,
                // so a short window (a phone on its side, large fonts) keeps every control in view.
                Row(modifier = Modifier.fillMaxSize()) {
                    Column(
                        modifier = Modifier
                            .weight(0.44f)
                            .fillMaxHeight()
                            .verticalScroll(rememberScrollState())
                            .padding(end = 12.dp),
                    ) {
                        Header(ui, aiming, edge, onOpenSettings)
                        Spacer(Modifier.height(10.dp))
                        PowerButton(stopped, onStop, onStart, Modifier.fillMaxWidth())
                    }
                    PadStack(
                        viewport = viewport,
                        modifier = Modifier.weight(0.56f).fillMaxHeight(),
                        top = {},
                        pad = { PadAndStrip(ui = ui, modifier = Modifier.fillMaxSize()) },
                        bottom = {
                            Column {
                                Spacer(Modifier.height(10.dp))
                                Dock(ui = ui)
                            }
                        },
                    )
                }
            } else {
                PadStack(
                    viewport = viewport,
                    modifier = Modifier.fillMaxSize(),
                    top = {
                        Column {
                            Header(ui, aiming, edge, onOpenSettings)
                            Spacer(Modifier.height(10.dp))
                        }
                    },
                    pad = { PadAndStrip(ui = ui, modifier = Modifier.fillMaxSize()) },
                    bottom = {
                        Column {
                            Spacer(Modifier.height(10.dp))
                            Dock(ui = ui)
                            Spacer(Modifier.height(8.dp))
                            PowerButton(stopped, onStop, onStart, Modifier.fillMaxWidth())
                        }
                    },
                )
            }
        }
        if (aiming) AimEdgeMarker(edge = edge, modifier = Modifier.fillMaxSize())
    }
}

/**
 * [top], the pad and [bottom] stacked. The pad takes the height the other two
 * leave in [viewport], but never less than [MinPadHeight]: in a short window (a
 * small resizable window, a phone on its side with large fonts) the stack
 * scrolls instead of squeezing the pad and the scroll strip to nothing. The pad
 * consumes its own touches, so the stack scrolls from the header and buttons.
 */
@Composable
private fun PadStack(
    viewport: Dp,
    modifier: Modifier,
    top: @Composable () -> Unit,
    pad: @Composable () -> Unit,
    bottom: @Composable () -> Unit,
) {
    Layout(
        contents = listOf(top, pad, bottom),
        modifier = modifier.verticalScroll(rememberScrollState()),
    ) { (topParts, padParts, bottomParts), constraints ->
        val width = constraints.maxWidth
        val free = Constraints(minWidth = width, maxWidth = width)
        val topPlaced = topParts.map { it.measure(free) }
        val bottomPlaced = bottomParts.map { it.measure(free) }
        val fixed = topPlaced.sumOf { it.height } + bottomPlaced.sumOf { it.height }
        val padHeight = PadRules.padHeight(viewport.roundToPx(), fixed, MinPadHeight.roundToPx())
        val padPlaced = padParts.map { it.measure(Constraints.fixed(width, padHeight)) }
        layout(width, fixed + padHeight) {
            var y = 0
            (topPlaced + padPlaced + bottomPlaced).forEach {
                it.placeRelative(0, y)
                y += it.height
            }
        }
    }
}

/** The smallest pad (and scroll strip) the main screen keeps before it scrolls instead. */
private val MinPadHeight = 168.dp

/** Title, status, pointing mode and, in LASER and AIR, which edge aims. */
@Composable
private fun Header(
    ui: PointerRuntime.UiState,
    aiming: Boolean,
    edge: ScreenEdge,
    onOpenSettings: () -> Unit,
) {
    TitleRow(ui = ui, onOpenSettings = onOpenSettings)
    Spacer(Modifier.height(10.dp))
    StatusCard(ui = ui)
    Spacer(Modifier.height(10.dp))
    ModeSelector(selected = ui.mode, onSelect = { PointerRuntime.setMode(it) })
    if (aiming) {
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.aim_hint, stringResource(edge.label())),
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
        )
    }
}

@Composable
private fun PowerButton(stopped: Boolean, onStop: () -> Unit, onStart: () -> Unit, modifier: Modifier) {
    if (stopped) {
        Button(onClick = onStart, modifier = modifier) {
            Text(stringResource(R.string.btn_start), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    } else {
        OutlinedButton(
            onClick = onStop,
            modifier = modifier,
            border = BorderStroke(1.dp, BorderStrong),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = TextPrimary),
        ) {
            Text(stringResource(R.string.btn_stop), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun TitleRow(ui: PointerRuntime.UiState, onOpenSettings: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(10.dp)
                .clip(CircleShape)
                .background(sightColor(ui)),
        )
        Spacer(Modifier.width(10.dp))
        Text(
            text = stringResource(R.string.app_name),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            color = TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onOpenSettings) {
            Text(stringResource(R.string.settings), maxLines = 1)
        }
    }
}

@Composable
private fun StatusCard(ui: PointerRuntime.UiState) {
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(SurfaceIdle)
            .border(1.dp, BorderSubtle, shape)
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Text(
            text = statusText(ui),
            style = MaterialTheme.typography.titleMedium,
            color = sightColor(ui),
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = stringResource(R.string.status_detail, stringResource(ui.role.shortLabel()), ui.dpi, ui.samplesPerSec),
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ModeSelector(selected: PointerRuntime.Mode, onSelect: (PointerRuntime.Mode) -> Unit) {
    val view = LocalView.current
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(SurfaceIdle)
            .border(1.dp, BorderSubtle, shape)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        PointerRuntime.Mode.entries.forEach { mode ->
            val isSelected = mode == selected
            val label = stringResource(mode.label())
            val description = stringResource(R.string.mode_desc, label)
            TextButton(
                onClick = {
                    if (!isSelected) {
                        view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                        onSelect(mode)
                    }
                },
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .semantics {
                        this.selected = isSelected
                        role = Role.Tab
                        contentDescription = description
                    },
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.textButtonColors(
                    containerColor = if (isSelected) AccentEmerald else Color.Transparent,
                    contentColor = if (isSelected) PitchBlack else TextSecondary,
                ),
            ) {
                Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun Dock(ui: PointerRuntime.UiState) {
    val view = LocalView.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        DockButton(
            label = stringResource(R.string.btn_right),
            modifier = Modifier.weight(1f),
            onClick = {
                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                PointerRuntime.rightClick()
            },
        )
        if (ui.mode == PointerRuntime.Mode.ABSOLUTE) {
            val gap = ui.status.startsWith("Sensor gap")
            DockButton(
                label = stringResource(R.string.btn_center),
                modifier = Modifier.weight(1f),
                accent = if (gap) AccentAmber else null,
                onClick = {
                    view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                    PointerRuntime.center()
                },
            )
        }
        DockButton(
            label = stringResource(if (ui.paused) R.string.btn_resume else R.string.btn_pause),
            modifier = Modifier.weight(1f),
            accent = if (ui.paused) AccentAmber else null,
            onClick = {
                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                PointerRuntime.togglePause()
            },
        )
    }
}

@Composable
private fun DockButton(
    label: String,
    modifier: Modifier,
    accent: Color? = null,
    onClick: () -> Unit,
) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.heightIn(min = 52.dp),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, accent ?: BorderStrong),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = SurfaceElevated,
            contentColor = accent ?: TextPrimary,
        ),
        // The default 24dp side padding cut "Right click" at large font sizes.
        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
    ) {
        // A label that does not fit on one line wraps rather than being cut.
        Text(label, maxLines = 2, textAlign = TextAlign.Center)
    }
}

/**
 * A bar and an arrow on the screen edge that aims, so the user knows which way
 * to point. Decorative: it spans the whole screen, so it must not become an
 * accessibility node over the controls; the hint text says the same in words.
 */
@Composable
private fun AimEdgeMarker(edge: ScreenEdge, modifier: Modifier) {
    Canvas(modifier = modifier) {
        val bar = 56.dp.toPx()
        val thick = 4.dp.toPx()
        val arrow = 7.dp.toPx()
        val inset = 3.dp.toPx()
        // The bar's centre on the edge, and the direction pointing into the screen.
        val (center, inward) = when (edge) {
            ScreenEdge.TOP -> Offset(size.width / 2, inset) to Offset(0f, 1f)
            ScreenEdge.BOTTOM -> Offset(size.width / 2, size.height - inset) to Offset(0f, -1f)
            ScreenEdge.LEFT -> Offset(inset, size.height / 2) to Offset(1f, 0f)
            ScreenEdge.RIGHT -> Offset(size.width - inset, size.height / 2) to Offset(-1f, 0f)
        }
        val along = Offset(-inward.y, inward.x)
        drawLine(
            color = AccentEmerald,
            start = center - along * (bar / 2),
            end = center + along * (bar / 2),
            strokeWidth = thick,
            cap = StrokeCap.Round,
        )
        // An arrowhead just inside the bar, pointing out of the screen.
        val point = center + inward * thick
        val base = point + inward * arrow
        val path = Path().apply {
            moveTo(point.x, point.y)
            lineTo(base.x + along.x * arrow, base.y + along.y * arrow)
            lineTo(base.x - along.x * arrow, base.y - along.y * arrow)
            close()
        }
        drawPath(path, AccentEmerald)
    }
}

/** How far the controls stay from the window edge, leaving room for [AimEdgeMarker]. */
private val EdgeMarkerRoom = 14.dp

@Composable
internal fun sightColor(ui: PointerRuntime.UiState): Color = when {
    ui.status == "Stopped" -> TextMuted
    ui.paused || ui.status.startsWith("Sensor gap") -> AccentAmber
    ui.status.startsWith("Link dropped") -> AccentRose
    ui.connected -> AccentEmerald
    else -> TextSecondary
}

@Composable
internal fun statusText(ui: PointerRuntime.UiState): String =
    when (val status = PhoneStatus.from(ui.status, ui.connected, ui.paused)) {
        PhoneStatus.Stopped -> stringResource(R.string.st_stopped)
        PhoneStatus.SensorGap -> stringResource(R.string.st_sensor_gap)
        PhoneStatus.Paused -> stringResource(R.string.st_paused)
        PhoneStatus.Connected -> stringResource(R.string.st_connected)
        is PhoneStatus.LinkDropped -> if (status.reason.isBlank()) {
            stringResource(R.string.st_link_dropped_plain)
        } else {
            stringResource(R.string.st_link_dropped, status.reason)
        }
        PhoneStatus.Discoverable -> stringResource(R.string.st_discoverable)
        PhoneStatus.BluetoothOff -> stringResource(R.string.st_bt_off)
        PhoneStatus.PairInComputerSettings -> stringResource(R.string.st_pair_settings)
        PhoneStatus.HidReady -> stringResource(R.string.st_hid_ready)
        PhoneStatus.HidUnsupported -> stringResource(R.string.st_hid_unsupported)
        PhoneStatus.Advertising -> stringResource(R.string.st_advertising)
        PhoneStatus.WaitingForLink -> stringResource(R.string.st_waiting)
        PhoneStatus.Scanning -> stringResource(R.string.st_scanning)
        PhoneStatus.Connecting -> stringResource(R.string.st_connecting)
        PhoneStatus.Starting -> stringResource(R.string.st_starting)
        PhoneStatus.PermissionNeeded -> stringResource(R.string.st_permission)
        PhoneStatus.SensorMissing -> stringResource(R.string.st_sensor_missing)
        PhoneStatus.CannotAdvertise -> stringResource(R.string.st_cannot_advertise)
        is PhoneStatus.Other -> status.text
    }

internal fun PointerRuntime.Mode.label(): Int = when (this) {
    PointerRuntime.Mode.ABSOLUTE -> R.string.mode_laser
    PointerRuntime.Mode.AIR -> R.string.mode_air
    PointerRuntime.Mode.TOUCH -> R.string.mode_touch
}

internal fun PointerRuntime.Role.shortLabel(): Int = when (this) {
    PointerRuntime.Role.WATCH_ADVERTISES -> R.string.link_ble
    PointerRuntime.Role.STANDARD_HID -> R.string.link_hid
    PointerRuntime.Role.DESKTOP_ADVERTISES -> R.string.link_alt
}

private fun ScreenEdge.label(): Int = when (this) {
    ScreenEdge.TOP -> R.string.edge_top
    ScreenEdge.LEFT -> R.string.edge_left
    ScreenEdge.BOTTOM -> R.string.edge_bottom
    ScreenEdge.RIGHT -> R.string.edge_right
}

package dev.wearpointer.phone.ui

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.wearpointer.PointerRuntime
import dev.wearpointer.phone.R
import dev.wearpointer.proto.Packets
import kotlin.math.roundToInt

@Composable
internal fun SettingsScreen(
    ui: PointerRuntime.UiState,
    volumeKeys: Boolean,
    versionName: String,
    onVolumeKeys: (Boolean) -> Unit,
    onRole: (PointerRuntime.Role) -> Unit,
    onPair: () -> Unit,
    onDpi: (Int) -> Unit,
    onStop: () -> Unit,
    onStart: () -> Unit,
    onClose: () -> Unit,
    onPrivacy: () -> Unit,
    onBack: () -> Unit,
) {
    val view = LocalView.current
    val stopped = ui.status == "Stopped"
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        item { Section { PageHeader(title = stringResource(R.string.settings), onBack = onBack) } }

        item { SectionTitle(R.string.sec_link) }
        // ALT (the desktop advertises) needs `--role peripheral` on the desktop, which is
        // not implemented yet, so the phone does not offer it. It stays listed only if it
        // is already selected, so it can be switched away from.
        PointerRuntime.Role.entries.filter {
            it != PointerRuntime.Role.DESKTOP_ADVERTISES || it == ui.role
        }.forEach { role ->
            item(key = role.name) {
                val (title, desc) = when (role) {
                    PointerRuntime.Role.WATCH_ADVERTISES -> R.string.link_ble_title to R.string.link_ble_desc
                    PointerRuntime.Role.STANDARD_HID -> R.string.link_hid_title to R.string.link_hid_desc
                    PointerRuntime.Role.DESKTOP_ADVERTISES -> R.string.link_alt_title to R.string.link_alt_desc
                }
                val selected = role == ui.role
                Section {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 56.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .selectable(
                                selected = selected,
                                role = Role.RadioButton,
                                onClick = {
                                    if (!selected) {
                                        view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                                        onRole(role)
                                    }
                                },
                            )
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = selected,
                            onClick = null,
                            colors = RadioButtonDefaults.colors(selectedColor = AccentEmerald),
                        )
                        Spacer(Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(stringResource(title), style = MaterialTheme.typography.bodyLarge, color = TextPrimary)
                            Text(stringResource(desc), style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                        }
                    }
                }
            }
        }
        if (ui.role == PointerRuntime.Role.STANDARD_HID) {
            item {
                Section {
                    Column {
                        Button(
                            onClick = {
                                view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                                onPair()
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(stringResource(R.string.pair_button))
                        }
                        // While connected it lets go of the current host first, so another one
                        // can take the single HID link.
                        Text(
                            text = stringResource(if (ui.connected) R.string.pair_note_connected else R.string.pair_note),
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }
            }
        }

        item { SectionTitle(R.string.sec_sensitivity) }
        item { Section { DpiControl(dpi = ui.dpi, onDpi = onDpi) } }

        item { SectionTitle(R.string.sec_buttons) }
        item {
            Section {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .toggleable(value = volumeKeys, role = Role.Switch, onValueChange = onVolumeKeys)
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            stringResource(R.string.volume_keys_title),
                            style = MaterialTheme.typography.bodyLarge,
                            color = TextPrimary,
                        )
                        Text(
                            stringResource(R.string.volume_keys_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Switch(
                        checked = volumeKeys,
                        onCheckedChange = null,
                        colors = SwitchDefaults.colors(checkedTrackColor = AccentEmerald),
                    )
                }
            }
        }

        item { SectionTitle(R.string.sec_telemetry) }
        item {
            Section {
                Column {
                    Text(
                        stringResource(R.string.telemetry_rates, ui.samplesPerSec, ui.sentPerSec, ui.droppedPerSec),
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = TextSecondary,
                    )
                    Text(
                        stringResource(
                            R.string.telemetry_aim,
                            "%+d".format((ui.aimLeftCdeg / 100f).roundToInt()),
                            "%+d".format((ui.aimUpCdeg / 100f).roundToInt()),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = TextSecondary,
                    )
                }
            }
        }

        item { SectionTitle(R.string.sec_pointer) }
        item {
            Section {
                Column {
                    if (stopped) {
                        Button(onClick = onStart, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.btn_start))
                        }
                    } else {
                        OutlinedButton(
                            onClick = onStop,
                            modifier = Modifier.fillMaxWidth(),
                            border = BorderStroke(1.dp, BorderStrong),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = TextPrimary),
                        ) {
                            Text(stringResource(R.string.btn_stop))
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = onClose,
                        modifier = Modifier.fillMaxWidth(),
                        border = BorderStroke(1.dp, BorderSubtle),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = TextSecondary),
                    ) {
                        Text(stringResource(R.string.close_app))
                    }
                    if (!stopped) {
                        Text(
                            text = stringResource(R.string.close_app_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }
            }
        }

        item { SectionTitle(R.string.sec_about) }
        item {
            Section {
                Column {
                    TextButton(onClick = onPrivacy) {
                        Text(stringResource(R.string.privacy), color = AccentEmerald)
                    }
                    Text(
                        text = stringResource(R.string.version, versionName),
                        style = MaterialTheme.typography.bodySmall,
                        color = TextMuted,
                        modifier = Modifier.padding(start = 12.dp, bottom = 24.dp),
                    )
                }
            }
        }
    }
}

/** DPI 400–3200 in [Packets.DPI_STEP] steps. Applied when the finger lifts, not on every step. */
@Composable
private fun DpiControl(dpi: Int, onDpi: (Int) -> Unit) {
    var dragging by remember { mutableStateOf(false) }
    var value by remember { mutableFloatStateOf(dpi.toFloat()) }
    val shown = if (dragging) value else dpi.toFloat()
    val steps = (Packets.MAX_DPI - Packets.MIN_DPI) / Packets.DPI_STEP - 1
    val reach = "%.1f".format(25f * Packets.BASE_DPI / shown.coerceAtLeast(Packets.MIN_DPI.toFloat()))
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.dpi_value, shown.roundToInt()),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = TextPrimary,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                onClick = { onDpi(Packets.DEFAULT_DPI) },
                enabled = dpi != Packets.DEFAULT_DPI,
            ) {
                Text(stringResource(R.string.dpi_reset, Packets.DEFAULT_DPI))
            }
        }
        Slider(
            value = shown,
            onValueChange = {
                dragging = true
                value = it
            },
            onValueChangeFinished = {
                dragging = false
                onDpi(value.roundToInt())
            },
            valueRange = Packets.MIN_DPI.toFloat()..Packets.MAX_DPI.toFloat(),
            steps = steps,
            colors = SliderDefaults.colors(thumbColor = AccentEmerald, activeTrackColor = AccentEmerald),
        )
        Text(
            text = stringResource(R.string.dpi_reach, reach),
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
        )
    }
}

@Composable
private fun SectionTitle(title: Int) {
    Section {
        Text(
            text = stringResource(title).uppercase(),
            style = MaterialTheme.typography.labelMedium,
            color = AccentEmerald,
            modifier = Modifier.padding(top = 18.dp, bottom = 4.dp),
        )
    }
}

/** Settings rows: full width on a phone, a readable column on a tablet. */
@Composable
private fun Section(content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .widthIn(max = 640.dp)
            .fillMaxWidth()
            .padding(horizontal = 20.dp),
    ) {
        content()
    }
}

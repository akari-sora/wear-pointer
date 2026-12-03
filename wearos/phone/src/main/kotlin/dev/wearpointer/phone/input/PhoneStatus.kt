package dev.wearpointer.phone.input

/**
 * What the phone shows for `PointerRuntime.UiState.status`.
 *
 * The runtime is shared with the watch and reports English status texts that
 * the watch shows (some say "watch"). The phone maps the known ones to its own,
 * translated wording; anything else is shown as is. The order follows the
 * watch's `statusLabels()` in RemoteScreen.kt: Stopped, sensor gap, paused and
 * connected win over the transport's last word.
 */
sealed interface PhoneStatus {
    data object Stopped : PhoneStatus
    data object SensorGap : PhoneStatus
    data object Paused : PhoneStatus
    data object Connected : PhoneStatus
    data class LinkDropped(val reason: String) : PhoneStatus
    data object Discoverable : PhoneStatus
    data object BluetoothOff : PhoneStatus
    data object PairInComputerSettings : PhoneStatus
    data object HidReady : PhoneStatus
    data object Advertising : PhoneStatus
    data object WaitingForLink : PhoneStatus
    data object Scanning : PhoneStatus
    data object Connecting : PhoneStatus
    data object Starting : PhoneStatus
    data object PermissionNeeded : PhoneStatus
    data object SensorMissing : PhoneStatus
    data object CannotAdvertise : PhoneStatus
    data object HidUnsupported : PhoneStatus
    data class Other(val text: String) : PhoneStatus

    companion object {
        fun from(status: String, connected: Boolean, paused: Boolean): PhoneStatus = when {
            status == "Stopped" -> Stopped
            status.startsWith("Sensor gap") -> SensorGap
            paused -> Paused
            connected -> Connected
            status.startsWith("Link dropped") -> LinkDropped(status.substringAfter("—", "").trim())
            status.contains("Discoverable", ignoreCase = true) -> Discoverable
            status == "Bluetooth is off" -> BluetoothOff
            status == "Pair watch in PC Bluetooth" -> PairInComputerSettings
            status == "HID ready — pair PC" -> HidReady
            status == "BT HID unsupported" || status == "HID unavailable" || status == "HID register failed" ->
                HidUnsupported
            status.contains("Advertising", ignoreCase = true) -> Advertising
            status == "Waiting for link" -> WaitingForLink
            status.contains("Scanning", ignoreCase = true) -> Scanning
            status.contains("Connecting", ignoreCase = true) -> Connecting
            status.startsWith("Starting") -> Starting
            status.startsWith("Bluetooth permission") -> PermissionNeeded
            status == "Gyroscope or gravity sensor missing" -> SensorMissing
            status.startsWith("Watch cannot advertise") -> CannotAdvertise
            else -> Other(status)
        }
    }
}

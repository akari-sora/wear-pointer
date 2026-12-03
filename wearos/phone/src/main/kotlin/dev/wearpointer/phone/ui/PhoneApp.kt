package dev.wearpointer.phone.ui

import android.content.Context
import android.hardware.display.DisplayManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import dev.wearpointer.PointerRuntime
import dev.wearpointer.phone.R

private enum class Page { MAIN, SETTINGS, PRIVACY }

/**
 * The phone app: the pointer screen, Settings and Privacy, or a notice in
 * their place while Bluetooth is not allowed ([bluetoothGranted], checked by
 * the activity). Other state comes from [PointerRuntime.state]; actions go
 * back through the callbacks.
 */
@Composable
fun PhoneApp(
    bluetoothGranted: Boolean,
    permissionsBlocked: Boolean,
    volumeKeys: Boolean,
    versionName: String,
    onVolumeKeys: (Boolean) -> Unit,
    onRequestPermissions: () -> Unit,
    onRole: (PointerRuntime.Role) -> Unit,
    onPair: () -> Unit,
    onDpi: (Int) -> Unit,
    onStop: () -> Unit,
    onStart: () -> Unit,
    onClose: () -> Unit,
) {
    val ui by PointerRuntime.state.collectAsState()
    var page by rememberSaveable { mutableStateOf(Page.MAIN) }
    BackHandler(enabled = page != Page.MAIN) {
        page = if (page == Page.PRIVACY) Page.SETTINGS else Page.MAIN
    }
    WearPointerTheme {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(PitchBlack),
        ) {
            when {
                page == Page.PRIVACY -> PrivacyScreen(onBack = { page = Page.SETTINGS })
                // Before Settings: Nearby devices can be revoked while the app is in the
                // background, and Settings' Start must not try to run without it.
                !bluetoothGranted -> NoticeScreen(
                    title = R.string.notice_bt_title,
                    body = if (permissionsBlocked) R.string.notice_bt_blocked_body else R.string.notice_bt_body,
                    action = if (permissionsBlocked) R.string.notice_bt_open else R.string.notice_bt_allow,
                    accent = AccentAmber,
                    onAction = onRequestPermissions,
                )
                page == Page.SETTINGS -> SettingsScreen(
                    ui = ui,
                    volumeKeys = volumeKeys,
                    versionName = versionName,
                    onVolumeKeys = onVolumeKeys,
                    onRole = onRole,
                    onPair = onPair,
                    onDpi = onDpi,
                    onStop = onStop,
                    onStart = onStart,
                    onClose = onClose,
                    onPrivacy = { page = Page.PRIVACY },
                    onBack = { page = Page.MAIN },
                )
                ui.peripheralUnsupported -> NoticeScreen(
                    title = R.string.notice_peripheral_title,
                    body = R.string.notice_peripheral_body,
                    action = R.string.notice_peripheral_action,
                    accent = AccentRose,
                    onAction = { onRole(PointerRuntime.Role.STANDARD_HID) },
                )
                else -> MainScreen(
                    ui = ui,
                    rotation = rememberDisplayRotation(),
                    onOpenSettings = { page = Page.SETTINGS },
                    onStop = onStop,
                    onStart = onStart,
                )
            }
        }
    }
}

/**
 * The display's current rotation (`Surface.ROTATION_*`). A 180° turn changes
 * no configuration, so this listens to the display instead of relying on a
 * recomposition after a configuration change.
 */
@Composable
private fun rememberDisplayRotation(): Int {
    val context = LocalContext.current
    val view = LocalView.current
    var rotation by remember { mutableIntStateOf(view.display?.rotation ?: 0) }
    DisposableEffect(context, view) {
        val displays = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        val listener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) = Unit
            override fun onDisplayRemoved(displayId: Int) = Unit
            override fun onDisplayChanged(displayId: Int) {
                val display = view.display ?: return
                if (display.displayId == displayId) rotation = display.rotation
            }
        }
        rotation = view.display?.rotation ?: rotation
        displays.registerDisplayListener(listener, null)
        onDispose { displays.unregisterDisplayListener(listener) }
    }
    return rotation
}

package dev.wearpointer.phone

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.wearpointer.PointerRuntime
import dev.wearpointer.phone.input.VolumeKeyClicker
import dev.wearpointer.phone.ui.PhoneApp
import dev.wearpointer.proto.Packets

class MainActivity : ComponentActivity() {
    /** Bluetooth was denied with "don't ask again": only app settings can grant it now. */
    private var permissionsBlocked by mutableStateOf(false)

    /** App settings were opened for Bluetooth; start once the user is back with it allowed. */
    private var awaitingSettings = false

    private var volumeKeysEnabled by mutableStateOf(true)

    /**
     * Whether the Bluetooth permissions are granted, checked here. PointerRuntime
     * learns it only once the service has started, and until then reports false,
     * which would flash the permission notice on every cold start.
     */
    private var bluetoothGranted by mutableStateOf(false)

    private val main = Handler(Looper.getMainLooper())
    private val volumeKeys: VolumeKeyClicker = VolumeKeyClicker(
        sink = object : VolumeKeyClicker.Sink {
            override fun leftClick(downNs: Long) = PointerRuntime.leftClick(downNs)
            override fun rightClick() = PointerRuntime.rightClick()
            override fun dragDown(downNs: Long) = PointerRuntime.drag(down = true, eventNs = downNs)
            override fun dragUp(upNs: Long) = PointerRuntime.drag(down = false, eventNs = upNs)
            override fun scheduleHold(delayMs: Long) {
                main.removeCallbacks(holdElapsed)
                main.postDelayed(holdElapsed, delayMs)
            }
            override fun cancelHold() = main.removeCallbacks(holdElapsed)
        },
        holdToDragMs = Packets.HOLD_TO_DRAG_MS,
    )
    private val holdElapsed: Runnable = Runnable { volumeKeys.onHoldElapsed() }

    private val permissions = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        // Notifications are optional: the pointer works without them, so only
        // the Bluetooth trio decides whether to start.
        bluetoothGranted = hasBlePermissions()
        if (bluetoothGranted) {
            permissionsBlocked = false
            startPointer()
        } else {
            permissionsBlocked = BLE_PERMISSIONS.any {
                checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED &&
                    !shouldShowRequestPermissionRationale(it)
            }
        }
    }

    /** Optional: the pointer runs either way, so the answer is not acted on. */
    private val notifications = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        // Light icons on the black UI; targetSdk 36 is always edge-to-edge.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        volumeKeysEnabled = PhonePrefs.volumeKeys(this)
        bluetoothGranted = hasBlePermissions()
        setContent {
            val state by PointerRuntime.state.collectAsState()
            val keepScreenOn = state.connected && !state.paused
            DisposableEffect(keepScreenOn) {
                if (keepScreenOn) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
                onDispose {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }
            PhoneApp(
                bluetoothGranted = bluetoothGranted,
                permissionsBlocked = permissionsBlocked,
                volumeKeys = volumeKeysEnabled,
                versionName = versionName(),
                onVolumeKeys = { enabled ->
                    volumeKeysEnabled = enabled
                    PhonePrefs.setVolumeKeys(this, enabled)
                    if (!enabled) volumeKeys.reset(SystemClock.elapsedRealtimeNanos())
                },
                onRequestPermissions = { requestBlePermissions() },
                onRole = { PointerRuntime.setRole(it) },
                onPair = { PointerRuntime.requestPairable(this) },
                onDpi = { PointerRuntime.setDpi(it) },
                onStop = { PointerRuntime.stop() },
                onStart = { startPointer() },
                onClose = { finish() },
            )
        }
        // Start on a fresh launch only. Rotation, a font or window size change
        // recreates the activity, and must not undo the user's Stop.
        if (savedInstanceState == null && hasBlePermissions()) {
            startPointer()
            // Bluetooth was granted earlier, so the combined request never ran.
            // Without notifications the session's notification is hidden; ask once.
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        bluetoothGranted = hasBlePermissions()
        // Coming back from app settings with Bluetooth now allowed. Only after
        // our own "Open settings": a user Stop must not be undone by returning.
        if (awaitingSettings && hasBlePermissions()) {
            awaitingSettings = false
            permissionsBlocked = false
            startPointer()
        }
        // BT HID: coming back to the app pages the remembered host once.
        if (hasBlePermissions()) PointerRuntime.onActivityResume()
    }

    override fun onPause() {
        // The key-up of a held volume key may never arrive here now.
        volumeKeys.reset(SystemClock.elapsedRealtimeNanos())
        super.onPause()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val key = volumeKey(keyCode) ?: return super.onKeyDown(keyCode, event)
        val active = volumeKeysEnabled && PointerRuntime.state.value.let { it.connected && it.status != "Stopped" }
        return volumeKeys.onKeyDown(key, event.repeatCount, event.elapsedNs(), active) ||
            super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        val key = volumeKey(keyCode) ?: return super.onKeyUp(keyCode, event)
        return volumeKeys.onKeyUp(key, event.elapsedNs()) || super.onKeyUp(keyCode, event)
    }

    private fun volumeKey(keyCode: Int): VolumeKeyClicker.Key? = when (keyCode) {
        KeyEvent.KEYCODE_VOLUME_UP -> VolumeKeyClicker.Key.LEFT
        KeyEvent.KEYCODE_VOLUME_DOWN -> VolumeKeyClicker.Key.RIGHT
        else -> null
    }

    /** The key event's time on the clock PointerRuntime stamps clicks with. */
    private fun KeyEvent.elapsedNs(): Long =
        SystemClock.elapsedRealtimeNanos() - (SystemClock.uptimeMillis() - eventTime) * 1_000_000L

    private fun requestBlePermissions() {
        if (permissionsBlocked) {
            openAppSettings()
            return
        }
        permissions.launch(BLE_PERMISSIONS + Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun openAppSettings() {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            .setData(Uri.fromParts("package", packageName, null))
        try {
            awaitingSettings = true
            startActivity(intent)
        } catch (err: ActivityNotFoundException) {
            Log.w("wear-pointer", "no app settings screen; asking again", err)
            permissions.launch(BLE_PERMISSIONS)
        }
    }

    private fun hasBlePermissions(): Boolean =
        BLE_PERMISSIONS.all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    private fun startPointer() {
        startForegroundService(Intent(this, PointerService::class.java))
    }

    private fun versionName(): String = runCatching {
        packageManager.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0)).versionName
    }.getOrNull().orEmpty()

    private companion object {
        val BLE_PERMISSIONS = arrayOf(
            Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.BLUETOOTH_ADVERTISE,
            Manifest.permission.BLUETOOTH_SCAN,
        )
    }
}

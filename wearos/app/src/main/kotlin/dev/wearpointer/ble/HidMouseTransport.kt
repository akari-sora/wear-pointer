package dev.wearpointer.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHidDevice
import android.bluetooth.BluetoothHidDeviceAppQosSettings
import android.bluetooth.BluetoothHidDeviceAppSdpSettings
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.SystemClock
import android.util.Log
import dev.wearpointer.PREFS
import dev.wearpointer.proto.Packets
import java.util.concurrent.Executor

private const val KEY_LAST_HID_HOST = "lastHidHost"
private val pairingWindow = HidPairingWindow()

internal fun hidReconnectPolicy(
    context: Context,
    fallback: HidHostFallback = HidHostFallback.WATCH,
): HidReconnectPolicy {
    val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    return HidReconnectPolicy(prefs.getString(KEY_LAST_HID_HOST, null), fallback, pairingWindow) {
        prefs.edit().putString(KEY_LAST_HID_HOST, it).apply()
    }
}

/**
 * Standard Bluetooth HID Mouse transport (`BluetoothProfile.HID_DEVICE`).
 *
 * Zero desktop receiver required: pairs directly with Windows, macOS, Linux, iPadOS, or Android
 * as a standard 3-button + wheel Bluetooth mouse. All sensor-to-HID math runs on-watch inside
 * [HidMotionEngine], and [HidReportScheduler] coalesces `< 7 ms` or rate-limited motion reports
 * without ever coalescing or dropping discrete button transitions.
 */
class HidMouseTransport(
    private val context: Context,
    private val handler: Handler,
    private val listener: LinkListener,
    initialMode: Int = Packets.MODE_ABSOLUTE,
    initialDpi: Int = Packets.DEFAULT_DPI,
    fallback: HidHostFallback = HidHostFallback.WATCH,
) : PointerTransport {
    private val reconnect = hidReconnectPolicy(context, fallback)
    private val engine = HidMotionEngine(initialMode = initialMode, initialDpi = initialDpi)
    private val scheduler = HidReportScheduler()
    private val flushRunnable = Runnable { flushScheduledReports() }
    private val postBondConnectRunnable = Runnable { tryAutoConnectHost(pluggedDevice = null) }
    private val retryRunnable = Runnable { retryLostHost() }

    private var proxy: BluetoothHidDevice? = null
    @Volatile private var hostDevice: BluetoothDevice? = null
    @Volatile private var appRegistered = false
    @Volatile private var running = false
    private var radioOn = false
    private var profileListener: HidServiceListener? = null
    private var registration: Any? = null
    private var singleAttemptOnRegistration = false
    private var receiverRegistered = false
    private var triedQosFallback = false
    private var registeredWithQos = false

    override val ready: Boolean
        get() = running && appRegistered && hostDevice != null

    private val radioReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            when (intent.action) {
                BluetoothAdapter.ACTION_STATE_CHANGED -> {
                    val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
                    onHandler {
                        if (!running) return@onHandler
                        when (state) {
                            BluetoothAdapter.STATE_OFF, BluetoothAdapter.STATE_TURNING_OFF -> {
                                radioOn = false
                                tearDownHid()
                                listener.onConnectionChanged(false)
                                listener.onStatus("Bluetooth is off")
                            }
                            BluetoothAdapter.STATE_ON -> {
                                radioOn = true
                                if (running) openHidProfile()
                            }
                        }
                    }
                }
                BluetoothDevice.ACTION_BOND_STATE_CHANGED -> {
                    val bondState = intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.ERROR)
                    val device = intent.getParcelableExtra(
                        BluetoothDevice.EXTRA_DEVICE,
                        BluetoothDevice::class.java,
                    ) ?: return
                    onHandler {
                        if (!running) return@onHandler
                        if (bondState == BluetoothDevice.BOND_NONE) {
                            reconnect.unbonded(device.address)
                            if (reconnect.retryHost == null) handler.removeCallbacks(retryRunnable)
                            return@onHandler
                        }
                        if (bondState == BluetoothDevice.BOND_BONDED && hostDevice == device) {
                            reconnect.connected(device.address, SystemClock.elapsedRealtime())
                            return@onHandler
                        }
                        if (bondState != BluetoothDevice.BOND_BONDED || !radioOn || !appRegistered ||
                            hostDevice != null || reconnect.retryHost != null ||
                            !reconnect.eligible(device.address, hostClass(device), SystemClock.elapsedRealtime())
                        ) {
                            return@onHandler
                        }
                        // Give the newly paired PC 1.5s to open the HID L2CAP channel first;
                        // step in only if it hasn't connected yet.
                        handler.removeCallbacks(postBondConnectRunnable)
                        handler.postDelayed(postBondConnectRunnable, POST_BOND_CONNECT_DELAY_MS)
                    }
                }
            }
        }
    }

    private inner class HidServiceListener : BluetoothProfile.ServiceListener {
        override fun onServiceConnected(profile: Int, rawProxy: BluetoothProfile) {
            if (profile != BluetoothProfile.HID_DEVICE) return
            val hid = rawProxy as? BluetoothHidDevice ?: return
            onHandler {
                if (profileListener !== this || !running || !radioOn) {
                    if (proxy !== hid) closeProxyOnly(hid)
                    return@onHandler
                }
                if (proxy != null && proxy !== hid) {
                    closeProxyOnly(proxy)
                }
                proxy = hid
                triedQosFallback = false
                registerHidApp(hid, useQos = true)
            }
        }

        override fun onServiceDisconnected(profile: Int) {
            if (profile != BluetoothProfile.HID_DEVICE) return
            onHandler {
                if (profileListener !== this) return@onHandler
                profileListener = null
                val wasReady = ready
                singleAttemptOnRegistration = false
                proxy = null
                appRegistered = false
                hostDevice = null
                closeRegistration()
                resetLinkState()
                if (wasReady) listener.onConnectionChanged(false)
                if (running && radioOn) {
                    listener.onStatus("HID service reset")
                    openHidProfile()
                }
            }
        }
    }

    private val hidCallback = object : BluetoothHidDevice.Callback() {
        @SuppressLint("MissingPermission")
        override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, registered: Boolean) {
            if (!running || !radioOn || proxy == null) return
            if (!registered) {
                closeRegistration()
                val wasReady = ready
                appRegistered = false
                hostDevice = null
                resetLinkState()
                if (wasReady) listener.onConnectionChanged(false)
                val hid = proxy
                if (radioOn && registeredWithQos && !triedQosFallback && hid != null) {
                    Log.w(TAG, "OEM rejected HID QoS asynchronously; retrying without QoS")
                    triedQosFallback = true
                    registerHidApp(hid, useQos = false)
                    return
                }
                if (radioOn) listener.onStatus("HID unavailable")
                return
            }

            appRegistered = true
            val singleAttempt = singleAttemptOnRegistration
            singleAttemptOnRegistration = false
            Log.i(TAG, "BluetoothHidDevice registered (qos=$registeredWithQos)")

            val hid = proxy ?: return
            val connected = runCatching { hid.connectedDevices }.getOrDefault(emptyList())
            val now = SystemClock.elapsedRealtime()
            val preferred = connected.firstOrNull { reconnect.eligible(it.address, hostClass(it), now) }
            if (preferred != null && adoptConnectedHost(preferred)) return
            if (connected.any { adoptConnectedHost(it) }) return

            listener.onStatus("HID ready — pair PC")
            tryAutoConnectHost(pluggedDevice, singleAttempt)
        }

        @SuppressLint("MissingPermission")
        override fun onConnectionStateChanged(device: BluetoothDevice, state: Int) {
            Log.i(TAG, "HID host ${device.address} state=$state")
            if (!running || !radioOn || !appRegistered) return
            when (state) {
                BluetoothProfile.STATE_CONNECTED -> adoptConnectedHost(device)
                BluetoothProfile.STATE_CONNECTING -> {
                    if (hostDevice == null) {
                        listener.onStatus("Connecting")
                    }
                }
                BluetoothProfile.STATE_DISCONNECTED -> {
                    if (hostDevice == device || hostDevice == null) {
                        val wasReady = ready
                        if (hostDevice == device) {
                            hostDevice = null
                        }
                        val remaining = runCatching { proxy?.connectedDevices }.getOrNull().orEmpty()
                        if (remaining.any { it != device && adoptConnectedHost(it) }) return
                        if (wasReady) {
                            resetLinkState()
                            listener.onConnectionChanged(false)
                        }
                        listener.onStatus("HID ready — pair PC")
                        if (reconnect.disconnected(device.address)) scheduleRetry()
                    }
                }
            }
        }

        @SuppressLint("MissingPermission")
        override fun onGetReport(device: BluetoothDevice, type: Byte, id: Byte, bufferSize: Int) {
            val hid = proxy ?: return
            try {
                if (type == BluetoothHidDevice.REPORT_TYPE_INPUT &&
                    (id == 0.toByte() || id == HidMotionEngine.HID_REPORT_ID.toByte())
                ) {
                    hid.replyReport(
                        device,
                        BluetoothHidDevice.REPORT_TYPE_INPUT,
                        HidMotionEngine.HID_REPORT_ID.toByte(),
                        engine.currentReportBytes(),
                    )
                } else {
                    hid.reportError(device, BluetoothHidDevice.ERROR_RSP_UNSUPPORTED_REQ)
                }
            } catch (err: SecurityException) {
                Log.w(TAG, "onGetReport permission error", err)
            }
        }

        override fun onSetProtocol(device: BluetoothDevice, protocol: Byte) {
            Log.i(TAG, "HID protocol=$protocol for ${device.address}")
        }

        override fun onVirtualCableUnplug(device: BluetoothDevice) {
            Log.i(TAG, "HID virtual cable unplug for ${device.address}")
            if (!running || !radioOn) return
            reconnect.unplugged(device.address)
            handler.removeCallbacks(retryRunnable)
            handler.removeCallbacks(postBondConnectRunnable)
            if (hostDevice == device) {
                val wasReady = ready
                hostDevice = null
                resetLinkState()
                if (wasReady) listener.onConnectionChanged(false)
                if (running && radioOn && appRegistered) {
                    listener.onStatus("HID ready — pair PC")
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    override fun start() {
        if (running) return
        running = true
        registerRadioReceiver()
        val adapter = bluetoothAdapter()
        if (adapter == null || !adapter.isEnabled) {
            radioOn = false
            listener.onStatus("Bluetooth is off")
            return
        }
        radioOn = true
        openHidProfile()
    }

    override fun requestReconnect() {
        onHandler { reconnectIfIdle(singleAttempt = true) }
    }

    private fun reconnectIfIdle(singleAttempt: Boolean) {
        if (!running || !radioOn || hostDevice != null) return
        val hid = proxy
        when {
            appRegistered -> tryAutoConnectHost(pluggedDevice = null, singleAttempt = singleAttempt)
            hid == null && profileListener == null -> {
                singleAttemptOnRegistration = singleAttempt
                openHidProfile()
            }
            hid != null && registration == null -> {
                singleAttemptOnRegistration = singleAttempt
                registerHidApp(hid, useQos = registeredWithQos)
            }
        }
    }

    /** Called on the runtime handler before requesting discoverability. Keep the Bluetooth bond. */
    @SuppressLint("MissingPermission")
    fun releaseForPairing(durationMs: Long) {
        val previous = reconnect.releaseForPairing(SystemClock.elapsedRealtime(), durationMs)
        handler.removeCallbacks(retryRunnable)
        handler.removeCallbacks(postBondConnectRunnable)
        val hid = proxy
        if (previous != null && hid != null) {
            val active = hostDevice
            val device = active ?: bondedDevices()?.firstOrNull { it.address == previous }
            if (device != null && device.address == previous) {
                if (active == device) {
                    releaseButtons(hid, device)
                    hostDevice = null
                    resetLinkState()
                    listener.onConnectionChanged(false)
                }
                runCatching { hid.disconnect(device) }.onFailure { Log.w(TAG, "release HID host", it) }
            }
        }
        reconnectIfIdle(singleAttempt = false)
    }

    /** Called on [handler] by `PointerRuntime`. */
    override fun send(packet: ByteArray, reliable: Boolean): Boolean {
        if (!ready) return false
        val reports = engine.process(packet)
        if (reports.isEmpty()) return true
        val nowMs = SystemClock.uptimeMillis()
        var nextDelay: Long? = null
        for (report in reports) {
            nextDelay = scheduler.submit(report, nowMs, ::transmitReport)
        }
        scheduleFlush(nextDelay)
        return true
    }

    override fun takeCounters(): SendCounters = scheduler.takeCounters()

    @SuppressLint("MissingPermission")
    override fun dropLinkForTest(reason: String) {
        onHandler {
            Log.w(TAG, "dropping HID link: $reason")
            val active = hostDevice
            hostDevice = null
            resetLinkState()
            if (active != null) {
                runCatching { proxy?.disconnect(active) }
            }
            listener.onLinkFailed(reason)
            listener.onConnectionChanged(false)
        }
    }

    override fun stop() {
        running = false // Stop can arrive on the activity thread ahead of an already-due retry.
        onHandler {
            radioOn = false
            unregisterRadioReceiver()
            tearDownHid()
        }
    }

    private fun openHidProfile() {
        if (profileListener != null) return
        val adapter = bluetoothAdapter()
        if (adapter == null || !adapter.isEnabled) {
            radioOn = false
            listener.onStatus("Bluetooth is off")
            return
        }
        listener.onStatus("Starting BT HID")
        val callback = HidServiceListener()
        profileListener = callback
        val opened = runCatching {
            adapter.getProfileProxy(context, callback, BluetoothProfile.HID_DEVICE)
        }.getOrElse { err ->
            Log.e(TAG, "getProfileProxy(HID_DEVICE) failed", err)
            false
        }
        if (!opened) {
            profileListener = null
            listener.onStatus("BT HID unsupported")
        }
    }

    @SuppressLint("MissingPermission")
    private fun registerHidApp(hid: BluetoothHidDevice, useQos: Boolean) {
        val sdp = BluetoothHidDeviceAppSdpSettings(
            SDP_NAME,
            SDP_DESCRIPTION,
            SDP_PROVIDER,
            BluetoothHidDevice.SUBCLASS1_MOUSE,
            HidMotionEngine.MOUSE_REPORT_DESCRIPTOR,
        )
        val outQos = if (useQos) {
            BluetoothHidDeviceAppQosSettings(
                BluetoothHidDeviceAppQosSettings.SERVICE_BEST_EFFORT,
                QOS_TOKEN_RATE,
                QOS_TOKEN_BUCKET_SIZE,
                QOS_PEAK_BANDWIDTH,
                QOS_LATENCY_US,
                BluetoothHidDeviceAppQosSettings.MAX,
            )
        } else {
            null
        }
        registeredWithQos = useQos
        // Queued callbacks from a closed registration must not restore its host or start a retry.
        val token = Any()
        registration = token
        val executor = Executor { command -> onHandler { if (registration === token) command.run() } }
        val accepted = try {
            hid.registerApp(sdp, null, outQos, executor, hidCallback)
        } catch (err: Exception) {
            Log.w(TAG, "registerApp(useQos=$useQos) threw", err)
            false
        }
        if (!accepted) {
            registration = null
            if (useQos && !triedQosFallback) {
                Log.w(TAG, "registerApp with QoS rejected; falling back to null QoS")
                triedQosFallback = true
                registerHidApp(hid, useQos = false)
            } else {
                listener.onStatus("HID register failed")
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun adoptConnectedHost(device: BluetoothDevice): Boolean {
        val bondState = runCatching { device.bondState }.getOrNull() ?: return false
        val bonded = bondState == BluetoothDevice.BOND_BONDED
        if (!reconnect.connected(device.address, SystemClock.elapsedRealtime(), bonded)) {
            runCatching { proxy?.disconnect(device) }
            return false
        }
        handler.removeCallbacks(retryRunnable)
        val wasConnected = hostDevice != null
        hostDevice = device
        resetLinkState()
        if (!wasConnected) {
            listener.onConnectionChanged(true)
        }
        listener.onStatus("Connected")
        return true
    }

    @SuppressLint("MissingPermission")
    private fun tryAutoConnectHost(pluggedDevice: BluetoothDevice?, singleAttempt: Boolean = false) {
        val hid = proxy ?: return
        if (!running || !radioOn || !appRegistered || hostDevice != null) return
        val bonds = bondedDevices()?.associateBy { it.address } ?: return
        val order = reconnect.candidates(
            bonds.mapValues { hostClass(it.value) }, pluggedDevice?.address, SystemClock.elapsedRealtime(), singleAttempt,
        )
        for (address in order) {
            if (connectHost(hid, bonds.getValue(address))) return
        }
    }

    @SuppressLint("MissingPermission")
    private fun connectHost(hid: BluetoothHidDevice, device: BluetoothDevice): Boolean =
        when (runCatching { hid.getConnectionState(device) }.getOrNull()) {
            BluetoothProfile.STATE_CONNECTED -> adoptConnectedHost(device)
            BluetoothProfile.STATE_CONNECTING -> true
            BluetoothProfile.STATE_DISCONNECTED -> runCatching { hid.connect(device) }.getOrDefault(false)
            else -> false
        }

    /** Off/unavailable adapters can return an empty set. Only a live snapshot can prove unbond. */
    @SuppressLint("MissingPermission")
    private fun bondedDevices(): Set<BluetoothDevice>? = runCatching {
        val adapter = bluetoothAdapter() ?: return null
        if (!adapter.isEnabled) return null
        adapter.bondedDevices?.takeIf { adapter.isEnabled }
    }.getOrNull()

    private fun scheduleRetry() {
        handler.removeCallbacks(retryRunnable)
        reconnect.nextRetryDelayMs()?.let { handler.postDelayed(retryRunnable, it) }
    }

    @SuppressLint("MissingPermission")
    private fun retryLostHost() {
        val address = reconnect.retryHost ?: return
        val hid = proxy ?: return
        if (!running || !radioOn || !appRegistered || hostDevice != null) return
        val bonds = bondedDevices()
        if (bonds != null) {
            val device = bonds.firstOrNull { it.address == address }
            if (device == null) {
                reconnect.unbonded(address)
                return
            }
            connectHost(hid, device)
        }
        scheduleRetry()
    }

    private fun closeRegistration() {
        registration = null
        handler.removeCallbacks(retryRunnable)
        reconnect.transportClosed()
    }

    @SuppressLint("MissingPermission")
    private fun hostClass(device: BluetoothDevice): HidHostClass =
        when (runCatching { device.bluetoothClass?.majorDeviceClass }.getOrNull()) {
            BluetoothClass.Device.Major.COMPUTER -> HidHostClass.COMPUTER
            BluetoothClass.Device.Major.PHONE -> HidHostClass.PHONE
            BluetoothClass.Device.Major.AUDIO_VIDEO -> HidHostClass.AUDIO_VIDEO
            BluetoothClass.Device.Major.WEARABLE -> HidHostClass.WEARABLE
            BluetoothClass.Device.Major.HEALTH -> HidHostClass.HEALTH
            else -> HidHostClass.OTHER
        }

    @SuppressLint("MissingPermission")
    private fun transmitReport(report: HidReport): Boolean {
        val hid = proxy ?: return false
        val target = hostDevice ?: return false
        return try {
            hid.sendReport(target, HidMotionEngine.HID_REPORT_ID, report.toBytes())
        } catch (err: SecurityException) {
            Log.w(TAG, "sendReport permission error", err)
            false
        } catch (err: Exception) {
            Log.w(TAG, "sendReport failed", err)
            false
        }
    }

    private fun flushScheduledReports() {
        if (!ready) {
            scheduler.clear()
            return
        }
        val nextDelay = scheduler.flushDue(SystemClock.uptimeMillis(), ::transmitReport)
        scheduleFlush(nextDelay)
    }

    private fun scheduleFlush(delayMs: Long?) {
        handler.removeCallbacks(flushRunnable)
        if (delayMs != null && ready) {
            handler.postDelayed(flushRunnable, delayMs)
        }
    }

    private fun resetLinkState() {
        handler.removeCallbacks(flushRunnable)
        handler.removeCallbacks(postBondConnectRunnable)
        scheduler.clear()
        engine.resetLink()
    }

    @SuppressLint("MissingPermission")
    private fun tearDownHid() {
        profileListener = null
        singleAttemptOnRegistration = false
        closeRegistration()
        val hid = proxy
        val active = hostDevice
        if (hid != null && active != null) releaseButtons(hid, active)
        hostDevice = null
        appRegistered = false
        resetLinkState()
        if (hid != null) {
            runCatching { hid.unregisterApp() }
                .onFailure { Log.w(TAG, "unregisterApp", it) }
            closeProxyOnly(hid)
        }
        proxy = null
    }

    @SuppressLint("MissingPermission")
    private fun releaseButtons(hid: BluetoothHidDevice, device: BluetoothDevice) {
        if (engine.heldButtons != 0) {
            runCatching { hid.sendReport(device, HidMotionEngine.HID_REPORT_ID, HidReport(0, 0, 0, 0).toBytes()) }
        }
    }

    private fun closeProxyOnly(hid: BluetoothHidDevice?) {
        if (hid == null) return
        runCatching {
            bluetoothAdapter()?.closeProfileProxy(BluetoothProfile.HID_DEVICE, hid)
        }.onFailure {
            Log.w(TAG, "closeProfileProxy", it)
        }
    }

    private fun bluetoothAdapter(): BluetoothAdapter? =
        context.getSystemService(BluetoothManager::class.java)?.adapter

    private fun onHandler(block: () -> Unit) {
        if (handler.looper.isCurrentThread) block() else handler.post(block)
    }

    private fun registerRadioReceiver() {
        if (receiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
        }
        // These two protected broadcasts can originate from the Bluetooth process's own UID.
        context.registerReceiver(radioReceiver, filter, Context.RECEIVER_EXPORTED)
        receiverRegistered = true
    }

    private fun unregisterRadioReceiver() {
        if (!receiverRegistered) return
        try {
            context.unregisterReceiver(radioReceiver)
        } catch (err: IllegalArgumentException) {
            Log.w(TAG, "receiver already unregistered", err)
        }
        receiverRegistered = false
    }

    private companion object {
        const val TAG = "wear-pointer"
        const val SDP_NAME = "Wear Pointer"
        const val SDP_DESCRIPTION = "Spatial BLE & HID Mouse"
        const val SDP_PROVIDER = "WearPointer"
        const val QOS_TOKEN_RATE = 800
        const val QOS_TOKEN_BUCKET_SIZE = 9
        const val QOS_PEAK_BANDWIDTH = 0
        const val QOS_LATENCY_US = 11_250
        const val POST_BOND_CONNECT_DELAY_MS = 1_500L
    }
}

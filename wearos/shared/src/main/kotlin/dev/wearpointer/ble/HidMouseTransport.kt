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
    private val link = HidHostLink<BluetoothDevice>(
        page = ::pageBondedHost,
        cancelPage = ::cancelPendingPage,
        postDelayed = { task, delay -> handler.postDelayed(task, delay) },
        removeCallbacks = handler::removeCallbacks,
        sendButtonsUp = ::sendButtonsUp,
        disconnect = ::disconnectHost,
        resetReports = ::resetLinkState,
        connectionChanged = listener::onConnectionChanged,
    )
    private val flushRunnable = Runnable { flushScheduledReports() }
    private val postBondConnectRunnable = Runnable { tryAutoConnectHost(pluggedDevice = null) }
    private val retryToken = Any()
    private val pairingReleaseRunnable = Runnable { finishPairingRelease() }

    private var proxy: BluetoothHidDevice? = null
    private var pairingDisconnect: BluetoothDevice? = null
    @Volatile private var appRegistered = false
    @Volatile private var running = false
    private var radioOn = false
    private var profileListener: HidServiceListener? = null
    private var registration: Any? = null
    private var receiverRegistered = false
    private var triedQosFallback = false
    private var registeredWithQos = false

    override val ready: Boolean
        get() = running && appRegistered && link.host != null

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
                            if (reconnect.retryHost == null) handler.removeCallbacksAndMessages(retryToken)
                            return@onHandler
                        }
                        if (bondState == BluetoothDevice.BOND_BONDED && link.host == device) {
                            reconnect.connected(device.address)
                            return@onHandler
                        }
                        if (bondState != BluetoothDevice.BOND_BONDED || !radioOn || !appRegistered ||
                            link.host != null || reconnect.retryHost != null ||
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
                proxy = null
                appRegistered = false
                closeRegistration()
                link.clear()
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
                link.clear()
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
            Log.i(TAG, "BluetoothHidDevice registered (qos=$registeredWithQos)")

            val hid = proxy ?: return
            val connected = runCatching { hid.connectedDevices }.getOrDefault(emptyList())
            val now = SystemClock.elapsedRealtime()
            val preferred = connected.firstOrNull { reconnect.eligible(it.address, hostClass(it), now) }
            if (preferred != null && adoptConnectedHost(preferred)) return
            if (connected.any { adoptConnectedHost(it) }) return

            listener.onStatus("HID ready — pair PC")
            tryAutoConnectHost(pluggedDevice)
        }

        @SuppressLint("MissingPermission")
        override fun onConnectionStateChanged(device: BluetoothDevice, state: Int) {
            Log.i(TAG, "HID host ${device.address} state=$state")
            if (!running || !radioOn || !appRegistered) return
            when (state) {
                BluetoothProfile.STATE_CONNECTED -> adoptConnectedHost(device)
                BluetoothProfile.STATE_CONNECTING -> {
                    if (link.host == null) {
                        listener.onStatus("Connecting")
                    }
                }
                BluetoothProfile.STATE_DISCONNECTED -> {
                    val active = link.host
                    if (active != null && active != device) return
                    val releasedForPairing = pairingDisconnect == device
                    if (releasedForPairing) pairingDisconnect = null
                    if (active != null) link.clear()
                    val remaining = runCatching { proxy?.connectedDevices }.getOrNull().orEmpty()
                    if (remaining.any { it != device && adoptConnectedHost(it) }) return
                    if (active != null) listener.onConnectionChanged(false)
                    listener.onStatus("HID ready — pair PC")
                    when {
                        reconnect.disconnected(device.address, SystemClock.elapsedRealtime()) ->
                            scheduleRetry(device, reconnect.nextRetryDelayMs())
                        releasedForPairing -> reconnectIfIdle()
                        else -> link.pageFailed(device)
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
                        if (link.releasingForPairing) HidReport(0, 0, 0, 0).toBytes() else engine.currentReportBytes(),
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
            handler.removeCallbacksAndMessages(retryToken)
            handler.removeCallbacks(postBondConnectRunnable)
            if (link.host == device) {
                val wasReady = ready
                link.clear()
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
        onHandler { reconnectIfIdle() }
    }

    private fun reconnectIfIdle() {
        if (!running || !radioOn || link.host != null) return
        val hid = proxy
        when {
            appRegistered -> tryAutoConnectHost(pluggedDevice = null)
            hid == null && profileListener == null -> openHidProfile()
            hid != null && registration == null -> registerHidApp(hid, useQos = registeredWithQos)
        }
    }

    /** Called on the runtime handler before requesting discoverability. Keep the Bluetooth bond. */
    @SuppressLint("MissingPermission")
    fun releaseForPairing(durationMs: Long) {
        val active = link.host
        val previous = reconnect.releaseForPairing(SystemClock.elapsedRealtime(), durationMs, active?.address)
        link.cancelWalk()
        handler.removeCallbacksAndMessages(retryToken)
        handler.removeCallbacks(postBondConnectRunnable)
        if (active != null) {
            pairingDisconnect = active
            finishPairingRelease()
            return
        }
        if (previous != null) bondedDevices()?.firstOrNull { it.address == previous }?.let(::disconnectHost)
        reconnectIfIdle()
    }

    @SuppressLint("MissingPermission")
    private fun finishPairingRelease() {
        handler.removeCallbacks(pairingReleaseRunnable)
        if (!running || !radioOn || !appRegistered) return
        val device = link.host ?: return
        when (link.releaseForPairing(SystemClock.uptimeMillis())) {
            HidPairingRelease.RETRY ->
                handler.postDelayed(pairingReleaseRunnable, HidReportScheduler.CRITICAL_BACKOFF_MS)
            HidPairingRelease.DISCONNECT_REQUESTED -> {
                // A second host can be paged once Android frees the single HID link.
                if (pairingDisconnect == device &&
                    runCatching { proxy?.getConnectionState(device) }.getOrNull() == BluetoothProfile.STATE_DISCONNECTED
                ) {
                    pairingDisconnect = null
                    reconnectIfIdle()
                }
            }
            HidPairingRelease.REOPEN_PROFILE -> {
                Log.w(TAG, "HID disconnect refused; reopening the profile for pairing")
                tearDownHid()
                listener.onConnectionChanged(false)
                if (running && radioOn) openHidProfile()
            }
        }
    }

    /** Called on [handler] by `PointerRuntime`. */
    override fun send(packet: ByteArray, reliable: Boolean): Boolean {
        if (!ready || link.releasingForPairing) return false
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
            val active = link.host
            link.clear()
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
        if (link.host == device) return true
        val bondState = runCatching { device.bondState }.getOrNull() ?: return false
        val bonded = bondState == BluetoothDevice.BOND_BONDED
        reconnect.connected(device.address, bonded)
        pairingDisconnect = null
        handler.removeCallbacksAndMessages(retryToken)
        link.adopt(device)
        listener.onStatus("Connected")
        return true
    }

    @SuppressLint("MissingPermission")
    private fun tryAutoConnectHost(pluggedDevice: BluetoothDevice?) {
        if (!running || !radioOn || !appRegistered || link.host != null) return
        val bonds = bondedDevices()?.associateBy { it.address } ?: return link.cancelWalk()
        val order = reconnect.candidates(
            bonds.mapValues { hostClass(it.value) }, pluggedDevice?.address, SystemClock.elapsedRealtime(),
        )
        link.startWalk(order.map(bonds::getValue))
    }

    @SuppressLint("MissingPermission")
    private fun pageBondedHost(device: BluetoothDevice): Boolean {
        val hid = proxy ?: return false
        if (!running || !radioOn || !appRegistered || link.host != null) return false
        if (runCatching { device.bondState }.getOrNull() != BluetoothDevice.BOND_BONDED) return false
        return connectHost(hid, device).pending == true
    }

    @SuppressLint("MissingPermission")
    private fun connectHost(hid: BluetoothHidDevice, device: BluetoothDevice): HidPageResult =
        when (runCatching { hid.getConnectionState(device) }.getOrNull()) {
            BluetoothProfile.STATE_CONNECTED -> {
                adoptConnectedHost(device)
                HidPageResult.NO_PAGE
            }
            BluetoothProfile.STATE_CONNECTING -> HidPageResult.ALREADY_CONNECTING
            BluetoothProfile.STATE_DISCONNECTED -> {
                val started = runCatching { hid.connect(device) }.getOrDefault(false)
                if (started) HidPageResult.STARTED else HidPageResult.NO_PAGE
            }
            null -> HidPageResult.UNKNOWN
            else -> HidPageResult.NO_PAGE
        }

    @SuppressLint("MissingPermission")
    private fun cancelPendingPage(device: BluetoothDevice) {
        val hid = proxy ?: return
        if (!running || !radioOn || !appRegistered || link.host != null) return
        // CONNECTED may already be visible in the stack while its callback is queued on our handler.
        if (runCatching { hid.getConnectionState(device) }.getOrNull() == BluetoothProfile.STATE_CONNECTED) {
            adoptConnectedHost(device)
        } else if (!disconnectHost(device)) {
            Log.w(TAG, "HID page cancellation refused")
        }
    }

    /** Off/unavailable adapters can return an empty set. Only a live snapshot can prove unbond. */
    @SuppressLint("MissingPermission")
    private fun bondedDevices(): Set<BluetoothDevice>? = runCatching {
        val adapter = bluetoothAdapter() ?: return null
        if (!adapter.isEnabled) return null
        adapter.bondedDevices?.takeIf { adapter.isEnabled }
    }.getOrNull()

    private fun scheduleRetry(device: BluetoothDevice, delayMs: Long?) {
        handler.removeCallbacksAndMessages(retryToken)
        if (delayMs != null) handler.postDelayed({ retryLostHost(device) }, retryToken, delayMs)
    }

    @SuppressLint("MissingPermission")
    private fun retryLostHost(device: BluetoothDevice) {
        if (reconnect.retryHost != device.address) return
        val hid = proxy ?: return
        if (!running || !radioOn || !appRegistered || link.host != null) return
        // A resume may have started a walk to the same host. The retry budget now owns its deadline.
        link.cancelWalk()
        val bonds = bondedDevices()
        if (bonds != null && device !in bonds) {
            reconnect.unbonded(device.address)
            return
        }
        val nextDelay = reconnect.retryTick(
            page = { if (bonds == null) HidPageResult.UNKNOWN else connectHost(hid, device) },
            cancelPage = { cancelPendingPage(device) },
        )
        scheduleRetry(device, nextDelay)
    }

    private fun closeRegistration() {
        pairingDisconnect = null
        registration = null
        handler.removeCallbacksAndMessages(retryToken)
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
        val target = link.host ?: return false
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
        if (!ready || link.releasingForPairing) {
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
        handler.removeCallbacks(pairingReleaseRunnable)
        handler.removeCallbacks(postBondConnectRunnable)
        scheduler.clear()
        engine.resetLink()
    }

    @SuppressLint("MissingPermission")
    private fun tearDownHid() {
        profileListener = null
        closeRegistration()
        val hid = proxy
        val active = link.host
        if (active != null && (engine.heldButtons != 0 || link.releasingForPairing)) sendButtonsUp(active)
        appRegistered = false
        link.clear()
        if (hid != null) {
            runCatching { hid.unregisterApp() }
                .onFailure { Log.w(TAG, "unregisterApp", it) }
            closeProxyOnly(hid)
        }
        proxy = null
    }

    @SuppressLint("MissingPermission")
    private fun sendButtonsUp(device: BluetoothDevice): Boolean = runCatching {
        proxy?.sendReport(device, HidMotionEngine.HID_REPORT_ID, HidReport(0, 0, 0, 0).toBytes()) == true
    }.getOrDefault(false)

    @SuppressLint("MissingPermission")
    private fun disconnectHost(device: BluetoothDevice): Boolean {
        val hid = proxy ?: return false
        return runCatching {
            hid.disconnect(device) || when (hid.getConnectionState(device)) {
                BluetoothProfile.STATE_DISCONNECTING, BluetoothProfile.STATE_DISCONNECTED -> true
                else -> false
            }
        }.getOrElse { Log.w(TAG, "release HID host", it); false }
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

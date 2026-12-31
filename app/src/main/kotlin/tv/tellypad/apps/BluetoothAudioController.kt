package tv.tellypad.apps

import android.annotation.SuppressLint
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import androidx.core.content.ContextCompat
import com.mikelward.androidlog.safe
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import tv.tellypad.core.AudioDevice
import tv.tellypad.core.BluetoothAudio
import tv.tellypad.core.PairedBluetoothAudio
import tv.tellypad.core.PairedBluetoothAudio.ConnectionState
import tv.tellypad.core.TellypadLog
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume

/** Reads paired Bluetooth audio devices and toggles A2DP connections off the main thread. */
interface BluetoothAudioController {
    fun hasPermission(): Boolean
    suspend fun pairedDevices(): List<PairedBluetoothAudio>
    suspend fun setConnected(address: String, connect: Boolean): Boolean
    fun changes(): Flow<Unit>
}

/**
 * Android Bluetooth audio controller using only normal `BLUETOOTH_CONNECT` (no Shizuku).
 * Connects/disconnects A2DP via `@UnsupportedAppUsage` `BluetoothA2dp.connect` / `disconnect`,
 * whose binder service in AOSP checks only `BLUETOOTH_CONNECT`.
 */
class AndroidBluetoothAudioController(
    private val context: Context,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val readBattery: (BluetoothDevice) -> Int? = ::readBluetoothBattery,
    private val invokeA2dp: (BluetoothProfile, String, BluetoothDevice) -> Boolean = ::invokeA2dpMethod,
    private val releaseA2dpProxy: (BluetoothAdapter, BluetoothProfile) -> Unit = { adapter, proxy ->
        adapter.closeProfileProxy(BluetoothProfile.A2DP, proxy)
    },
    private val acquireA2dpProxy: suspend (BluetoothAdapter) -> BluetoothProfile? = { adapter ->
        bindA2dpProxy(context, adapter, closeProxy = releaseA2dpProxy)
    },
    private val readActiveAudioAddresses: () -> Set<String> = { activeBluetoothAudioAddresses(context) },
) : BluetoothAudioController {

    override fun hasPermission(): Boolean = hasBluetoothPermission(context)

    @SuppressLint("MissingPermission")
    override suspend fun pairedDevices(): List<PairedBluetoothAudio> = withContext(io) {
        if (!hasPermission()) return@withContext emptyList()
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return@withContext emptyList()
        val enabled = try {
            adapter.isEnabled
        } catch (e: SecurityException) {
            TellypadLog.failure(e, "bluetooth: adapter state query not permitted")
            return@withContext emptyList()
        }
        if (!enabled) return@withContext emptyList()

        val bonded = try {
            adapter.bondedDevices.orEmpty()
        } catch (e: SecurityException) {
            TellypadLog.failure(e, "bluetooth: bonded devices query not permitted")
            return@withContext emptyList()
        }
        val activeAudioAddresses = readActiveAudioAddresses()
        val proxy = acquireA2dpProxy(adapter)
        val result = try {
            bonded.mapNotNull { device ->
                val address = normalizeAddress(device.address) ?: return@mapNotNull null
                val name = try {
                    device.name?.trim()?.ifEmpty { null }
                } catch (e: SecurityException) {
                    TellypadLog.failure(e, "bluetooth: device name query not permitted")
                    null
                } ?: return@mapNotNull null
                val majorClass = try {
                    device.bluetoothClass?.majorDeviceClass ?: 0
                } catch (e: SecurityException) {
                    TellypadLog.failure(e, "bluetooth: device class query not permitted")
                    0
                }
                val uuids = try {
                    device.uuids?.map { it.uuid.toString().lowercase(Locale.US) }.orEmpty()
                } catch (e: SecurityException) {
                    TellypadLog.failure(e, "bluetooth: device UUID query not permitted")
                    emptyList()
                }
                val a2dpState = proxy?.let { profile ->
                    try {
                        profile.getConnectionState(device)
                    } catch (e: SecurityException) {
                        TellypadLog.failure(e, "bluetooth: A2DP state query not permitted")
                        BluetoothProfile.STATE_DISCONNECTED
                    }
                } ?: BluetoothProfile.STATE_DISCONNECTED
                val isAudioConnected = address in activeAudioAddresses || a2dpState == BluetoothProfile.STATE_CONNECTED
                if (!BluetoothAudio.isAudioDevice(majorClass, uuids, isAudioConnected)) return@mapNotNull null

                val state = when (a2dpState) {
                    BluetoothProfile.STATE_CONNECTED -> ConnectionState.CONNECTED
                    BluetoothProfile.STATE_CONNECTING -> ConnectionState.CONNECTING
                    BluetoothProfile.STATE_DISCONNECTING -> ConnectionState.DISCONNECTING
                    else -> if (address in activeAudioAddresses) ConnectionState.CONNECTED else ConnectionState.DISCONNECTED
                }
                val battery = if (state == ConnectionState.CONNECTED) readBattery(device) else null
                PairedBluetoothAudio(
                    address = address,
                    name = name,
                    state = state,
                    batteryPercent = battery,
                )
            }
        } finally {
            if (proxy != null) {
                closeProxySafely(adapter, proxy, releaseA2dpProxy)
            }
        }
        BluetoothAudio.arrange(result).also {
            TellypadLog.event("bluetooth: %s paired audio devices", safe(it.size))
        }
    }

    @SuppressLint("MissingPermission")
    override suspend fun setConnected(address: String, connect: Boolean): Boolean = withContext(io) {
        val action = if (connect) "connect" else "disconnect"
        if (!hasPermission()) {
            TellypadLog.warning("bluetooth: %s skipped without permission", safe(action))
            return@withContext false
        }
        val normalized = normalizeAddress(address)
        if (normalized == null || !BluetoothAdapter.checkBluetoothAddress(normalized)) {
            TellypadLog.warning("bluetooth: %s skipped for invalid address", safe(action))
            return@withContext false
        }
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
        if (adapter == null) {
            TellypadLog.warning("bluetooth: %s skipped with no adapter", safe(action))
            return@withContext false
        }
        val device = try {
            adapter.getRemoteDevice(normalized)
        } catch (e: IllegalArgumentException) {
            TellypadLog.failure(e, "bluetooth: couldn't look up remote device")
            return@withContext false
        }
        val proxy = acquireA2dpProxy(adapter)
        if (proxy == null) {
            TellypadLog.warning("bluetooth: %s failed, A2DP profile unavailable", safe(action))
            return@withContext false
        }
        try {
            val accepted = invokeA2dp(proxy, action, device)
            TellypadLog.event("bluetooth: %s %s", safe(action), safe(if (accepted) "accepted" else "refused"))
            accepted
        } catch (e: SecurityException) {
            TellypadLog.failure(e, "bluetooth: %s not permitted", safe(action))
            false
        } catch (e: ReflectiveOperationException) {
            TellypadLog.failure(e, "bluetooth: %s method unavailable", safe(action))
            false
        } catch (e: IllegalArgumentException) {
            TellypadLog.failure(e, "bluetooth: %s rejected arguments", safe(action))
            false
        } finally {
            closeProxySafely(adapter, proxy, releaseA2dpProxy)
        }
    }

    override fun changes(): Flow<Unit> = callbackFlow {
        val audio = context.getSystemService(AudioManager::class.java)
        val audioCallback = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) {
                trySend(Unit)
            }

            override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) {
                trySend(Unit)
            }
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                trySend(Unit)
            }
        }
        val filter = IntentFilter().apply {
            addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(ACTION_BATTERY_LEVEL_CHANGED)
        }
        audio?.registerAudioDeviceCallback(audioCallback, null)
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
        awaitClose {
            audio?.unregisterAudioDeviceCallback(audioCallback)
            try {
                context.unregisterReceiver(receiver)
            } catch (e: IllegalArgumentException) {
                TellypadLog.failure(e, "bluetooth: change receiver already unregistered")
            }
        }
    }.conflate().flowOn(io)
}

private fun closeProxySafely(
    adapter: BluetoothAdapter,
    proxy: BluetoothProfile,
    closeProxy: (BluetoothAdapter, BluetoothProfile) -> Unit,
) {
    try {
        closeProxy(adapter, proxy)
    } catch (e: IllegalArgumentException) {
        TellypadLog.failure(e, "bluetooth: closing A2DP proxy failed")
    }
}

private fun activeBluetoothAudioAddresses(context: Context): Set<String> {
    val audio = context.getSystemService(AudioManager::class.java) ?: return emptySet()
    return audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        .filter { kindOf(it.type) == AudioDevice.Kind.BLUETOOTH }
        .mapNotNull { normalizeAddress(it.address) }
        .toSet()
}

internal suspend fun bindA2dpProxy(
    context: Context,
    adapter: BluetoothAdapter,
    timeoutMs: Long = A2DP_PROXY_TIMEOUT_MS,
    requestProxy: (BluetoothProfile.ServiceListener) -> Boolean = { listener ->
        adapter.getProfileProxy(context.applicationContext, listener, BluetoothProfile.A2DP)
    },
    closeProxy: (BluetoothAdapter, BluetoothProfile) -> Unit = { btAdapter, proxy ->
        btAdapter.closeProfileProxy(BluetoothProfile.A2DP, proxy)
    },
): BluetoothProfile? {
    val delivered = AtomicReference<BluetoothProfile?>(null)
    val handedOff = AtomicBoolean(false)
    return try {
        val proxy = withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine<BluetoothProfile?> { cont ->
                val finished = AtomicBoolean(false)
                val listener = object : BluetoothProfile.ServiceListener {
                    override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                        if (profile != BluetoothProfile.A2DP) return
                        if (finished.compareAndSet(false, true)) {
                            delivered.set(proxy)
                            cont.resume(proxy) { _, _, _ ->
                                // Cancellation won after resume: close if still unclaimed.
                                delivered.getAndSet(null)?.let { closeProxySafely(adapter, it, closeProxy) }
                            }
                        } else {
                            // Timed out or cancelled before connection arrived: close immediately so we don't leak.
                            closeProxySafely(adapter, proxy, closeProxy)
                        }
                    }

                    override fun onServiceDisconnected(profile: Int) = Unit
                }
                cont.invokeOnCancellation {
                    finished.set(true)
                    delivered.getAndSet(null)?.let { closeProxySafely(adapter, it, closeProxy) }
                }
                val started = try {
                    requestProxy(listener)
                } catch (e: SecurityException) {
                    TellypadLog.failure(e, "bluetooth: A2DP proxy request not permitted")
                    false
                }
                if (!started && finished.compareAndSet(false, true)) {
                    cont.resume(null)
                }
            }
        }
        if (proxy != null && delivered.compareAndSet(proxy, null)) {
            handedOff.set(true)
            proxy
        } else {
            null
        }
    } finally {
        if (!handedOff.get()) {
            delivered.getAndSet(null)?.let { closeProxySafely(adapter, it, closeProxy) }
        }
    }
}

private fun invokeA2dpMethod(proxy: BluetoothProfile, methodName: String, device: BluetoothDevice): Boolean {
    val method = proxy.javaClass.getMethod(methodName, BluetoothDevice::class.java)
    return (method.invoke(proxy, device) as? Boolean) == true
}

private const val A2DP_PROXY_TIMEOUT_MS = 2_000L

package tv.tellypad.core

/** A paired Bluetooth audio device shown in Home's headphones overlay. */
data class PairedBluetoothAudio(
    val address: String,
    val name: String,
    val state: ConnectionState,
    /** Battery percentage (0..100) reported by the device while connected, or null if unknown. */
    val batteryPercent: Int? = null,
) {
    enum class ConnectionState { CONNECTED, CONNECTING, DISCONNECTING, DISCONNECTED }

    /** Battery percentage clamped to 0..100 when valid, or null when absent/invalid. */
    val validBatteryPercent: Int?
        get() = batteryPercent?.takeIf { it in 0..100 }
}

/** Pure filtering, sorting, and order-preserving helpers for paired Bluetooth audio devices. */
object BluetoothAudio {
    /** Bluetooth Major Device Class: Audio/Video (headphones, speakers, soundbars). */
    const val MAJOR_AUDIO_VIDEO: Int = 0x0400

    /** Standard Bluetooth audio service UUIDs (A2DP sink, Headset, Hands-Free, LE Audio, Hearing Aid). */
    val AUDIO_UUIDS: Set<String> = setOf(
        "0000110b-0000-1000-8000-00805f9b34fb", // A2DP Audio Sink
        "00001108-0000-1000-8000-00805f9b34fb", // Headset (HSP)
        "0000111e-0000-1000-8000-00805f9b34fb", // Hands-Free (HFP)
        "0000184e-0000-1000-8000-00805f9b34fb", // Audio Stream Control (LE Audio)
        "00001850-0000-1000-8000-00805f9b34fb", // Published Audio Capabilities (LE Audio)
        "0000fdf0-0000-1000-8000-00805f9b34fb", // ASHA Hearing Aid
    )

    /**
     * Whether a bonded Bluetooth device is an audio output (headphones, earbuds, speaker, soundbar)
     * rather than a TV remote, keyboard, or gamepad.
     */
    fun isAudioDevice(
        majorClass: Int,
        serviceUuids: Collection<String>,
        isConnectedAudio: Boolean,
    ): Boolean {
        if (isConnectedAudio) return true
        if (majorClass == MAJOR_AUDIO_VIDEO) return true
        return serviceUuids.any { it.lowercase() in AUDIO_UUIDS }
    }

    /** Deduplicates by normalized address and orders connected devices first, then by name. */
    fun arrange(devices: List<PairedBluetoothAudio>): List<PairedBluetoothAudio> {
        val byAddress = LinkedHashMap<String, PairedBluetoothAudio>()
        for (device in devices) {
            val address = normalizeAddress(device.address) ?: continue
            val name = device.name.trim().ifEmpty { continue }
            val cleaned = device.copy(
                address = address,
                name = name,
                batteryPercent = device.validBatteryPercent,
            )
            val existing = byAddress[address]
            if (existing == null || priorityOf(cleaned.state) < priorityOf(existing.state) ||
                (existing.validBatteryPercent == null && cleaned.validBatteryPercent != null)
            ) {
                byAddress[address] = cleaned.copy(
                    batteryPercent = cleaned.validBatteryPercent ?: existing?.validBatteryPercent,
                )
            }
        }
        return byAddress.values.sortedWith(
            compareBy<PairedBluetoothAudio>({ priorityOf(it.state) }, { it.name.lowercase() }, { it.address }),
        )
    }

    /**
     * Keeps already-shown rows in [pinnedAddresses] order so connecting or disconnecting a device
     * doesn't jump rows under the user's selection while the overlay is open. Newly paired devices
     * are appended at the end in [arrange] order.
     */
    fun preserveOrder(
        pinnedAddresses: List<String>,
        latest: List<PairedBluetoothAudio>,
    ): List<PairedBluetoothAudio> {
        val arranged = arrange(latest)
        if (pinnedAddresses.isEmpty()) return arranged
        val byAddress = arranged.associateBy { it.address }
        val kept = pinnedAddresses.mapNotNull { byAddress[it] }
        val keptSet = kept.mapTo(HashSet()) { it.address }
        return kept + arranged.filterNot { it.address in keptSet }
    }

    private fun priorityOf(state: PairedBluetoothAudio.ConnectionState): Int = when (state) {
        PairedBluetoothAudio.ConnectionState.CONNECTED -> 0
        PairedBluetoothAudio.ConnectionState.CONNECTING,
        PairedBluetoothAudio.ConnectionState.DISCONNECTING,
        -> 1
        PairedBluetoothAudio.ConnectionState.DISCONNECTED -> 2
    }

    private fun normalizeAddress(raw: String): String? =
        raw.trim().uppercase().takeIf { it.isNotEmpty() && it != "00:00:00:00:00:00" }
}

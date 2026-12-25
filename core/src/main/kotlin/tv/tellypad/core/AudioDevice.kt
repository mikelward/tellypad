package tv.tellypad.core

/** A Bluetooth audio device paired with this TV. */
data class PairedAudioDevice(
    val name: String,
    val connected: Boolean = false,
    /** Battery percentage (0..100) when connected and reported by the device, or null. */
    val batteryPercent: Int? = null,
) {
    fun label(connectedLabel: String): String = when {
        connected && batteryPercent != null && batteryPercent in 0..100 -> "$name · $connectedLabel · $batteryPercent%"
        connected -> "$name · $connectedLabel"
        else -> name
    }
}

/** Something sound can come out of. [name] is what the device calls itself. */
data class AudioDevice(
    val kind: Kind,
    val name: String,
    /** Battery percentage (0..100) reported by the device, or null if unknown. */
    val batteryPercent: Int? = null,
) {
    /** In the order Android prefers them when several are connected. */
    enum class Kind { BLUETOOTH, WIRED, SOUNDBAR, BUILT_IN }

    /** Display text for Home's top bar, adding the battery percentage when known. */
    fun label(): String = if (batteryPercent != null && batteryPercent in 0..100) "$name · $batteryPercent%" else name

    companion object {
        /**
         * The device to name on Home, or null for the TV's own speakers. A soundbar that gives
         * no name of its own, or the TV's ([tvName]), isn't worth naming.
         */
        fun toShow(devices: List<AudioDevice>, tvName: String): AudioDevice? = devices
            .filter { it.kind != Kind.BUILT_IN && it.name.isNotBlank() && !it.name.equals(tvName, ignoreCase = true) }
            .minByOrNull { it.kind }

        /** Deduplicates paired audio devices by name and puts connected devices first. */
        fun sortPaired(devices: List<PairedAudioDevice>): List<PairedAudioDevice> {
            val byKey = LinkedHashMap<String, PairedAudioDevice>()
            for (device in devices) {
                val trimmed = device.name.trim()
                if (trimmed.isEmpty()) continue
                val clean = device.copy(name = trimmed)
                val key = trimmed.lowercase()
                val existing = byKey[key]
                if (existing == null || (!existing.connected && clean.connected)) {
                    byKey[key] = clean
                } else if (existing.batteryPercent == null && clean.batteryPercent != null) {
                    byKey[key] = existing.copy(batteryPercent = clean.batteryPercent)
                }
            }
            return byKey.values.sortedWith(compareByDescending<PairedAudioDevice> { it.connected }.thenBy { it.name.lowercase() })
        }
    }
}

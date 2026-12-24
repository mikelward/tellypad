package tv.tellypad.core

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
    }
}

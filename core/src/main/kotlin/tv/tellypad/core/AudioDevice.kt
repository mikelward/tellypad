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

    /** Validated battery percentage (0..100), or null when unknown or out of range. */
    val validBatteryPercent: Int?
        get() = batteryPercent?.takeIf { it in 0..100 }

    /** Trailing battery text for Home's top bar, or null when battery is unknown. */
    fun batterySuffix(): String? = validBatteryPercent?.let { " · $it%" }

    /**
     * Shorter device name with a leading possessive prefix for [activeProfileName] removed
     * (e.g. "Alex's AirPods" -> "AirPods"), or null if [name] doesn't start with one or
     * nothing would remain.
     */
    fun nameWithoutProfilePrefix(activeProfileName: String?): String? {
        val profile = activeProfileName?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val trimmed = name.trim()
        if (!trimmed.startsWith(profile, ignoreCase = true)) return null
        val rest = trimmed.substring(profile.length)
        val afterPossessive = when {
            rest.startsWith("'s", ignoreCase = true) -> rest.substring(2)
            rest.startsWith("\u2019s", ignoreCase = true) -> rest.substring(2)
            profile.endsWith("s", ignoreCase = true) && (rest.startsWith("'") || rest.startsWith("\u2019")) -> rest.substring(1)
            else -> return null
        }
        if (afterPossessive.isEmpty() || !afterPossessive[0].isWhitespace()) return null
        return afterPossessive.trimStart().takeIf { it.isNotEmpty() }
    }

    /** Display text for Home's top bar, adding the battery percentage when known. */
    fun label(): String = batterySuffix()?.let { "$name$it" } ?: name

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

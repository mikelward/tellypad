package tv.tellypad.core

/**
 * What a bug report says besides the log: the build, the device and which features are on, as
 * on/off answers and counts. Never a title, a search, a key, an address or a device's own name.
 */
object BugReport {
    const val FILENAME = "tellypad-bug-report.txt"

    data class Device(val version: String, val model: String, val sdk: Int, val isTv: Boolean)

    /** [features] are what's on or off, in order; [logLines] come last, newest at the end. */
    fun section(device: Device, features: List<Pair<String, Boolean>>, appCount: Int, logLines: List<String>): String = buildString {
        appendLine("Tellypad ${device.version} on ${device.model}, Android SDK ${device.sdk}, ${if (device.isTv) "TV" else "not a TV"}")
        appendLine("Turned on: ${features.filter { it.second }.joinToString { it.first }.ifEmpty { "nothing" }}")
        appendLine("Turned off: ${features.filterNot { it.second }.joinToString { it.first }.ifEmpty { "nothing" }}")
        appendLine("Installed apps: $appCount")
        appendLine()
        appendLine("--- log ---")
        logLines.forEach(::appendLine)
    }.trimEnd()

    /**
     * [report] without what its exceptions said, keeping their types and stack traces. Android and
     * the libraries quote what they were given: an address with a key in it, a server's name, a link.
     */
    fun withoutExceptionMessages(report: String): String =
        report.lineSequence().joinToString("\n") { EXCEPTION.matchEntire(it)?.run { groupValues[1] } ?: it }

    /**
     * An exception's own line: its type, then `: ` and its message. The log's other lines start
     * with a time or a tab, so none has its first colon straight after its first word.
     */
    private val EXCEPTION = Regex("""((?:Caused by: |\tSuppressed: )?\S+): .*""")
}

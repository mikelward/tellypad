package tv.tellypad.core

import kotlinx.serialization.Serializable

/** Something to say before [title] starts on [channelName]. */
@Serializable
data class Reminder(
    /** The [GuideChannel.key] it was set on. */
    val channelKey: String,
    val channelName: String,
    val title: String,
    val startMillis: Long,
    val endMillis: Long,
)

object Reminders {
    /**
     * How long before the start a reminder can come. Android picks the moment: it takes no less than
     * this from an app without access to exact alarms.
     */
    const val WINDOW = 10 * 60_000L

    /** Not once it's so close that the reminder could be late. */
    fun canRemind(program: GuideProgram, now: Long): Boolean = program.startMillis - now > WINDOW

    fun of(channel: GuideChannel, program: GuideProgram) =
        Reminder(channel.key, channel.channel.name, program.title, program.startMillis, program.endMillis)

    /** When what's to be reminded of starts, by the [GuideChannel.key] it's on. */
    fun byChannel(reminders: List<Reminder>): Map<String, Set<Long>> =
        reminders.groupingBy { it.channelKey }.fold(emptySet()) { starts, reminder -> starts + reminder.startMillis }

    /** Sets [reminder], in place of any for the same time on the same channel. */
    fun set(reminders: List<Reminder>, reminder: Reminder): List<Reminder> =
        cancel(reminders, reminder.channelKey, reminder.startMillis) + reminder

    fun cancel(reminders: List<Reminder>, channelKey: String, startMillis: Long): List<Reminder> =
        reminders.filterNot { it.channelKey == channelKey && it.startMillis == startMillis }

    /** When to look for something [due] next, at the earliest, or null if nothing's left to remind of. */
    fun nextCheck(reminders: List<Reminder>, now: Long): Long? =
        reminders.filter { it.endMillis > now }.minOfOrNull { maxOf(it.startMillis - WINDOW, now) }

    /** What to say at [now], soonest first. Something already on counts, as the TV may have been off when it began. */
    fun due(reminders: List<Reminder>, now: Long): List<Reminder> =
        reminders.filter { it.startMillis - WINDOW <= now && it.endMillis > now }.sortedBy { it.startMillis }

    /** What's still to come after [due] has been said. What's over by [now] goes too. */
    fun remaining(reminders: List<Reminder>, now: Long): List<Reminder> = reminders.filter { it.startMillis - WINDOW > now }
}

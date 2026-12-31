package tv.tellypad.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemindersTest {
    private val min = 60_000L
    private val now = 1_000 * min

    private fun reminder(title: String, startsIn: Int, lasts: Int = 60, channel: String = "tuner/1/One") =
        Reminder(channel, "One", title, now + startsIn * min, now + (startsIn + lasts) * min)

    @Test
    fun `only for what starts late enough for the reminder to come first`() {
        fun program(startsIn: Int) = GuideProgram("Quiz", now + startsIn * min, now + 120 * min)
        assertFalse(Reminders.canRemind(program(-5), now))
        assertFalse(Reminders.canRemind(program(10), now))
        assertTrue(Reminders.canRemind(program(11), now))
    }

    @Test
    fun `is set and canceled by channel and start, and only once`() {
        val quiz = reminder("Quiz", 60)
        val other = reminder("Film", 60, channel = "tuner/2/Two")
        val both = Reminders.set(Reminders.set(listOf(quiz), other), quiz.copy(title = "Quiz Night"))
        assertEquals(listOf("Film", "Quiz Night"), both.map { it.title })
        val late = reminder("News", 120)
        assertEquals(
            mapOf(quiz.channelKey to setOf(quiz.startMillis, late.startMillis), other.channelKey to setOf(other.startMillis)),
            Reminders.byChannel(both + late),
        )
        assertEquals(listOf(other), Reminders.cancel(both, quiz.channelKey, quiz.startMillis))
    }

    @Test
    fun `the next check is ten minutes before the first one starts, or now if that's gone`() {
        assertNull(Reminders.nextCheck(emptyList(), now))
        assertNull(Reminders.nextCheck(listOf(reminder("Over", -60)), now))
        assertEquals(now + 50 * min, Reminders.nextCheck(listOf(reminder("Later", 90), reminder("Quiz", 60)), now))
        assertEquals(now, Reminders.nextCheck(listOf(reminder("On", -5), reminder("Quiz", 60)), now))
    }

    @Test
    fun `says what's near or already on, soonest first, and never what's over`() {
        val over = reminder("Over", -60)
        val on = reminder("On", -5)
        val soon = reminder("Soon", 10)
        val later = reminder("Later", 11)
        val all = listOf(later, soon, over, on)
        assertEquals(listOf(on, soon), Reminders.due(all, now))
        assertEquals(listOf(later), Reminders.remaining(all, now))
    }
}

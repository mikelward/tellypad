package tv.tellypad.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProgramKindTest {
    private fun of(vararg categories: String) = ProgramKind.of(categories.toList())

    @Test
    fun `films and sport are known by the words listings use for them`() {
        for (film in listOf("Movie", "MOVIES", "THRILLER MOVIE", "Spielfilm", "Actionfilm", "Science-Fiction-Film", "TV Movie", "Film Noir")) {
            assertEquals(film, ProgramKind.FILM, of(film))
        }
        for (sport in listOf("Sports", "SPORTS", "Sport", "Fußball", "Motorsport", "Skisport", "Racing", "Auto racing")) {
            assertEquals(sport, ProgramKind.SPORT, of(sport))
        }
    }

    @Test
    fun `a program about films or sport isn't one`() {
        for (other in listOf("Dokumentarfilm", "Filmmagazin", "Kurzfilm", "Short film", "Sportmagazin", "Sports talk", "Motorsportdokureihe", "Tekenfilmserie", "Radsportlerporträt", "Drama", "Transport", "")) {
            assertNull(other, of(other))
        }
        assertNull(of())
    }

    @Test
    fun `a film about sport is a film`() {
        assertEquals(ProgramKind.FILM, of("Drama", "Sports", "Movie"))
    }

    @Test
    fun `news and weather categories resolve to NEWS, not film or sport`() {
        for (news in listOf("News", "NEWS", "Weather", "News / Current Affairs", "Nachrichten", "Wetter", "Aktuelles", "Nouvelles", "Météo", "Sports News", "Film News")) {
            assertEquals(news, ProgramKind.NEWS, of(news))
        }
    }
}

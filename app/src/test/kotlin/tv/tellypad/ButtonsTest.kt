package tv.tellypad

import android.app.Application
import android.content.ComponentName
import android.provider.Settings
import android.view.KeyEvent
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import tv.tellypad.apps.ButtonPresses
import tv.tellypad.apps.ButtonService

@RunWith(RobolectricTestRunner::class)
class ButtonsTest {
    private val did = mutableListOf<String>()
    private var waiting: (() -> Unit)? = null
    private var clock = 10_000L
    private val presses = ButtonPresses(
        object : ButtonPresses.Actions {
            override fun openHome() { did += "home" }
            override fun openTvSettings() { did += "settings" }
            override fun openVoiceSearch() { did += "voice" }
        },
        { _, action ->
            waiting = action
            ({ waiting = null })
        },
        { clock },
    ).apply {
        homeOn = true
        micOn = true
    }

    private fun down(code: Int, repeat: Int = 0) = presses.key(KeyEvent(0, 0, KeyEvent.ACTION_DOWN, code, repeat))
    private fun up(code: Int) = presses.key(KeyEvent(KeyEvent.ACTION_UP, code))

    @Test
    fun `Home opens Tellypad when let go`() {
        assertTrue(down(KeyEvent.KEYCODE_HOME))
        assertEquals(emptyList<String>(), did)
        assertTrue(up(KeyEvent.KEYCODE_HOME))
        assertEquals(listOf("home"), did)
        assertEquals(null, waiting)
    }

    @Test
    fun `holding Home opens the TV's settings instead`() {
        down(KeyEvent.KEYCODE_HOME)
        waiting?.invoke()
        assertTrue(down(KeyEvent.KEYCODE_HOME, repeat = 1))
        assertTrue(up(KeyEvent.KEYCODE_HOME))
        assertEquals(listOf("settings"), did)
    }

    @Test
    fun `the mic button starts listening once`() {
        for (code in listOf(KeyEvent.KEYCODE_SEARCH, KeyEvent.KEYCODE_ASSIST, KeyEvent.KEYCODE_VOICE_ASSIST)) {
            assertTrue(down(code))
            assertTrue(down(code, repeat = 1))
            assertTrue(up(code))
        }
        assertEquals(List(3) { "voice" }, did)
    }

    @Test
    fun `other buttons, and these when off, are left alone`() {
        assertFalse(down(KeyEvent.KEYCODE_DPAD_CENTER))
        assertFalse(up(KeyEvent.KEYCODE_DPAD_CENTER))
        presses.homeOn = false
        presses.micOn = false
        assertFalse(down(KeyEvent.KEYCODE_HOME))
        assertFalse(up(KeyEvent.KEYCODE_HOME))
        assertFalse(down(KeyEvent.KEYCODE_ASSIST))
        presses.googleHomeShown()
        assertEquals(emptyList<String>(), did)
    }

    @Test
    fun `Google's home screen gives way, unless asked for or straight back`() {
        presses.googleHomeShown()
        assertEquals(listOf("home"), did)
        clock += 1_000
        presses.googleHomeShown()
        assertEquals(listOf("home"), did)
        clock += 10_000
        presses.visitingGoogle = true
        presses.googleHomeShown()
        assertEquals(listOf("home"), did)
        presses.visitingGoogle = false
        presses.googleHomeShown()
        assertEquals(listOf("home", "home"), did)
    }

    @Test
    fun `knows whether the user turned it on`() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val key = Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        assertFalse(ButtonService.isAllowed(context))
        Settings.Secure.putString(context.contentResolver, key, "other/.Service")
        assertFalse(ButtonService.isAllowed(context))
        val self = ComponentName(context, ButtonService::class.java)
        Settings.Secure.putString(context.contentResolver, key, "other/.Service:" + self.flattenToShortString())
        assertTrue(ButtonService.isAllowed(context))
    }
}

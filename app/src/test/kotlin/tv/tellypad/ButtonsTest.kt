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
            override fun cycleProfile() { did += "profiles" }
            override fun addToWatchLater() { did += "watchLater" }
            override fun openApp(packageName: String, profileId: String?) {
                did += if (profileId == null) "app:$packageName" else "app:$packageName:$profileId"
            }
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

    private fun down(code: Int, repeat: Int = 0, scanCode: Int = 0) =
        presses.key(KeyEvent(0, 0, KeyEvent.ACTION_DOWN, code, repeat, 0, 0, scanCode))
    private fun up(code: Int, scanCode: Int = 0) =
        presses.key(KeyEvent(0, 0, KeyEvent.ACTION_UP, code, 0, 0, 0, scanCode))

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
    fun `assigned shortcuts cycle profiles and add to Watch later by keyCode or scanCode`() {
        presses.shortcuts = listOf(
            tv.tellypad.core.ButtonShortcut(
                tv.tellypad.core.RemoteButton(keyCode = KeyEvent.KEYCODE_PROG_RED, scanCode = 398),
                press = tv.tellypad.core.ButtonAction.CycleProfile,
            ),
            tv.tellypad.core.ButtonShortcut(
                tv.tellypad.core.RemoteButton(keyCode = KeyEvent.KEYCODE_UNKNOWN, scanCode = 240),
                press = tv.tellypad.core.ButtonAction.AddToWatchLater,
            ),
        )
        assertTrue(down(KeyEvent.KEYCODE_PROG_RED, scanCode = 398))
        assertTrue(down(KeyEvent.KEYCODE_PROG_RED, repeat = 1, scanCode = 398))
        assertTrue(up(KeyEvent.KEYCODE_PROG_RED, scanCode = 398))
        assertEquals(listOf("profiles"), did)

        assertFalse(down(KeyEvent.KEYCODE_UNKNOWN, scanCode = 241))
        assertTrue(down(KeyEvent.KEYCODE_UNKNOWN, scanCode = 240))
        assertTrue(down(KeyEvent.KEYCODE_UNKNOWN, repeat = 1, scanCode = 240))
        assertTrue(up(KeyEvent.KEYCODE_UNKNOWN, scanCode = 240))
        assertEquals(listOf("profiles", "watchLater"), did)
    }

    @Test
    fun `shortcut with both Press and Hold runs Press on early release and Hold when held`() {
        presses.shortcuts = listOf(
            tv.tellypad.core.ButtonShortcut(
                tv.tellypad.core.RemoteButton(keyCode = KeyEvent.KEYCODE_PROG_RED, scanCode = 398),
                press = tv.tellypad.core.ButtonAction.OpenApp("com.netflix.ninja", "us"),
                hold = tv.tellypad.core.ButtonAction.CycleProfile,
            ),
        )
        // Short press waits for release, then runs OpenApp.
        assertTrue(down(KeyEvent.KEYCODE_PROG_RED, scanCode = 398))
        assertEquals(emptyList<String>(), did)
        assertTrue(up(KeyEvent.KEYCODE_PROG_RED, scanCode = 398))
        assertEquals(listOf("app:com.netflix.ninja:us"), did)
        assertEquals(null, waiting)

        // Long press fires Hold when timer expires and ignores release.
        assertTrue(down(KeyEvent.KEYCODE_PROG_RED, scanCode = 398))
        waiting?.invoke()
        assertTrue(down(KeyEvent.KEYCODE_PROG_RED, repeat = 1, scanCode = 398))
        assertTrue(up(KeyEvent.KEYCODE_PROG_RED, scanCode = 398))
        assertEquals(listOf("app:com.netflix.ninja:us", "profiles"), did)
    }

    @Test
    fun `capture mode intercepts assignable buttons and passes Back through`() {
        val captured = mutableListOf<Pair<Int, Int>>()
        presses.capture = { code, scan ->
            captured += code to scan
            true
        }
        assertFalse(down(KeyEvent.KEYCODE_BACK))
        assertFalse(up(KeyEvent.KEYCODE_BACK))
        assertTrue(down(KeyEvent.KEYCODE_BUTTON_1, scanCode = 188))
        assertTrue(up(KeyEvent.KEYCODE_BUTTON_1, scanCode = 188))
        assertEquals(listOf(KeyEvent.KEYCODE_BUTTON_1 to 188), captured)
        assertEquals(emptyList<String>(), did)
    }

    @Test
    fun `reserved keycodes in core match Android KeyEvent constants`() {
        val expected = setOf(
            KeyEvent.KEYCODE_HOME,
            KeyEvent.KEYCODE_BACK,
            KeyEvent.KEYCODE_DPAD_UP,
            KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_VOLUME_UP,
            KeyEvent.KEYCODE_VOLUME_DOWN,
            KeyEvent.KEYCODE_POWER,
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_SEARCH,
            KeyEvent.KEYCODE_MUTE,
            KeyEvent.KEYCODE_ESCAPE,
            KeyEvent.KEYCODE_NUMPAD_ENTER,
            KeyEvent.KEYCODE_VOLUME_MUTE,
            KeyEvent.KEYCODE_ASSIST,
            KeyEvent.KEYCODE_SLEEP,
            KeyEvent.KEYCODE_WAKEUP,
            KeyEvent.KEYCODE_VOICE_ASSIST,
        )
        assertEquals(expected, tv.tellypad.core.RemoteButtons.RESERVED_KEYCODES)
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

    @Test
    fun `ButtonService shows an error toast when a shortcut app cannot be opened`() {
        val controller = org.robolectric.Robolectric.buildService(ButtonService::class.java).create()
        val service = controller.get()
        org.robolectric.shadows.ShadowToast.reset()
        kotlinx.coroutines.runBlocking { service.openAppNow("com.example.uninstalled", null) }
        assertEquals("Couldn't open com.example.uninstalled", org.robolectric.shadows.ShadowToast.getTextOfLatestToast())
        controller.destroy()
    }
}

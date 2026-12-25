package tv.tellypad

import android.app.Activity
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import tv.tellypad.apps.HomeSignal

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class HomeSignalTest {
    private val said = mutableListOf<Pair<Boolean, String?>>()
    private var screenOn = true
    private val home = Activity()
    private val search = Activity()

    private fun TestScope.signal() = HomeSignal(backgroundScope, { screenOn }) { showing, opened -> said += showing to opened }

    private fun HomeSignal.show(activity: Activity) {
        onActivityStarted(activity)
        onActivityResumed(activity)
    }

    @Test
    fun saysWhenItComesUp_andWhichAppItOpened() = runTest {
        val signal = signal()
        signal.show(home)
        runCurrent()
        signal.opening("com.example.app")
        signal.onActivityStopped(home)
        runCurrent()
        assertEquals(listOf(true to null, false to "com.example.app"), said)
    }

    @Test
    fun movingBetweenTellypadsScreens_isntLeaving() = runTest {
        val signal = signal()
        signal.show(home)
        runCurrent()
        signal.show(search)
        signal.onActivityStopped(home)
        runCurrent()
        assertEquals(listOf<Pair<Boolean, String?>>(true to null), said)
    }

    @Test
    fun anAppOpenedEarlier_isntTheOneLeftForNow() = runTest {
        val signal = signal()
        signal.show(home)
        signal.opening("com.example.app")
        signal.onActivityStopped(home)
        signal.show(home)
        // By Recents, say, which Tellypad can't see.
        signal.onActivityStopped(home)
        runCurrent()
        assertEquals(false to null, said.last())
    }

    @Test
    fun goingToSleepOnHome_isntLeaving() = runTest {
        val signal = signal()
        signal.show(home)
        runCurrent()
        screenOn = false
        signal.onActivityStopped(home)
        runCurrent()
        assertEquals(listOf<Pair<Boolean, String?>>(true to null), said)
    }

    @Test
    fun theScreenIsntAskedAboutWhileAndroidWaits() = runTest {
        var asked = false
        val signal = HomeSignal(backgroundScope, { asked = true; true }) { _, _ -> }
        signal.show(home)
        runCurrent()
        signal.onActivityStopped(home)
        assertEquals(false, asked)
        runCurrent()
        assertEquals(true, asked)
    }

    @Test
    fun comingStraightBack_isStillSaid() = runTest {
        val signal = signal()
        signal.show(home)
        runCurrent()
        signal.onActivityStopped(home)
        signal.show(home)
        runCurrent()
        assertEquals(listOf<Pair<Boolean, String?>>(true to null, true to null), said)
    }
}

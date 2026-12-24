package tv.tellypad

import androidx.datastore.core.DataStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tv.tellypad.core.TvApp
import tv.tellypad.data.SavedState
import tv.tellypad.data.SavedStateSerializer
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class HomeModelTest {
    private class Memory(state: SavedState = SavedState()) : DataStore<SavedState> {
        val state = MutableStateFlow(state)
        var full = false
        var unreadable = false
        override val data: Flow<SavedState> = this.state.onEach { if (unreadable) throw IOException("bad disk") }
        override suspend fun updateData(transform: suspend (t: SavedState) -> SavedState): SavedState {
            if (full) throw IOException("no space")
            return transform(state.value).also { state.value = it }
        }
    }

    private val netflix = TvApp("com.netflix.ninja", "Netflix")
    private val vlc = TvApp("vlc", "VLC")
    private val zed = TvApp("zed", "Zed")
    private val memory = Memory()
    private val installed = MutableSharedFlow<List<TvApp>>(replay = 1)

    private fun TestScope.model(): HomeModel {
        val model = HomeModel(memory, installed, backgroundScope, now = { 1000 })
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.home.collect {} }
        model.shown()
        runCurrent()
        return model
    }

    @Test
    fun `the last known apps show before Android lists them`() = runTest {
        memory.state.value = SavedState(apps = listOf(vlc))
        val model = model()
        assertEquals(listOf(vlc), model.home.value?.others)
        installed.emit(listOf(vlc, zed))
        runCurrent()
        assertEquals(listOf(vlc, zed), model.home.value?.others)
        assertEquals(listOf(vlc, zed), memory.state.value.apps)
    }

    @Test
    fun `opening an app moves it up, but only once Home comes back`() = runTest {
        installed.emit(listOf(vlc, zed))
        val model = model()
        model.opened("zed")
        runCurrent()
        assertEquals(listOf(vlc, zed), model.home.value?.others)
        model.shown()
        runCurrent()
        assertEquals(listOf(zed, vlc), model.home.value?.others)
    }

    @Test
    fun `the first change to the dock starts from what it showed`() = runTest {
        installed.emit(listOf(netflix, vlc, zed))
        val model = model()
        assertTrue(model.addToDock("vlc"))
        runCurrent()
        assertEquals(listOf(netflix, vlc), model.home.value?.dock)
        model.moveInDock("vlc", -1)
        runCurrent()
        model.removeFromDock("com.netflix.ninja")
        runCurrent()
        assertEquals(listOf(vlc), model.home.value?.dock)
    }

    @Test
    fun `a full dock says so`() = runTest {
        val seven = (1..7).map { TvApp("app$it", "App $it") }
        memory.state.value = SavedState(dock = seven.map { it.packageName })
        installed.emit(seven + vlc)
        assertFalse(model().addToDock("vlc"))
    }

    @Test
    fun `full storage loses the change, not Home`() = runTest {
        installed.emit(listOf(vlc))
        val model = model()
        memory.full = true
        model.opened("vlc")
        assertTrue(model.addToDock("vlc"))
        runCurrent()
        assertEquals(listOf(vlc), model.home.value?.others)
    }

    @Test
    fun `failing storage still shows the apps`() = runTest {
        memory.unreadable = true
        installed.emit(listOf(vlc))
        assertEquals(listOf(vlc), model().home.value?.others)
    }

    @Test
    fun `saved state survives being written and read`() = runTest {
        val state = SavedState(dock = listOf("a"), apps = listOf(vlc))
        val bytes = ByteArrayOutputStream().also { SavedStateSerializer.writeTo(state, it) }.toByteArray()
        assertEquals(state, SavedStateSerializer.readFrom(ByteArrayInputStream(bytes)))
    }
}

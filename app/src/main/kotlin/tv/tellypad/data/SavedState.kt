package tv.tellypad.data

import android.content.Context
import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.Serializer
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.dataStoreFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import tv.tellypad.core.TellypadLog
import tv.tellypad.core.TvApp
import tv.tellypad.core.Usage
import tv.tellypad.core.WatchItem
import java.io.InputStream
import java.io.OutputStream

/** Everything Tellypad remembers. It never leaves the TV. */
@Serializable
data class SavedState(
    val usage: Map<String, Usage> = emptyMap(),
    /** The dock's package names in order; null until the user changes it. */
    val dock: List<String>? = null,
    /** The apps last seen, so Home has something to draw before Android lists them again. */
    val apps: List<TvApp> = emptyList(),
    /** What apps last shared as part-watched, drawn before the TV is asked again. */
    val shared: List<WatchItem> = emptyList(),
    /** What Tellypad saw playing. */
    val seen: List<WatchItem> = emptyList(),
    /** What the user removed from Continue watching, by [WatchItem.key], and when it was last watched. */
    val hidden: Map<String, Long> = emptyMap(),
)

object SavedStateSerializer : Serializer<SavedState> {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
    }

    override val defaultValue = SavedState()

    override suspend fun readFrom(input: InputStream): SavedState = try {
        json.decodeFromString(SavedState.serializer(), input.readBytes().decodeToString())
    } catch (e: SerializationException) {
        throw CorruptionException("Saved state isn't readable", e)
    }

    override suspend fun writeTo(t: SavedState, output: OutputStream) {
        output.write(json.encodeToString(SavedState.serializer(), t).encodeToByteArray())
    }
}

fun createSavedState(context: Context, scope: CoroutineScope): DataStore<SavedState> = DataStoreFactory.create(
    serializer = SavedStateSerializer,
    corruptionHandler = ReplaceFileCorruptionHandler { e ->
        TellypadLog.failure(e, "state: saved state was unreadable, starting afresh")
        SavedState()
    },
    scope = scope,
    produceFile = { context.dataStoreFile("state.json") },
)

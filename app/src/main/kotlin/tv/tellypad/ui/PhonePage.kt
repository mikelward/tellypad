package tv.tellypad.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tv.tellypad.apps.findLanAddress
import tv.tellypad.apps.isInsideFullVpn
import tv.tellypad.core.PhoneEntryServer
import tv.tellypad.core.TellypadLog
import java.io.IOException
import java.net.InetAddress
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/** A page this TV shows to phones on the same network. */
sealed interface PhonePage {
    data object Starting : PhonePage

    /** There's no home network, or the page didn't start. */
    data object Unavailable : PhonePage

    data class Showing(val url: String, val qr: QrCodeMatrix?, val vpnOn: Boolean) : PhonePage
}

/**
 * Runs the page [create] makes while this is on screen, starting it afresh each time the app comes
 * back. [create] gets the address to use, a way to run something only while that page is still the
 * one showing, and what to call when it stops.
 */
@Composable
fun rememberPhonePage(
    vararg keys: Any?,
    create: (address: InetAddress, ifShowing: (() -> Unit) -> Unit, onStopped: () -> Unit) -> PhoneEntryServer,
): PhonePage {
    var page by remember(*keys) { mutableStateOf<PhonePage>(PhonePage.Starting) }
    val app: Context = LocalContext.current.applicationContext
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner, *keys) {
        val scope = owner.lifecycleScope
        val generation = AtomicLong(0L)
        val running = AtomicReference<PhoneEntryServer?>(null)
        var startJob: Job? = null

        fun stopAsync(server: PhoneEntryServer?) {
            if (server != null) CoroutineScope(Dispatchers.IO).launch { server.stop() }
        }

        fun stop() {
            generation.incrementAndGet()
            startJob?.cancel()
            startJob = null
            stopAsync(running.getAndSet(null))
            page = PhonePage.Starting
        }

        fun start() {
            val mine = generation.incrementAndGet()
            startJob?.cancel()
            stopAsync(running.getAndSet(null))
            fun ifShowing(run: () -> Unit) {
                if (generation.get() == mine) scope.launch { if (generation.get() == mine) run() }
            }
            startJob = scope.launch {
                val lan = withContext(Dispatchers.IO) { findLanAddress(app) }
                if (generation.get() != mine) return@launch
                if (lan == null) {
                    page = PhonePage.Unavailable
                    return@launch
                }
                val started = withContext(Dispatchers.IO) {
                    val vpnOn = isInsideFullVpn(app)
                    try {
                        val server = create(lan, ::ifShowing) { ifShowing { page = PhonePage.Unavailable } }
                        server.start()
                        val qr = QrCodeEncoder.encode(server.url)
                        if (generation.get() != mine || !running.compareAndSet(null, server)) {
                            server.stop()
                            null
                        } else if (generation.get() != mine) {
                            if (running.compareAndSet(server, null)) server.stop()
                            null
                        } else {
                            PhonePage.Showing(server.url, qr, vpnOn)
                        }
                    } catch (e: IOException) {
                        TellypadLog.failure(e, "phone: couldn't start the page")
                        null
                    }
                }
                if (generation.get() == mine) page = started ?: PhonePage.Unavailable
            }
        }

        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> start()
                Lifecycle.Event.ON_STOP -> stop()
                else -> Unit
            }
        }
        // Adding it also delivers ON_START when the app is already showing.
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            stop()
        }
    }
    return page
}

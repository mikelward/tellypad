package tv.tellypad.apps

import android.content.Context
import android.net.ConnectivityManager
import android.net.IpPrefix
import android.net.NetworkCapabilities
import androidx.annotation.WorkerThread
import tv.tellypad.core.TellypadLog
import java.net.Inet4Address
import java.net.InetAddress

/** One network interface on the TV, for choosing an address a phone on the same Wi-Fi can reach. */
internal data class LanCandidate(
    val isHomeNetwork: Boolean,
    val isVpn: Boolean,
    val addresses: List<InetAddress>,
)

/** Picks a site-local IPv4 address on Wi-Fi or Ethernet, ignoring VPN interfaces. */
internal fun pickLanAddress(candidates: List<LanCandidate>): Inet4Address? = candidates
    .asSequence()
    .filter { it.isHomeNetwork && !it.isVpn }
    .flatMap { it.addresses.asSequence() }
    .filterIsInstance<Inet4Address>()
    .firstOrNull { it.isSiteLocalAddress }

/**
 * True if a VPN carries everything Tellypad sends, which can keep a phone on the same Wi-Fi from
 * reaching it: Android then lets such an app hear only from the VPN.
 */
@WorkerThread
fun isInsideFullVpn(context: Context): Boolean = try {
    val connectivity = context.getSystemService(ConnectivityManager::class.java)
    val network = connectivity?.activeNetwork
    connectivity?.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true &&
        coversEverything(connectivity.getLinkProperties(network)?.routes.orEmpty().map { it.destination })
} catch (e: SecurityException) {
    TellypadLog.failure(e, "phone: couldn't tell if a VPN is on")
    false
}

/** Whether [routes] take in every IPv4 address, the kind the phone's page is on. */
internal fun coversEverything(routes: List<IpPrefix>): Boolean =
    routes.any { it.prefixLength == 0 && it.address is Inet4Address }

/** Finds the TV's LAN IPv4 address, or null if unavailable. */
@WorkerThread
fun findLanAddress(context: Context): Inet4Address? {
    val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return null
    val candidates = try {
        @Suppress("DEPRECATION") // allNetworks is needed to see Wi-Fi/Ethernet while a VPN is active.
        connectivity.allNetworks.mapNotNull { network ->
            val caps = connectivity.getNetworkCapabilities(network) ?: return@mapNotNull null
            val link = connectivity.getLinkProperties(network) ?: return@mapNotNull null
            LanCandidate(
                isHomeNetwork = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET),
                isVpn = caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN),
                addresses = link.linkAddresses.map { it.address },
            )
        }
    } catch (e: SecurityException) {
        TellypadLog.failure(e, "phone: couldn't read network addresses")
        return null
    }
    return pickLanAddress(candidates)
}

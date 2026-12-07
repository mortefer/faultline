package com.mortefer.faultline.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiNetworkSpecifier
import android.os.Build
import android.os.PatternMatcher
import com.mortefer.faultline.core.VciException
import com.mortefer.faultline.core.VciSession
import kotlinx.coroutines.suspendCancellableCoroutine
import java.net.Inet4Address
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Gets hold of the VNCI's WiFi hotspot as an Android [Network] (CLAUDE.md Milestone 4).
 *
 * The hotspot has no internet and no default gateway, so Android never routes to it by itself: every
 * socket to the VNCI is bound to the returned network instead.
 *
 * If the phone is already on the VNCI's network (joined in the system settings), that network is used.
 * Otherwise a [WifiNetworkSpecifier] request with the password is made; Android shows its own
 * "connect to device" dialog once, and keeps the network only while the request is held ([release]).
 */
class VciWifi(
    context: Context,
    private val log: (String) -> Unit,
) {
    private val cm = context.applicationContext.getSystemService(ConnectivityManager::class.java)
    private var callback: ConnectivityManager.NetworkCallback? = null

    @Volatile
    private var held: Network? = null

    suspend fun acquire(
        ssid: String,
        password: String,
    ): Network {
        release()
        existingNetwork()?.let {
            log("wifi  using the VNCI network the phone is already on")
            return it
        }
        val name = ssid.trim().ifEmpty { AppSettings.SSID_PREFIX }
        val byPrefix = name == AppSettings.SSID_PREFIX || name.endsWith("-")
        val specifier =
            WifiNetworkSpecifier
                .Builder()
                .apply {
                    if (byPrefix) setSsidPattern(PatternMatcher(name, PatternMatcher.PATTERN_PREFIX)) else setSsid(name)
                    if (password.isNotEmpty()) setWpa2Passphrase(password)
                }.build()
        val request =
            NetworkRequest
                .Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .setNetworkSpecifier(specifier)
                .build()
        log("wifi  requesting ${if (byPrefix) "any network starting with '$name'" else "'$name'"} (WPA2)")
        return suspendCancellableCoroutine { cont ->
            val cb =
                object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        log("wifi  VNCI network available")
                        held = network
                        if (cont.isActive) cont.resume(network)
                    }

                    override fun onUnavailable() {
                        callback = null
                        if (cont.isActive) {
                            cont.resumeWithException(
                                VciException(
                                    "VNCI WiFi not joined: not found, wrong password, or the request was cancelled. " +
                                        "Check that the VNCI is powered and the SSID/password in Settings.",
                                ),
                            )
                        }
                    }

                    override fun onLost(network: Network) {
                        log("wifi  VNCI network lost")
                        if (held == network) held = null
                    }
                }
            callback = cb
            cm.requestNetwork(request, cb, REQUEST_TIMEOUT_MS)
            cont.invokeOnCancellation { release() }
        }
    }

    /**
     * The VNCI's address on [network]: it is the hotspot's DHCP server (FINDINGS 6.1), so that address is
     * used when Android reports one; otherwise the known [VciSession.DEFAULT_HOST].
     */
    fun vnciHost(network: Network): String {
        // dhcpServerAddress exists from Android 11 (API 30); on Android 10 the known address is used.
        val dhcp =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                (cm.getLinkProperties(network)?.dhcpServerAddress as? Inet4Address)?.hostAddress
            } else {
                null
            }
        val own =
            cm
                .getLinkProperties(network)
                ?.linkAddresses
                .orEmpty()
                .mapNotNull { (it.address as? Inet4Address)?.hostAddress }
        log("wifi  phone address ${own.joinToString()}, DHCP server ${dhcp ?: "unknown"}")
        return dhcp?.takeIf { it != "0.0.0.0" } ?: VciSession.DEFAULT_HOST
    }

    /** The VNCI network still up: the one we requested (until lost), else one the phone is on. Null if none. */
    fun current(): Network? = held ?: existingNetwork()

    /** Gives the network back (Android disconnects from the hotspot if we requested it). */
    fun release() {
        held = null
        val cb = callback ?: return
        callback = null
        runCatching { cm.unregisterNetworkCallback(cb) }
    }

    /** A WiFi network that has an address in the VNCI's subnet (192.168.61.x). */
    @Suppress("DEPRECATION") // allNetworks: the simplest way to look at networks we did not request
    private fun existingNetwork(): Network? =
        cm.allNetworks.firstOrNull { n ->
            cm.getNetworkCapabilities(n)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true &&
                cm.getLinkProperties(n)?.linkAddresses.orEmpty().any {
                    (it.address as? Inet4Address)?.hostAddress?.startsWith(VNCI_SUBNET) == true
                }
        }

    companion object {
        /** Time for the user to answer Android's dialog and for the join itself. */
        private const val REQUEST_TIMEOUT_MS = 60_000
        private val VNCI_SUBNET = VciSession.DEFAULT_HOST.substringBeforeLast('.') + "."
    }
}

package io.baxtor.liftpad

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress

/** Both modes use only a socket bound to the selected local Wi-Fi interface. */
internal class DroneWifi(context: Context) {
    enum class Missing(val message: String) {
        WIFI("Android showed no direct Wi-Fi network."),
        ADDRESS("No direct Wi-Fi address matched the drone subnet (192.168.28.x/24)."),
        GATEWAY("The Wi-Fi gateway did not match 192.168.28.1.")
    }
    var missing = Missing.WIFI
        private set
    private val cm = requireNotNull(context.applicationContext.getSystemService(ConnectivityManager::class.java))
    private val peer = InetAddress.getByName(Wire.HOST)
    @Suppress("DEPRECATION")
    fun selectWifi(): Pair<Network, Inet4Address>? {
        missing = Missing.WIFI
        for (network in cm.allNetworks) {
            val caps = cm.getNetworkCapabilities(network) ?: continue
            if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)) continue
            if (missing == Missing.WIFI) missing = Missing.ADDRESS
            val props = cm.getLinkProperties(network) ?: continue
            val local = props.linkAddresses.firstOrNull {
                it.address is Inet4Address && it.prefixLength == 24 &&
                    it.address.hostAddress?.startsWith("192.168.28.") == true && it.address != peer
            } ?: continue
            if (props.routes.none { it.gateway == peer }) {
                missing = Missing.GATEWAY
                continue
            }
            return network to (local.address as Inet4Address)
        }
        return null
    }

    fun openSocket(wifi: Pair<Network, Inet4Address>, port: Int): DatagramSocket {
        val socket = DatagramSocket(null)
        try {
            wifi.first.bindSocket(socket)
            socket.bind(InetSocketAddress(wifi.second, port))
            return socket
        } catch (e: Exception) {
            socket.close()
            throw e
        }
    }
}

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
    private val cm = requireNotNull(context.applicationContext.getSystemService(ConnectivityManager::class.java))
    private val peer = InetAddress.getByName(Wire.HOST)
    @Suppress("DEPRECATION")
    fun selectWifi(): Pair<Network, Inet4Address>? {
        for (network in cm.allNetworks) {
            val caps = cm.getNetworkCapabilities(network) ?: continue
            if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)) continue
            val props = cm.getLinkProperties(network) ?: continue
            val local = props.linkAddresses.firstOrNull {
                it.address is Inet4Address && it.prefixLength == 24 &&
                    it.address.hostAddress?.startsWith("192.168.28.") == true && it.address != peer
            } ?: continue
            if (props.routes.none { it.gateway == peer }) continue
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

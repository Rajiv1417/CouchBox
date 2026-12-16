package app.couchbox.phone

import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface

/** Home-network addresses to look for the TV on: broadcast addresses and the phone's own /24. */
object Lan {
    /** Every other address in the /24 of each Wi-Fi or Ethernet IPv4 address the phone has. */
    fun subnetHosts(): List<InetAddress> {
        val list = mutableListOf<InetAddress>()
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return list
            for (ni in interfaces) {
                if (!ni.isUp || ni.isLoopback || ni.isVirtual) continue
                val name = ni.name ?: ""
                // Skip mobile data, VPN and other non-home interfaces.
                if (listOf("rmnet", "ccmni", "tun", "ppp", "dummy", "ims").any { name.startsWith(it) }) continue
                for (ia in ni.interfaceAddresses) {
                    val a = ia.address as? Inet4Address ?: continue
                    if (!a.isSiteLocalAddress) continue
                    val b = a.address
                    val own = b[3].toInt() and 0xFF
                    for (host in 1..254) {
                        if (host == own) continue
                        list.add(InetAddress.getByAddress(byteArrayOf(b[0], b[1], b[2], host.toByte())))
                    }
                }
            }
        } catch (e: Exception) {
            // Broadcast and manual entry still work.
        }
        return list.distinct()
    }

    fun broadcastAddresses(): List<InetAddress> {
        val list = mutableListOf<InetAddress>()
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            if (interfaces != null) {
                for (ni in interfaces) {
                    if (!ni.isUp || ni.isLoopback) continue
                    for (ia in ni.interfaceAddresses) {
                        ia.broadcast?.let { list.add(it) }
                    }
                }
            }
        } catch (e: Exception) {
            // Fall back to the global broadcast address below.
        }
        list.add(InetAddress.getByName("255.255.255.255"))
        return list.distinct()
    }
}

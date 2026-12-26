package com.remottv.tv

import java.net.Inet4Address
import java.net.NetworkInterface
import java.security.SecureRandom
import java.util.Locale

/**
 * State global yang dibagi antara RemoteService (HTTP server) dan MainActivity (UI TV).
 */
object ServerState {
    @Volatile var running: Boolean = false
    @Volatile var port: Int = 0
    @Volatile var pin: String = "000000"
    @Volatile var lastError: String = ""
    @Volatile var tvName: String = "RemotTV"

    private val random = SecureRandom()

    fun newPin() {
        pin = String.format(Locale.US, "%06d", random.nextInt(1_000_000))
    }

    fun newToken(): String {
        val bytes = ByteArray(24)
        random.nextBytes(bytes)
        return bytes.joinToString("") { String.format(Locale.US, "%02x", it) }
    }

    fun localIp(): String {
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return "0.0.0.0"
            while (interfaces.hasMoreElements()) {
                val nif = interfaces.nextElement()
                if (!nif.isUp || nif.isLoopback) continue
                val addrs = nif.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                        return addr.hostAddress ?: "0.0.0.0"
                    }
                }
            }
        } catch (_: Exception) {
        }
        return "0.0.0.0"
    }

    fun address(): String {
        return if (port > 0) "${localIp()}:$port" else "-"
    }
}

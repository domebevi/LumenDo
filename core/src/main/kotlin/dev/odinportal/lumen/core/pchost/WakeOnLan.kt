package dev.odinportal.lumen.core.pchost

import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

/**
 * LumenDo (user, 2026-12-17): Wake-on-LAN for the streaming PC. Sunshine sends its MAC address only to paired clients
 * over HTTPS, so the player types it once (as in Moonlight's PC details). The magic packet is six 0xFF bytes and the MAC
 * sixteen times, sent by UDP broadcast and to the PC's own address, on ports 9 and 7.
 */
object WakeOnLan {
    private val SEPARATED = Regex("^([0-9A-Fa-f]{2})([:-])([0-9A-Fa-f]{2})(\\2[0-9A-Fa-f]{2}){4}$")
    private val PLAIN = Regex("^[0-9A-Fa-f]{12}$")

    /** `AA:BB:CC:DD:EE:FF`, `aa-bb-…` or twelve hex digits, as `AA:BB:CC:DD:EE:FF`; null otherwise or all zeros. */
    fun normalize(text: String): String? {
        val t = text.trim()
        val hex = when {
            PLAIN.matches(t) -> t
            SEPARATED.matches(t) -> t.replace(":", "").replace("-", "")
            else -> return null
        }.uppercase()
        if (hex.all { it == '0' } || hex.all { it == 'F' }) return null
        return hex.chunked(2).joinToString(":")
    }

    fun packet(mac: String): ByteArray {
        val bytes = requireNotNull(normalize(mac)) { "Not a MAC address" }.split(':').map { it.toInt(16).toByte() }
        return ByteArray(6) { 0xFF.toByte() } + ByteArray(16 * 6) { bytes[it % 6] }
    }

    /** Sends the packet; false when nothing could be sent (no network). Blocking: call off the main thread. */
    fun send(mac: String, host: String?): Boolean {
        val data = packet(mac)
        val targets = buildList {
            add("255.255.255.255")
            if (!host.isNullOrBlank()) add(host)
        }
        var sent = false
        try {
            DatagramSocket().use { socket ->
                socket.broadcast = true
                for (target in targets) {
                    val address = try {
                        InetAddress.getByName(target)
                    } catch (_: IOException) {
                        continue
                    }
                    for (port in PORTS) {
                        try {
                            socket.send(DatagramPacket(data, data.size, address, port))
                            sent = true
                        } catch (_: IOException) {
                            // that target isn't reachable from here; the others may be
                        }
                    }
                }
            }
        } catch (_: IOException) {
            return false
        } catch (_: SecurityException) {
            return false
        }
        return sent
    }

    private val PORTS = listOf(9, 7)
}

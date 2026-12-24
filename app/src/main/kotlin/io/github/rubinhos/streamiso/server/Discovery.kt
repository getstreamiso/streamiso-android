package io.github.rubinhos.streamiso.server

import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.SocketTimeoutException

/** A server that answered the search: [address] is where it answered from, on the port it named. */
data class FoundServer(val id: String, val name: String, val address: ServerAddress)

/**
 * Finds StreamISO servers on the phone's network: asks "who is StreamISO?" by UDP on port 7360, to the network's
 * broadcast addresses, and collects the answers (StreamISO's docs/API.md, "Finding servers").
 */
object Discovery {
    const val PORT = 7360
    const val QUESTION = "who is StreamISO?"

    /** One server's answer, from [fromHost]; null for anything that is not a StreamISO server's. */
    fun parseAnswer(json: String, fromHost: String): FoundServer? = try {
        val answer = JSONObject(json)
        val port = answer.optInt("port", 0)
        val id = answer.optString("id")
        val address = if (port in 1..65535) ServerAddress.parse("$fromHost:$port") else null
        if (answer.optString("product") != "StreamISO" || id.isBlank() || address == null) {
            null
        } else {
            FoundServer(id, answer.optString("name").ifBlank { "StreamISO" }, address)
        }
    } catch (_: JSONException) {
        null
    }

    /** The broadcast address of an IPv4 network: 192.168.0.255 for 192.168.0.23/24. */
    fun broadcastOf(address: Inet4Address, prefixLength: Int): Inet4Address {
        val bytes = address.address
        val host = 32 - prefixLength.coerceIn(0, 32)
        val value = bytes.fold(0L) { acc, b -> (acc shl 8) or (b.toLong() and 0xFF) }
        val mask = if (host == 0) 0L else (1L shl host) - 1
        val broadcast = value or mask
        val out = ByteArray(4) { i -> (broadcast shr (24 - 8 * i) and 0xFF).toByte() }
        return InetAddress.getByAddress(out) as Inet4Address
    }

    /**
     * Asks [targets] and listens for [waitMillis]; blocks, so call it off the main thread. Each server is listed once,
     * by its id. The question goes out twice, in case the first is lost.
     */
    fun search(targets: Collection<InetAddress>, waitMillis: Int = 2000): List<FoundServer> {
        val found = LinkedHashMap<String, FoundServer>()
        try {
            DatagramSocket().use { socket ->
                socket.broadcast = true
                socket.soTimeout = 250
                val question = QUESTION.toByteArray()
                fun ask() {
                    for (target in targets) {
                        try {
                            socket.send(DatagramPacket(question, question.size, target, PORT))
                        } catch (_: IOException) {
                            // that network does not take broadcasts: the others may
                        }
                    }
                }
                ask()
                val start = System.currentTimeMillis()
                var askedAgain = false
                val buffer = ByteArray(8192)
                while (System.currentTimeMillis() - start < waitMillis) {
                    if (!askedAgain && System.currentTimeMillis() - start > waitMillis / 3) {
                        askedAgain = true
                        ask()
                    }
                    val packet = DatagramPacket(buffer, buffer.size)
                    try {
                        socket.receive(packet)
                    } catch (_: SocketTimeoutException) {
                        continue
                    }
                    val from = packet.address?.hostAddress ?: continue
                    val text = String(packet.data, packet.offset, packet.length, Charsets.UTF_8)
                    parseAnswer(text, from)?.let { found.putIfAbsent(it.id, it) }
                }
            }
        } catch (_: IOException) {
            // no network to ask on
        }
        return found.values.toList()
    }
}

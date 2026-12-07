package com.mortefer.faultline.core

import java.net.DatagramPacket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.time.LocalDateTime
import java.time.ZoneOffset

/** One VNCI that answered discovery (docs/PROTOCOL.md section 3). */
data class DiscoveredVci(
    val address: InetAddress,
    val model: String,
    val ipWithPrefix: String,
    val status: String,
    val serial: String,
    val fields: List<String>,
) {
    /** Status `1011` = another client holds the lock (seen while ODIS was connected). **(verify)** */
    val locked: Boolean get() = status.startsWith("1")
}

/**
 * UDP multicast discovery: request to 239.255.1.1:6154, replies arrive on group 239.255.1.2:6154.
 * Optional: in hotspot mode the VNCI is always at [VciSession.DEFAULT_HOST].
 */
object Discovery {
    private const val PORT = 6154
    private const val REQUEST_GROUP = "239.255.1.1"
    private const val REPLY_GROUP = "239.255.1.2"
    private const val REQUEST_LEN = 0x2B

    fun discover(
        localIp: InetAddress,
        networkInterface: NetworkInterface?,
        log: VciLog,
        timeoutMs: Int = 3000,
    ): List<DiscoveredVci> {
        val found = linkedMapOf<String, DiscoveredVci>()
        MulticastSocket(PORT).use { socket ->
            val group = InetSocketAddress(InetAddress.getByName(REPLY_GROUP), PORT)
            socket.joinGroup(group, networkInterface)
            networkInterface?.let { socket.networkInterface = it }
            socket.soTimeout = 500
            val request = buildRequest(localIp)
            val deadline = System.currentTimeMillis() + timeoutMs
            var nextSend = 0L
            val buf = ByteArray(1024)
            while (System.currentTimeMillis() < deadline) {
                if (System.currentTimeMillis() >= nextSend) {
                    log.log("disc  -> ${request.toHex()}")
                    socket.send(DatagramPacket(request, request.size, InetAddress.getByName(REQUEST_GROUP), PORT))
                    nextSend = System.currentTimeMillis() + 500
                }
                val packet = DatagramPacket(buf, buf.size)
                try {
                    socket.receive(packet)
                } catch (_: SocketTimeoutException) {
                    continue
                }
                val data = packet.data.copyOf(packet.length)
                parseReply(packet.address, data)?.let {
                    if (found.put(it.serial, it) == null) log.log("disc  <- ${packet.address.hostAddress} ${it.fields}")
                }
            }
            socket.leaveGroup(group, networkInterface)
        }
        return found.values.toList()
    }

    /** Length (counts itself), "VAS6154", "000", client IP, zero padding, local time at 39. */
    internal fun buildRequest(localIp: InetAddress): ByteArray {
        val msg = ByteArray(REQUEST_LEN)
        msg.putU32(0, REQUEST_LEN.toLong())
        "VAS6154\u0000000\u0000".toByteArray(Charsets.US_ASCII).copyInto(msg, 4)
        "${localIp.hostAddress}\u0000".toByteArray(Charsets.US_ASCII).copyInto(msg, 16)
        msg.putU32(REQUEST_LEN - 4, LocalDateTime.now().toEpochSecond(ZoneOffset.UTC))
        return msg
    }

    internal fun parseReply(
        from: InetAddress,
        data: ByteArray,
    ): DiscoveredVci? {
        if (data.size < 8 || data.u32(0).toInt() != data.size) return null
        val fields = data.copyOfRange(4, data.size).nulSeparatedStrings()
        if (fields.size < 4 || !fields[0].startsWith("VAS6154")) return null
        // Seen: "VAS6154A100", "192.168.61.54/24", "0011", "<serial>", "00", "00" (+ owner IP and SID when locked)
        return DiscoveredVci(from, fields[0], fields[1], fields[2], fields[3], fields)
    }
}

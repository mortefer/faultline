package com.mortefer.faultline.core

import java.io.Closeable
import java.net.Socket
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * A complete session with the VNCI (docs/PROTOCOL.md section 6): lock channel + TLS channel.
 * Open with [open], then open links to modules, then [close].
 */
class VciSession private constructor(
    private val lock: LockChannel,
    val connection: VciConnection,
    /** SHA-256 of the certificate the VNCI presented. */
    val certificateSha256: String?,
    /** The `0E` greeting, or null if none arrived in time. */
    val greeting: ByteArray?,
    private val log: VciLog,
) : Closeable {
    val modules: String get() = lock.modules

    /** Battery voltage measured by the VNCI, in mV (IoCtl `05`). */
    fun batteryMillivolts(): Long = VciConnection.ioctlValue(connection.ioctl(IOCTL_READ_VBATT))

    /** Ignition state from the OBD socket (IoCtl `10`). */
    fun ignitionOn(): Boolean = VciConnection.ioctlValue(connection.ioctl(IOCTL_READ_IGNITION)) != 0L

    /** WiFi signal as the VNCI sees it, in dBm (IoCtl `13`, signed value at offset 16). */
    fun wlanRssi(): Int? {
        val reply = connection.ioctl(IOCTL_GET_WLAN_STATUS)
        return if (reply.size >= 20) reply.u32(16).toInt() else null
    }

    /** Opens and starts a physical UDS link to one module. */
    fun openUdsLink(
        requestId: Int,
        responseId: Int = Uds.responseIdFor(requestId),
    ): ComLink =
        openLink(ComParams.isoTpPhysical(requestId, responseId), "%03X/%03X".format(requestId, responseId), false)

    /** Opens and starts a functional UDS link that accepts responses from all [entries]. */
    fun openFunctionalLink(entries: List<ComParams.IdEntry>): ComLink =
        openLink(ComParams.isoTpFunctional(entries), "functional, ${entries.size} IDs", true)

    /**
     * Opens a VW TP2.0 channel to [dest] (KWP2000 / UDS mix). Fails with status 0x1770 if no module
     * answers at that destination.
     */
    fun openTp20Link(dest: Int): ComLink =
        openLink(
            ComParams.tp20(dest),
            "TP2.0 %02X".format(dest),
            functional = false,
            linkType = ComParams.LINK_TP20,
            protocol = LinkProtocol.KWP_TP20,
        )

    /** Opens a link for an [AddressBook] transport (11-bit ISO-TP or TP2.0). */
    fun openLink(transport: Transport): ComLink =
        when (transport) {
            is Transport.Tp20 -> {
                openTp20Link(transport.dest)
            }

            is Transport.IsoTp -> {
                if (!transport.is11Bit) {
                    throw VciException(
                        "29-bit / extended addressing not supported yet ($transport)",
                    )
                }
                openUdsLink(transport.requestId.toInt(), transport.responseId.toInt())
            }
        }

    private fun openLink(
        block: ByteArray,
        description: String,
        functional: Boolean,
        linkType: Int = ComParams.LINK_ISOTP,
        protocol: LinkProtocol = LinkProtocol.UDS,
    ): ComLink {
        val handle = connection.createLink(linkType)
        val link = ComLink(connection, handle, description, functional, log, protocol)
        try {
            connection.setComParams(handle, block)
            link.start()
        } catch (e: Exception) {
            link.close()
            throw e
        }
        return link
    }

    override fun close() {
        connection.close()
        lock.close()
    }

    companion object {
        /** The VNCI's address in hotspot mode (FINDINGS 6.1). */
        const val DEFAULT_HOST = "192.168.61.54"

        private const val IOCTL_READ_VBATT = 0x05
        private const val IOCTL_READ_IGNITION = 0x10
        private const val IOCTL_GET_WLAN_STATUS = 0x13

        /**
         * Lock → TLS → greeting. With [odisStartup] also sends the three IoCtls ODIS sends first
         * (`83` with the client time, `85`, `86`); whether they are needed is still open.
         * [expectedSha256] null = accept any certificate (its fingerprint is in [certificateSha256]).
         */
        fun open(
            host: String = DEFAULT_HOST,
            log: VciLog = VciLog.NONE,
            expectedSha256: String? = null,
            odisStartup: Boolean = false,
            timeoutMs: Int = 5000,
            socketFactory: () -> Socket = { Socket() },
        ): VciSession {
            val lock = LockChannel(host, log, socketFactory = socketFactory)
            var connection: VciConnection? = null
            try {
                lock.open(timeoutMs)
                log.log("lock  acquired, SID ${lock.sid}, modules '${lock.modules}'")
                val trust = FingerprintTrustManager(expectedSha256)
                val tls = VciTls.connect(host, trust, timeoutMs, socketFactory)
                log.log("tls   ${tls.session.protocol} ${tls.session.cipherSuite}, cert sha256 ${trust.seenSha256}")
                connection = VciConnection(tls, log)
                val greeting =
                    try {
                        connection.greeting.get(GREETING_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                    } catch (_: TimeoutException) {
                        log.log("vci   no greeting within $GREETING_TIMEOUT_MS ms, continuing")
                        null
                    }
                val session = VciSession(lock, connection, trust.seenSha256, greeting, log)
                if (odisStartup) {
                    val time = ByteArray(8)
                    time.putU32(0, LocalDateTime.now().toEpochSecond(ZoneOffset.UTC))
                    // last 4 bytes copied from ODIS (01_phase1_all frame 1287), meaning unknown
                    byteArrayOf(0x00, 0x05, 0x58, 0x5A).copyInto(time, 4)
                    connection.ioctl(0x83, time)
                    connection.ioctl(0x85)
                    connection.ioctl(0x86)
                }
                return session
            } catch (e: Exception) {
                connection?.close()
                lock.close()
                throw e
            }
        }

        private const val GREETING_TIMEOUT_MS = 3000L
    }
}

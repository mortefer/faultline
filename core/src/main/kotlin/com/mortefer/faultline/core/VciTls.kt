package com.mortefer.faultline.core

import java.net.InetSocketAddress
import java.net.Socket
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509ExtendedTrustManager

/**
 * Trusts the VNCI's server certificate by SHA-256 fingerprint only (docs/PROTOCOL.md 5.1).
 *
 * The VNCI presents the public mbedTLS test certificate, which expires 2029-02-10 and names
 * `localhost`, so dates and hostname are deliberately not checked. With [expectedSha256] null
 * any certificate is accepted and recorded in [seenSha256] (trust on first use; the caller
 * decides what to do with it).
 */
class FingerprintTrustManager(
    private val expectedSha256: String?,
) : X509ExtendedTrustManager() {
    @Volatile
    var seenSha256: String? = null
        private set

    private fun check(chain: Array<out X509Certificate>?) {
        val leaf = chain?.firstOrNull() ?: throw CertificateException("VNCI sent no certificate")
        val fp = MessageDigest.getInstance("SHA-256").digest(leaf.encoded).toHex("")
        seenSha256 = fp
        if (expectedSha256 != null && !fp.equals(expectedSha256, ignoreCase = true)) {
            throw CertificateException("VNCI certificate fingerprint $fp does not match the expected $expectedSha256")
        }
    }

    override fun checkServerTrusted(
        chain: Array<out X509Certificate>?,
        authType: String?,
    ) = check(chain)

    override fun checkServerTrusted(
        chain: Array<out X509Certificate>?,
        authType: String?,
        socket: Socket?,
    ) = check(chain)

    override fun checkServerTrusted(
        chain: Array<out X509Certificate>?,
        authType: String?,
        engine: SSLEngine?,
    ) = check(chain)

    override fun checkClientTrusted(
        chain: Array<out X509Certificate>?,
        authType: String?,
    ): Unit = throw CertificateException("client side not supported")

    override fun checkClientTrusted(
        chain: Array<out X509Certificate>?,
        authType: String?,
        socket: Socket?,
    ): Unit = throw CertificateException("client side not supported")

    override fun checkClientTrusted(
        chain: Array<out X509Certificate>?,
        authType: String?,
        engine: SSLEngine?,
    ): Unit = throw CertificateException("client side not supported")

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}

object VciTls {
    const val PORT = 4500

    /** SNI ODIS sends; kept identical in case the firmware cares. */
    private const val SNI = "server"

    /** SHA-256 of the certificate seen on the tested unit (public mbedTLS test cert, FINDINGS 7.1). */
    const val KNOWN_MBEDTLS_TEST_CERT_SHA256 = "80cbc316aa58f8be722fd26b3026f077e61c82398599f9f719eade4bcd98173e"

    /**
     * Opens TCP [PORT] and completes the TLS handshake. [socketFactory] lets Android supply a
     * socket bound to the VNCI's WiFi network.
     */
    fun connect(
        host: String,
        trustManager: FingerprintTrustManager,
        timeoutMs: Int,
        socketFactory: () -> Socket = { Socket() },
    ): SSLSocket {
        val raw = socketFactory()
        raw.connect(InetSocketAddress(host, PORT), timeoutMs)
        val context = SSLContext.getInstance("TLSv1.3").apply { init(null, arrayOf(trustManager), null) }
        val tls = context.socketFactory.createSocket(raw, host, PORT, true) as SSLSocket
        tls.sslParameters =
            tls.sslParameters.apply {
                serverNames = listOf(SNIHostName(SNI))
                protocols = arrayOf("TLSv1.3")
                endpointIdentificationAlgorithm = null
            }
        tls.soTimeout = timeoutMs
        tls.startHandshake()
        return tls
    }
}

package it.frumorn.tratto.editor

import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.Socket
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManagerFactory

/** Only numeric local addresses. Never resolve a hostname or use a web proxy. */
internal object PeerTransport {
    const val PORT = 35733
    const val VERSION = "TOW01"

    fun address(text: String): Inet4Address? {
        val parts = text.trim().split('.')
        if (parts.size != 4) return null
        val bytes = ByteArray(4)
        for ((i, part) in parts.withIndex()) {
            val value = part.toIntOrNull() ?: return null
            if (value !in 0..255 || value.toString() != part) return null
            bytes[i] = value.toByte()
        }
        val host = InetAddress.getByAddress(bytes) as Inet4Address
        return host.takeIf { it.isSiteLocalAddress || it.isLinkLocalAddress }
    }

    /** The unauthenticated preface is only a certificate offer. No PIN, document
     * or other application data leaves the tablet until the displayed fingerprint
     * is confirmed and the TLS peer proves possession of this exact key. */
    fun pair(raw: Socket, confirm: (String) -> Boolean): SSLSocket {
        val input = DataInputStream(raw.getInputStream())
        val length = input.readInt()
        if (length !in 128..8192) throw IOException("Certificate length")
        val der = ByteArray(length).also { input.readFully(it) }
        val cert = CertificateFactory.getInstance("X.509")
            .generateCertificate(ByteArrayInputStream(der)) as X509Certificate
        cert.checkValidity()
        cert.verify(cert.publicKey)
        val fingerprint = MessageDigest.getInstance("SHA-256").digest(cert.encoded)
            .take(8).joinToString("") { "%02X".format(it.toInt() and 255) }
            .chunked(4).joinToString(" ")
        if (!confirm(fingerprint)) throw IOException("Pairing cancelled")
        val keys = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null)
            setCertificateEntry("receiver", cert)
        }
        val trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        trust.init(keys)
        val context = SSLContext.getInstance("TLS")
        context.init(null, trust.trustManagers, null)
        val tls = context.socketFactory.createSocket(raw, raw.inetAddress.hostAddress, raw.port, true) as SSLSocket
        tls.enabledProtocols = arrayOf("TLSv1.3")
        tls.tcpNoDelay = true
        tls.startHandshake()
        check(tls.session.peerCertificates.first() == cert)
        return tls
    }
}

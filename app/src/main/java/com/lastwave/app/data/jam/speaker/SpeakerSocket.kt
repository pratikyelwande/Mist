package com.lastwave.app.data.jam.speaker

import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.Socket
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket

internal fun DataInputStream.frame(limit: Int = MAX_PACKET): ByteArray {
    val size = readInt()
    require(size in 1..limit)
    return ByteArray(size).also { readFully(it) }
}

internal fun DataOutputStream.frame(bytes: ByteArray) {
    require(bytes.size in 1..MAX_PACKET)
    writeInt(bytes.size)
    write(bytes)
    flush()
}

/** Ephemeral identities. Both people compare the same two certificates before any queue data is sent. */
internal fun Socket.pair(host: Boolean, identity: HeldCertificate): Pair<SSLSocket, String> {
    tcpNoDelay = true
    soTimeout = 6000
    val own = identity.certificate.encoded
    DataOutputStream(getOutputStream()).frame(own)
    val other = DataInputStream(getInputStream()).frame(4096)
    val peer = CertificateFactory.getInstance("X.509").generateCertificate(other.inputStream()) as X509Certificate
    val credentials = HandshakeCertificates.Builder().heldCertificate(identity).addTrustedCertificate(peer).build()
    val factory = SSLContext.getInstance("TLS").apply {
        init(arrayOf(credentials.keyManager), arrayOf(credentials.trustManager), null)
    }.socketFactory
    val tls = factory.createSocket(this, inetAddress.hostAddress, port, true) as SSLSocket
    tls.useClientMode = !host
    if (host) tls.needClientAuth = true
    tls.startHandshake()
    require(tls.session.peerCertificates.first() == peer && peer != identity.certificate)
    val fingerprint = MessageDigest.getInstance("SHA-256").digest(if (host) own + peer.encoded else peer.encoded + own)
    val code = fingerprint.take(5).joinToString("") { "%02X".format(it) }.chunked(5).joinToString(" ")
    return tls to code
}

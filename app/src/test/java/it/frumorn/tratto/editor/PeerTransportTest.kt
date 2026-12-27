package it.frumorn.tratto.editor

import org.junit.Assert.*
import org.junit.Test

class PeerTransportTest {
    @Test fun privateAddresses() {
        for (ip in listOf("10.1.1.7", "192.168.137.1", "172.16.0.5", "172.31.0.1", "169.254.1.9")) {
            assertEquals(ip, PeerTransport.address(ip)?.hostAddress)
        }
    }

    @Test fun rejectOtherAddresses() {
        for (ip in listOf("172.32.0.1", "127.0.0.1", "example.org", "8.8.8.8", "192.168.1.256",
                "10.1.1", "10.1.01.1", "10.1.1.-1", "10.1.1.1:42", "0.0.0.0", "224.1.2.3")) {
            assertNull(ip, PeerTransport.address(ip))
        }
    }

    @Test fun desktopHandshake() {
        val python = System.getenv("TOW_TEST_PYTHON")
        org.junit.Assume.assumeTrue("Set TOW_TEST_PYTHON to enable desktop TLS test", !python.isNullOrBlank())
        val peer = ProcessBuilder(python, "../desktop/test_peer.py")
            .redirectError(ProcessBuilder.Redirect.INHERIT).start()
        try {
            val (port, pin, fingerprint) = peer.inputStream.bufferedReader().readLine().split(" ", limit = 3)
            fun connect() = java.net.Socket("127.0.0.1", port.toInt()).apply { soTimeout = 5000 }
            connect().use { raw ->
                assertThrows(java.io.IOException::class.java) {
                    PeerTransport.pair(raw) { false }
                }
            }
            connect().use { raw ->
                PeerTransport.pair(raw) { it == fingerprint }.use { tls ->
                    val hello = (PeerTransport.VERSION + pin).toByteArray()
                    java.io.DataOutputStream(tls.outputStream).apply {
                        writeInt(hello.size)
                        write(hello)
                        flush()
                    }
                    java.io.DataInputStream(tls.inputStream).apply {
                        assertEquals(2, readInt())
                        assertEquals(0x4f4b, readUnsignedShort())
                    }
                }
            }
            assertTrue(peer.waitFor(5, java.util.concurrent.TimeUnit.SECONDS))
            assertEquals(0, peer.exitValue())
        } finally {
            peer.destroyForcibly()
        }
    }
}

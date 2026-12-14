package dev.wuling.essentials.aa

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException

class AndroidAutoServerTest {
    @Test
    fun detectsListeningServerWithoutConnectingToIt() {
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            assertTrue(AndroidAutoServer.isListening(server.localPort))

            server.soTimeout = 300
            val accepted = try {
                server.accept().close()
                true
            } catch (_: SocketTimeoutException) {
                false
            }
            assertFalse("Server probe must not connect and consume AA's single server slot", accepted)
        }
    }

    @Test
    fun freePortIsNotListening() {
        val port = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        assertFalse(AndroidAutoServer.isListening(port))
    }
}

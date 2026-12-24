package io.github.rubinhos.streamiso.server

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.net.Inet4Address
import java.net.InetAddress

class DiscoveryTest {

    @Test
    fun readsAServersAnswer() {
        val json = """{"product": "StreamISO", "version": "0.7.0", "id": "4f1c", "name": "Den", "port": 8080, "hosts": []}"""
        assertEquals(
            FoundServer("4f1c", "Den", ServerAddress("http", "192.168.0.10", 8080)),
            Discovery.parseAnswer(json, "192.168.0.10"),
        )
    }

    @Test
    fun aServerWithoutANameIsStreamISO() {
        val json = """{"product": "StreamISO", "id": "4f1c", "name": "", "port": 9000}"""
        assertEquals("StreamISO", Discovery.parseAnswer(json, "10.0.0.2")?.name)
    }

    @Test
    fun ignoresAnythingElse() {
        assertNull(Discovery.parseAnswer("""{"product": "Other", "id": "x", "port": 8080}""", "10.0.0.2"))
        assertNull(Discovery.parseAnswer("""{"product": "StreamISO", "id": "", "port": 8080}""", "10.0.0.2"))
        assertNull(Discovery.parseAnswer("""{"product": "StreamISO", "id": "x", "port": 0}""", "10.0.0.2"))
        assertNull(Discovery.parseAnswer("who is StreamISO?", "10.0.0.2"))
    }

    @Test
    fun broadcastAddresses() {
        fun ip(text: String) = InetAddress.getByName(text) as Inet4Address
        assertEquals(ip("192.168.0.255"), Discovery.broadcastOf(ip("192.168.0.23"), 24))
        assertEquals(ip("10.1.255.255"), Discovery.broadcastOf(ip("10.1.2.3"), 16))
        assertEquals(ip("172.16.7.255"), Discovery.broadcastOf(ip("172.16.6.200"), 23))
        assertEquals(ip("100.91.189.120"), Discovery.broadcastOf(ip("100.91.189.120"), 32))
    }
}

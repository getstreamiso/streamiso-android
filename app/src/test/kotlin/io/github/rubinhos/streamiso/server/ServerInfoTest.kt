package io.github.rubinhos.streamiso.server

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ServerInfoTest {

    @Test
    fun readsTheServersInfo() {
        val json = """{"product": "StreamISO", "version": "0.7.0", "id": "4f1c", "name": "Den", "setup_needed": false}"""
        assertEquals(ServerInfo("4f1c", "Den", "0.7.0"), ServerInfo.parse(json))
    }

    @Test
    fun anotherServerIsNotStreamISO() {
        assertNull(ServerInfo.parse("""{"product": "Jellyfin"}"""))
        assertNull(ServerInfo.parse("<html></html>"))
    }
}

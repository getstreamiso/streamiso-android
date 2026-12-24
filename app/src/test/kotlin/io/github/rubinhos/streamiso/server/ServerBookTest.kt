package io.github.rubinhos.streamiso.server

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ServerBookTest {

    private val home = ServerAddress("http", "192.168.1.4", 8080)
    private val away = ServerAddress("http", "100.91.189.120", 8080)
    private val other = ServerAddress("http", "192.168.1.9", 8080)

    private val a = SavedServer("a", "Living room", ServerList(home, away))
    private val b = SavedServer("b", "Office", ServerList(other))

    @Test
    fun addsInOrderAndReplacesByID() {
        val book = ServerBook().save(a).save(b).save(a.copy(name = "Den"))
        assertEquals(listOf("a", "b"), book.servers.map { it.id })
        assertEquals("Den", book.find("a")?.name)
    }

    @Test
    fun aNewIDTakesThePlaceOfTheOldOne() {
        val book = ServerBook().save(a).save(b).use("a").save(a.copy(id = "a2"), previousId = "a")
        assertEquals(listOf("a2", "b"), book.servers.map { it.id })
        assertEquals("a2", book.currentId)
    }

    @Test
    fun removingTheCurrentServerLeavesNoneOpen() {
        val book = ServerBook().save(a).save(b).use("a").remove("a")
        assertEquals(listOf("b"), book.servers.map { it.id })
        assertNull(book.current)
    }

    @Test
    fun onlyAKnownServerCanBeUsed() {
        assertNull(ServerBook().save(a).use("nope").currentId)
    }

    @Test
    fun findsAServerByEitherAddress() {
        val book = ServerBook().save(a).save(b)
        assertEquals("a", book.at(away)?.id)
        assertEquals("b", book.at(other)?.id)
        assertNull(book.at(ServerAddress("http", "10.0.0.1", 8080)))
    }

    @Test
    fun survivesItsJSON() {
        val book = ServerBook().save(a.copy(addresses = ServerList(home, away, ServerChoice.SECOND))).save(b).use("b")
        assertEquals(book, ServerBook.parse(book.toJson()))
    }

    @Test
    fun anythingElseIsAnEmptyBook() {
        assertEquals(ServerBook(), ServerBook.parse(null))
        assertEquals(ServerBook(), ServerBook.parse("not json"))
        assertEquals(ServerBook(), ServerBook.parse("""{"servers": [{"id": "x", "first": "not an address/x"}]}"""))
    }
}

package io.github.rubinhos.streamiso.server

import android.content.Context

/** Keeps the servers the app knows on this device. */
class ServerStore(context: Context) {

    private val prefs = context.getSharedPreferences("servers", Context.MODE_PRIVATE)

    fun load(): ServerBook = ServerBook.parse(prefs.getString(KEY_BOOK, null))

    fun save(book: ServerBook) {
        prefs.edit().putString(KEY_BOOK, book.toJson()).apply()
    }

    /** Changes the book as [change] says, saves it, and gives the new one. */
    fun update(change: (ServerBook) -> ServerBook): ServerBook {
        val book = change(load())
        save(book)
        return book
    }

    private companion object {
        const val KEY_BOOK = "book"
    }
}

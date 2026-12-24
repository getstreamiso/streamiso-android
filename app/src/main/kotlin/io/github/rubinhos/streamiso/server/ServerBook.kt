package io.github.rubinhos.streamiso.server

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * A server the app knows: the [id] it gives in GET /api/info (the same at all its addresses), the [name] it goes by,
 * and its addresses. Its login is the WebView's cookie for those addresses.
 */
data class SavedServer(val id: String, val name: String, val addresses: ServerList)

/** The servers the app knows, in the order they were added, and the one it opens. Plain Kotlin, for the tests. */
data class ServerBook(val servers: List<SavedServer> = emptyList(), val currentId: String? = null) {

    val current: SavedServer? get() = servers.firstOrNull { it.id == currentId }

    fun find(id: String?): SavedServer? = servers.firstOrNull { it.id == id }

    /**
     * Adds [server], or replaces the one with its id. [previousId] is the id it was saved under before, if it changed:
     * an address that now answers as another server, or one added before its id was known.
     */
    fun save(server: SavedServer, previousId: String? = null): ServerBook {
        val replaced = setOfNotNull(server.id, previousId)
        val at = servers.indexOfFirst { it.id in replaced }
        val rest = servers.filterNot { it.id in replaced }
        val list = if (at < 0) rest + server else rest.toMutableList().apply { add(at.coerceAtMost(size), server) }
        val current = if (currentId != null && currentId in replaced) server.id else currentId
        return ServerBook(list, current)
    }

    fun remove(id: String): ServerBook =
        ServerBook(servers.filterNot { it.id == id }, currentId.takeIf { it != id })

    fun use(id: String?): ServerBook = copy(currentId = id?.takeIf { find(it) != null })

    /** A server already saved at [address], by either of its addresses. */
    fun at(address: ServerAddress): SavedServer? =
        servers.firstOrNull { it.addresses.first == address || it.addresses.second == address }

    fun toJson(): String {
        val list = JSONArray()
        for (s in servers) {
            list.put(
                JSONObject()
                    .put("id", s.id)
                    .put("name", s.name)
                    .put("first", s.addresses.first.baseUrl)
                    .put("second", s.addresses.second?.baseUrl ?: "")
                    .put("choice", s.addresses.choice.name),
            )
        }
        return JSONObject().put("servers", list).put("current", currentId ?: "").toString()
    }

    companion object {
        /** What [toJson] wrote; an empty book for anything else. Entries without a valid address are dropped. */
        fun parse(json: String?): ServerBook {
            if (json.isNullOrBlank()) return ServerBook()
            return try {
                val root = JSONObject(json)
                val list = root.optJSONArray("servers") ?: JSONArray()
                val servers = (0 until list.length()).mapNotNull { i ->
                    val o = list.optJSONObject(i) ?: return@mapNotNull null
                    val first = ServerAddress.parse(o.optString("first")) ?: return@mapNotNull null
                    val id = o.optString("id").ifBlank { return@mapNotNull null }
                    SavedServer(
                        id,
                        o.optString("name"),
                        ServerList(first, ServerAddress.parse(o.optString("second")), ServerChoice.parse(o.optString("choice"))),
                    )
                }
                ServerBook(servers, root.optString("current").ifBlank { null }).let { it.use(it.currentId) }
            } catch (_: JSONException) {
                ServerBook()
            }
        }
    }
}

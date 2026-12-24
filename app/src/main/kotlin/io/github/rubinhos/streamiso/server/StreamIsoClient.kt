package io.github.rubinhos.streamiso.server

import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

enum class Health { OK, NOT_STREAMISO, UNREACHABLE }

enum class DiscKind { DVD, CD }

/** From GET /api/info: what a StreamISO server says it is. [id] is the same at every address it is reached by. */
data class ServerInfo(val id: String, val name: String, val version: String) {
    companion object {
        /** Null unless [json] is a StreamISO server's answer. */
        fun parse(json: String): ServerInfo? = try {
            val info = JSONObject(json)
            if (info.optString("product") != "StreamISO") {
                null
            } else {
                ServerInfo(info.optString("id"), info.optString("name").ifBlank { "StreamISO" }, info.optString("version"))
            }
        } catch (_: JSONException) {
            null
        }
    }
}

/** Where [StreamIsoClient.reach] got: the address, how it answered, and what it said it is. */
data class Reached(val address: ServerAddress, val health: Health, val info: ServerInfo?)

/** From GET /api/sessions/main/status. [time] and [length] are seconds, null in a disc menu that has none. */
data class PlaybackState(val playing: Boolean, val time: Int?, val length: Int?)

/**
 * The few calls the app makes by itself. All of them block, so call them off the main thread.
 *
 * The app logs in the way its pages do: the server's own login page, in the WebView, leaves a session cookie.
 * [cookie] gives it for a URL (CookieManager's), and every call sends it. The server takes a cookie from a
 * caller that names no page origin, which the app's own calls do not.
 */
class StreamIsoClient(private val address: ServerAddress, private val cookie: (String) -> String? = { null }) {

    /** [timeoutMillis] is shorter when another address can be tried next. */
    fun checkHealth(timeoutMillis: Int = TIMEOUT_MILLIS): Health = info(timeoutMillis).second

    /** What the server says it is, and whether it answered as StreamISO. */
    fun info(timeoutMillis: Int = TIMEOUT_MILLIS): Pair<ServerInfo?, Health> = try {
        val (status, body) = request("GET", "/api/info", timeoutMillis)
        val info = if (status == HttpURLConnection.HTTP_OK) ServerInfo.parse(body) else null
        info to if (info != null) Health.OK else Health.NOT_STREAMISO
    } catch (_: IOException) {
        null to Health.UNREACHABLE
    }

    /** The name of the user logged in at this address, or null when nobody is (or the server did not answer). */
    fun user(timeoutMillis: Int = TIMEOUT_MILLIS): String? = try {
        val (status, body) = request("GET", "/api/me", timeoutMillis)
        if (status == HttpURLConnection.HTTP_OK) JSONObject(body).optString("name").ifBlank { null } else null
    } catch (_: JSONException) {
        null
    } catch (_: IOException) {
        null
    }

    /** Ends the login at this address. False if the server did not answer. */
    fun logout(timeoutMillis: Int = TIMEOUT_MILLIS): Boolean = try {
        request("POST", "/api/auth/logout", timeoutMillis, body = "{}")
        true
    } catch (_: IOException) {
        false
    }

    /** The kind of the disc that is open now, or null if nothing is open or the server did not answer. */
    fun currentDiscKind(): DiscKind? = try {
        val (status, body) = request("GET", SESSION)
        val player = JSONObject(body).optJSONObject("player")
        when {
            status != HttpURLConnection.HTTP_OK || player == null || player.isNull("id") -> null
            player.optString("kind") == "cd" -> DiscKind.CD
            player.optString("kind") == "dvd" -> DiscKind.DVD
            else -> null
        }
    } catch (_: JSONException) {
        null
    } catch (_: IOException) {
        null
    }

    /** Whether the disc plays and where it is, or null if nothing is open or the server did not answer. */
    fun playbackState(): PlaybackState? = try {
        val (status, body) = request("GET", "$SESSION/status")
        val player = JSONObject(body)
        if (status != HttpURLConnection.HTTP_OK || player.optString("state") == "idle") {
            null
        } else {
            PlaybackState(
                playing = player.optString("state") == "playing",
                time = player.optIntOrNull("time"),
                length = player.optIntOrNull("length"),
            )
        }
    } catch (_: JSONException) {
        null
    } catch (_: IOException) {
        null
    }

    /** One of the player's commands (see POST /api/sessions/<id>/command in StreamISO's docs/API.md). */
    fun command(action: String, value: Int? = null): Boolean = try {
        val body = JSONObject().put("action", action)
        if (value != null) body.put("value", value)
        request("POST", "$SESSION/command", body = body.toString()).first == HttpURLConnection.HTTP_OK
    } catch (_: IOException) {
        false
    }

    /** Moves [seconds] forward, or back when negative. False when the disc has no time to seek in. */
    fun skip(seconds: Int): Boolean {
        val state = playbackState() ?: return false
        val time = state.time ?: return false
        val length = state.length?.takeIf { it > 0 } ?: return false
        return command("seek", (time + seconds).coerceIn(0, length - 1))
    }

    /** Closes VLC on the server. Returns false if the server did not confirm it. */
    fun stop(): Boolean = try {
        request("POST", "$SESSION/stop", body = "{}").first == HttpURLConnection.HTTP_OK
    } catch (_: IOException) {
        false
    }

    private fun JSONObject.optIntOrNull(name: String): Int? =
        if (isNull(name)) null else optDouble(name).takeIf { !it.isNaN() }?.toInt()

    private fun request(
        method: String,
        path: String,
        timeoutMillis: Int = TIMEOUT_MILLIS,
        body: String? = null,
    ): Pair<Int, String> {
        val url = address.url(path)
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method
            connection.connectTimeout = timeoutMillis
            connection.readTimeout = timeoutMillis
            connection.instanceFollowRedirects = false
            cookie(url)?.takeIf { it.isNotBlank() }?.let { connection.setRequestProperty("Cookie", it) }
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { it.write(body.toByteArray()) }
            }
            val status = connection.responseCode
            val stream = if (status < HttpURLConnection.HTTP_BAD_REQUEST) connection.inputStream else connection.errorStream
            return status to stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        /** The session every page and app of a user shares (StreamISO's docs/API.md, "Sessions"). */
        const val SESSION = "/api/sessions/main"

        /**
         * The first of the addresses to try that answers as StreamISO, with [Health.OK]. If none does, the last one
         * tried and what was wrong with it. Blocks, so call it off the main thread.
         */
        fun reach(servers: ServerList, cookie: (String) -> String? = { null }): Reached {
            val list = servers.candidates
            var result = Reached(list.last(), Health.UNREACHABLE, null)
            for ((i, address) in list.withIndex()) {
                val (info, health) = StreamIsoClient(address, cookie).info(if (i < list.lastIndex) PROBE_MILLIS else TIMEOUT_MILLIS)
                result = Reached(address, health, info)
                if (health == Health.OK) break
            }
            return result
        }

        const val TIMEOUT_MILLIS = 5000

        /** Enough for a server that is on; short enough not to keep the viewer waiting before the second address. */
        const val PROBE_MILLIS = 3000
    }
}

package io.github.rubinhos.streamiso.server

import java.net.URI
import java.net.URISyntaxException

/** Which part of the StreamISO web interface a URL points to. */
enum class Route { CATALOG, PLAYER, OTHER }

/**
 * The address of a StreamISO server, and the rules for what the app may load from it.
 * Plain Kotlin with no Android classes, so that it can be unit tested and reused by a native client.
 */
data class ServerAddress(val scheme: String, val host: String, val port: Int) {

    val baseUrl: String get() = "$scheme://$host:$port"

    /** The address as the user would type it. */
    val display: String get() = if (scheme == "http") "$host:$port" else baseUrl

    fun url(path: String): String = baseUrl + path

    /** Top-level pages must come from this exact server. */
    fun allowsNavigation(url: String): Boolean {
        val uri = parseUri(url) ?: return false
        return isSameHost(uri) && uri.scheme.equals(scheme, ignoreCase = true) && effectivePort(uri) == port
    }

    /**
     * Frames and resources may come from any port of the same host, because the player page embeds
     * the video stream (the player's page) from another port. Anything on another host is refused.
     */
    fun allowsResource(url: String): Boolean {
        val uri = parseUri(url) ?: return false
        return when (uri.scheme?.lowercase()) {
            "data", "blob", "about" -> true
            "http", "https" -> isSameHost(uri)
            else -> false
        }
    }

    /** A link of a page to another site (a person's IMDb, an artist's Wikipedia): never loaded here, but the browser may open it. */
    fun opensInBrowser(url: String): Boolean {
        val uri = parseUri(url) ?: return false
        val web = uri.scheme.equals("http", ignoreCase = true) || uri.scheme.equals("https", ignoreCase = true)
        return web && !uri.host.isNullOrEmpty() && !isSameHost(uri)
    }

    /**
     * What a page of the server is. The library's tabs (`/`, `/favorites`, `/library/<name>`) are the catalog;
     * its other pages (a disc's, a genre's, a person's) are steps in the history, which Back closes. So is the
     * phone remote (`/player?session=2&remote=1`): it drives a disc playing elsewhere, which leaving it must not stop,
     * and it has no picture to turn the phone for.
     */
    fun routeOf(url: String): Route {
        if (!allowsNavigation(url)) return Route.OTHER
        val uri = parseUri(url)
        val path = uri?.path.orEmpty().trimEnd('/')
        val remote = uri?.rawQuery.orEmpty().split('&').contains("remote=1")
        return when {
            path == "" || path == "/favorites" || path.startsWith("/library/") -> Route.CATALOG
            path == "/player" && !remote -> Route.PLAYER
            else -> Route.OTHER
        }
    }

    /**
     * The player session the player page at [url] plays: its `session` (/player?session=2, as the server's
     * POST /api/play/<disc> names it), else the first one.
     */
    fun sessionOf(url: String): String =
        parseUri(url)?.rawQuery.orEmpty().split('&')
            .map { it.substringBefore('=') to it.substringAfter('=', "") }
            .firstOrNull { it.first == "session" && it.second.isNotEmpty() && it.second.all(Char::isLetterOrDigit) }
            ?.second ?: "1"

    private fun isSameHost(uri: URI) = uri.host.equals(host, ignoreCase = true)

    private fun effectivePort(uri: URI) = when {
        uri.port != -1 -> uri.port
        uri.scheme.equals("https", ignoreCase = true) -> 443
        else -> 80
    }

    companion object {
        /** The port StreamISO uses unless configured otherwise. */
        private const val DEFAULT_PORT = 8080

        /** Accepts "192.168.0.10:8080", "http://server.local:8080/" and so on. Returns null if invalid. */
        fun parse(input: String): ServerAddress? {
            val text = input.trim()
            if (text.isEmpty()) return null
            val uri = parseUri(if ("://" in text) text else "http://$text") ?: return null
            val scheme = uri.scheme?.lowercase()
            val host = uri.host?.lowercase()
            if (scheme != "http" && scheme != "https") return null
            if (host.isNullOrEmpty() || uri.userInfo != null) return null
            // StreamISO always lives at the root of its address.
            if (uri.path.orEmpty().trimEnd('/').isNotEmpty() || uri.query != null || uri.fragment != null) return null
            val port = when {
                uri.port != -1 -> uri.port
                scheme == "https" -> 443
                else -> DEFAULT_PORT
            }
            if (port !in 1..65535) return null
            return ServerAddress(scheme, host, port)
        }

        private fun parseUri(text: String): URI? = try {
            URI(text)
        } catch (_: URISyntaxException) {
            null
        }
    }
}

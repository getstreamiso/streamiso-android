package io.github.rubinhos.streamiso.web

import android.webkit.CookieManager
import io.github.rubinhos.streamiso.server.ServerAddress

/**
 * A server's login is the session cookie its login page left in the WebView, kept per address: each server (and
 * each of its addresses) has its own.
 */
object Logins {

    /** The cookies for [url], for the app's own calls. Any thread. */
    fun cookie(url: String): String? = CookieManager.getInstance().getCookie(url)

    /** Forgets every cookie the WebView keeps for [address]. */
    fun forget(address: ServerAddress) {
        val manager = CookieManager.getInstance()
        val url = address.baseUrl
        manager.getCookie(url)
            ?.split(";")
            ?.map { it.substringBefore("=").trim() }
            ?.filter { it.isNotEmpty() }
            ?.forEach { name -> manager.setCookie(url, "$name=; Max-Age=0; Path=/") }
        manager.flush()
    }
}

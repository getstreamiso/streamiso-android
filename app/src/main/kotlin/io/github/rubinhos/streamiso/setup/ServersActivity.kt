package io.github.rubinhos.streamiso.setup

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.ConnectivityManager
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import io.github.rubinhos.streamiso.R
import io.github.rubinhos.streamiso.server.Discovery
import io.github.rubinhos.streamiso.server.FoundServer
import io.github.rubinhos.streamiso.server.Health
import io.github.rubinhos.streamiso.server.SavedServer
import io.github.rubinhos.streamiso.server.ServerList
import io.github.rubinhos.streamiso.server.ServerStore
import io.github.rubinhos.streamiso.server.StreamIsoClient
import io.github.rubinhos.streamiso.web.Logins
import io.github.rubinhos.streamiso.web.WebShellActivity
import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * The servers the app knows, each with whether it answers and who is logged in there, and the StreamISO servers
 * found on the phone's network. Tap one to open it; Edit changes its addresses, Remove forgets it and logs out.
 * The first time, with no server yet, it searches the network by itself.
 */
class ServersActivity : Activity() {

    private val background: ExecutorService = Executors.newFixedThreadPool(4)

    private lateinit var store: ServerStore
    private lateinit var knownList: LinearLayout
    private lateinit var knownEmpty: TextView
    private lateinit var foundList: LinearLayout
    private lateinit var foundStatus: TextView
    private lateinit var searchButton: Button

    private var found: List<FoundServer> = emptyList()
    private var searching = false

    // Bumped on every render, so that a late status answer for an old row is ignored.
    private var renderGeneration = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_servers)
        store = ServerStore(this)
        knownList = findViewById(R.id.known_list)
        knownEmpty = findViewById(R.id.known_empty)
        foundList = findViewById(R.id.found_list)
        foundStatus = findViewById(R.id.found_status)
        searchButton = findViewById(R.id.search_button)

        findViewById<View>(R.id.add_button).setOnClickListener { openForm(null) }
        searchButton.setOnClickListener { search() }
        foundStatus.text = getString(R.string.servers_search_hint)
        if (store.load().servers.isEmpty()) search()
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    override fun onDestroy() {
        background.shutdownNow()
        super.onDestroy()
    }

    // ------------------------------------------------------------------ the known servers

    private fun render() {
        val generation = ++renderGeneration
        val book = store.load()
        knownList.removeAllViews()
        knownEmpty.visibility = if (book.servers.isEmpty()) View.VISIBLE else View.GONE
        for (server in book.servers) {
            val row = LayoutInflater.from(this).inflate(R.layout.item_server, knownList, false)
            val current = server.id == book.currentId
            row.findViewById<TextView>(R.id.server_name).text =
                if (current) getString(R.string.servers_current, server.name) else server.name
            row.findViewById<TextView>(R.id.server_address).text = addressesOf(server)
            val status = row.findViewById<TextView>(R.id.server_status)
            status.text = getString(R.string.servers_checking)
            row.setOnClickListener { open(server) }
            row.findViewById<View>(R.id.edit_button).setOnClickListener { openForm(server) }
            row.findViewById<View>(R.id.remove_button).setOnClickListener { confirmRemove(server) }
            knownList.addView(row)
            background.execute {
                val reached = StreamIsoClient.reach(server.addresses)
                val user = if (reached.health == Health.OK) {
                    StreamIsoClient(reached.address, Logins::cookie).user(StreamIsoClient.PROBE_MILLIS)
                } else {
                    null
                }
                runOnUiThread {
                    if (!isDestroyed && generation == renderGeneration) status.text = statusText(reached.health, user)
                }
            }
        }
        renderFound()
    }

    private fun statusText(health: Health, user: String?): String = when (health) {
        Health.OK -> if (user != null) getString(R.string.servers_online_user, user) else getString(R.string.servers_online)
        Health.NOT_STREAMISO -> getString(R.string.servers_not_streamiso)
        Health.UNREACHABLE -> getString(R.string.servers_no_answer)
    }

    private fun addressesOf(server: SavedServer): String =
        listOfNotNull(server.addresses.first, server.addresses.second).joinToString(" / ") { it.display }

    private fun open(server: SavedServer) {
        store.update { it.use(server.id) }
        // Replaces everything: a shell that was open still shows the other server.
        startActivity(
            Intent(this, WebShellActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
        )
        finish()
    }

    private fun openForm(server: SavedServer?) {
        val intent = Intent(this, ServerSetupActivity::class.java)
        if (server != null) intent.putExtra(ServerSetupActivity.EXTRA_SERVER_ID, server.id)
        startActivity(intent)
    }

    private fun confirmRemove(server: SavedServer) {
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.servers_remove_title, server.name))
            .setMessage(R.string.servers_remove_message)
            .setPositiveButton(R.string.servers_remove) { _, _ -> remove(server) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    // Logs out on the server (if it answers), then forgets the login and the server here.
    private fun remove(server: SavedServer) {
        store.update { it.remove(server.id) }
        render()
        val addresses = listOfNotNull(server.addresses.first, server.addresses.second)
        background.execute {
            val reached = StreamIsoClient.reach(server.addresses)
            if (reached.health == Health.OK) StreamIsoClient(reached.address, Logins::cookie).logout(StreamIsoClient.PROBE_MILLIS)
            runOnUiThread { addresses.forEach(Logins::forget) }
        }
    }

    // ------------------------------------------------------------------ the network

    private fun search() {
        if (searching) return
        searching = true
        searchButton.isEnabled = false
        foundStatus.text = getString(R.string.servers_searching)
        val targets = broadcastTargets()
        background.execute {
            val answers = Discovery.search(targets)
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                searching = false
                searchButton.isEnabled = true
                found = answers
                renderFound()
            }
        }
    }

    private fun renderFound() {
        foundList.removeAllViews()
        if (searching) return
        val book = store.load()
        // A server already in the list is not offered again, at whichever address it answered.
        val fresh = found.filter { book.find(it.id) == null && book.at(it.address) == null }
        foundStatus.text = when {
            fresh.isNotEmpty() -> getString(R.string.servers_found_hint)
            found.isNotEmpty() -> getString(R.string.servers_found_known)
            else -> getString(R.string.servers_found_none)
        }
        for (server in fresh) {
            val row = LayoutInflater.from(this).inflate(R.layout.item_server, foundList, false)
            row.findViewById<TextView>(R.id.server_name).text = server.name
            row.findViewById<TextView>(R.id.server_address).text = server.address.display
            row.findViewById<View>(R.id.server_status).visibility = View.GONE
            row.findViewById<View>(R.id.server_buttons).visibility = View.GONE
            row.setOnClickListener { add(server) }
            foundList.addView(row)
        }
    }

    private fun add(server: FoundServer) {
        val saved = SavedServer(server.id, server.name, ServerList(server.address))
        store.update { it.save(saved) }
        open(saved)
    }

    /** The broadcast address of each IPv4 network the phone is on, and the general one. */
    private fun broadcastTargets(): List<InetAddress> {
        val targets = LinkedHashSet<InetAddress>()
        val connectivity = getSystemService(ConnectivityManager::class.java)
        for (network in connectivity?.allNetworksCompat().orEmpty()) {
            val links = connectivity?.getLinkProperties(network)?.linkAddresses.orEmpty()
            for (link in links) {
                val ip = link.address
                if (ip is Inet4Address && !ip.isLoopbackAddress) targets.add(Discovery.broadcastOf(ip, link.prefixLength))
            }
        }
        targets.add(InetAddress.getByAddress(byteArrayOf(-1, -1, -1, -1)))
        return targets.toList()
    }

    // The active network first. allNetworks is deprecated, but it is the only way to see the Wi-Fi network as well
    // as a VPN (Tailscale) that is the active one.
    @Suppress("DEPRECATION")
    private fun ConnectivityManager.allNetworksCompat() = listOfNotNull(activeNetwork) + allNetworks.toList()
}

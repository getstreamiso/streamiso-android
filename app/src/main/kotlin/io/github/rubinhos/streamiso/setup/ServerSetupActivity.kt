package io.github.rubinhos.streamiso.setup

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.ProgressBar
import android.widget.TextView
import io.github.rubinhos.streamiso.R
import io.github.rubinhos.streamiso.server.Health
import io.github.rubinhos.streamiso.server.Reached
import io.github.rubinhos.streamiso.server.SavedServer
import io.github.rubinhos.streamiso.server.ServerAddress
import io.github.rubinhos.streamiso.server.ServerStore
import io.github.rubinhos.streamiso.server.StreamIsoClient
import io.github.rubinhos.streamiso.web.WebShellActivity
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * The form for a server: its address. It checks it with GET /api/info before saving, and saves the server under the id it gives. With
 * [EXTRA_SERVER_ID] it changes that server; without, it adds one.
 */
class ServerSetupActivity : Activity() {

    private val background: ExecutorService = Executors.newSingleThreadExecutor()

    private lateinit var addressInput: EditText
    private lateinit var errorText: TextView
    private lateinit var connectButton: Button
    private lateinit var progress: ProgressBar

    // The server being changed, or null for a new one.
    private var editing: SavedServer? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_server_setup)

        addressInput = findViewById(R.id.address_input)
        errorText = findViewById(R.id.error_text)
        connectButton = findViewById(R.id.connect_button)
        progress = findViewById(R.id.progress)

        editing = ServerStore(this).load().find(intent.getStringExtra(EXTRA_SERVER_ID))
        findViewById<TextView>(R.id.setup_title).text =
            editing?.let { getString(R.string.setup_edit_title, it.name) } ?: getString(R.string.setup_title)
        if (savedInstanceState == null) {
            editing?.let { addressInput.setText(it.address.display) }
        }
        connectButton.setOnClickListener { connect() }
        val go = TextView.OnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO) {
                connect()
                true
            } else {
                false
            }
        }
        addressInput.setOnEditorActionListener(go)
    }

    override fun onDestroy() {
        background.shutdownNow()
        super.onDestroy()
    }

    private fun connect() {
        val address = ServerAddress.parse(addressInput.text.toString())
        if (address == null) {
            showError(getString(R.string.setup_error_invalid))
            return
        }
        setBusy(true)
        errorText.visibility = View.GONE
        background.execute {
            val reached = StreamIsoClient.reach(address)
            runOnUiThread {
                if (!isDestroyed) onChecked(reached)
            }
        }
    }

    private fun onChecked(reached: Reached) {
        setBusy(false)
        val info = reached.info
        when (reached.health) {
            Health.OK -> {
                if (info == null) return
                // Saved under the id it gives: an address of a server already in the list joins that one.
                val server = SavedServer(info.id, info.name, reached.address)
                ServerStore(this).update { it.save(server, editing?.id).use(server.id) }
                // Replaces everything: a shell that was open still points to the old address.
                startActivity(
                    Intent(this, WebShellActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
                )
                finish()
            }
            Health.NOT_STREAMISO -> showError(getString(R.string.setup_error_not_streamiso, reached.address.display))
            Health.UNREACHABLE -> showError(getString(R.string.setup_error_unreachable, reached.address.display))
        }
    }

    private fun showError(message: String) {
        errorText.text = message
        errorText.visibility = View.VISIBLE
    }

    private fun setBusy(busy: Boolean) {
        connectButton.isEnabled = !busy
        addressInput.isEnabled = !busy
        progress.visibility = if (busy) View.VISIBLE else View.INVISIBLE
    }

    companion object {
        /** The id of the server to change. */
        const val EXTRA_SERVER_ID = "server_id"
    }
}

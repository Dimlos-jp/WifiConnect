package local.wificonnect

import android.app.Activity
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import rikka.shizuku.Shizuku

/** Minimal UI for testing: loads the saved networks and connects to the one you tap. */
class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var listBox: LinearLayout
    private lateinit var logView: TextView

    private val permListener = Shizuku.OnRequestPermissionResultListener { _, _ -> refreshStatus() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (16 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        status = TextView(this)
        root.addView(status)
        root.addView(Button(this).apply {
            text = "Request Shizuku permission"
            setOnClickListener { requestPermission() }
        })
        root.addView(Button(this).apply {
            text = "Load saved networks"
            setOnClickListener { loadList() }
        })
        listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(listBox)
        logView = TextView(this).apply { setTextIsSelectable(true); textSize = 12f }
        root.addView(logView)
        setContentView(ScrollView(this).apply { addView(root) })
        Shizuku.addRequestPermissionResultListener(permListener)
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    override fun onDestroy() {
        Shizuku.removeRequestPermissionResultListener(permListener)
        super.onDestroy()
    }

    private fun ready(): Boolean =
        Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED

    private fun refreshStatus() {
        status.text = when {
            !Shizuku.pingBinder() -> "Shizuku: not running"
            Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED -> "Shizuku: running / no permission"
            else -> "Shizuku: running / permission granted"
        }
    }

    private fun requestPermission() {
        if (!Shizuku.pingBinder()) { log("Shizuku is not running"); return }
        Shizuku.requestPermission(0)
    }

    private fun log(s: String) = runOnUiThread { logView.append(s + "\n") }

    private fun loadList() {
        if (!ready()) { log("Shizuku is not running or permission is not granted"); return }
        Thread {
            try {
                val nets = WifiBridge.listSaved { log(it) }
                runOnUiThread {
                    listBox.removeAllViews()
                    nets.forEach { n ->
                        listBox.addView(Button(this).apply {
                            text = "${n.ssid}  (id=${n.netId})"
                            setOnClickListener { connect(n.ssid) }
                        })
                    }
                }
                log("Saved networks: ${nets.size}")
            } catch (t: Throwable) {
                log("Failed to load the list: ${t.javaClass.simpleName}: ${t.message}")
            }
        }.start()
    }

    private fun connect(ssid: String) {
        Thread {
            try {
                val (st, detail) = WifiBridge.connect(ssid) { log(it) }
                log("[$st] $detail")
            } catch (t: Throwable) {
                log("Failed to connect: ${t.javaClass.simpleName}: ${t.message}")
            }
        }.start()
    }
}

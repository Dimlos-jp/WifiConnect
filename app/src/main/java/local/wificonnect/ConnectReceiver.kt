package local.wificonnect

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Log
import rikka.shizuku.Shizuku

/**
 * Intent: local.wificonnect.CONNECT
 *   extra ssid          (String, required)
 *   extra reply_action  (String, optional) action of the broadcast that carries the result back
 *   extra reply_package (String, optional) package to send the reply to
 *                       (com.arlosoft.macrodroid for MacroDroid, net.dinglisch.android.taskerm for Tasker)
 * Reply extras: status / detail / ssid
 *   status: ok, requested, not_found, failed, no_shizuku, no_permission, error
 */
class ConnectReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val ssid = intent.getStringExtra("ssid") ?: return
        val replyAction = intent.getStringExtra("reply_action")
        val replyPackage = intent.getStringExtra("reply_package")
        val pending = goAsync()
        Thread {
            val (status, detail) = try {
                when {
                    !Shizuku.pingBinder() -> "no_shizuku" to "Shizuku is not running"
                    Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED ->
                        "no_permission" to "Shizuku permission not granted. Open the app and allow it"
                    else -> WifiBridge.connect(ssid) { Log.d(TAG, it) }
                }
            } catch (t: Throwable) {
                Log.e(TAG, "connect failed", t)
                "error" to "${t.javaClass.simpleName}: ${t.message}"
            }
            Log.i(TAG, "ssid=$ssid status=$status detail=$detail")
            if (!replyAction.isNullOrEmpty()) {
                context.sendBroadcast(Intent(replyAction).apply {
                    if (!replyPackage.isNullOrEmpty()) setPackage(replyPackage)
                    putExtra("ssid", ssid)
                    putExtra("status", status)
                    putExtra("detail", detail)
                })
            }
            pending.finish()
        }.start()
    }

    companion object {
        private const val TAG = "WifiConnect"
    }
}

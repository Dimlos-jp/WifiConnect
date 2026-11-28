package local.wificonnect

import android.annotation.SuppressLint
import android.content.AttributionSource
import android.net.wifi.WifiConfiguration
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Parcel
import org.lsposed.hiddenapibypass.HiddenApiBypass
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuBinderWrapper
import rikka.shizuku.SystemServiceHelper
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

data class SavedNet(val netId: Int, val ssid: String)

/**
 * Calls IWifiManager directly with Shizuku (shell uid) privileges to list saved networks
 * and to connect to one by netId. Passphrases are never handled.
 *
 * The IWifiManager method signatures differ between Android versions, so methods are
 * looked up by name and their arguments are built from the parameter types.
 * The signature that was actually used is written to the log callback.
 */
object WifiBridge {
    private const val SHELL_PKG = "com.android.shell"
    private const val IWIFI = "android.net.wifi.IWifiManager"
    private const val LISTENER = "android.net.wifi.IActionListener"

    @Volatile
    private var bypassed = false

    private fun ensureBypass() {
        if (!bypassed) {
            HiddenApiBypass.addHiddenApiExemptions("L")
            bypassed = true
        }
    }

    private fun iwifi(): Any {
        ensureBypass()
        val stub = Class.forName("$IWIFI\$Stub")
        val raw = SystemServiceHelper.getSystemService("wifi") ?: error("wifi service not found")
        return stub.getMethod("asInterface", IBinder::class.java)
            .invoke(null, ShizukuBinderWrapper(raw))!!
    }

    /** Builds the AttributionSource that WifiManager normally puts into extras, using the shell uid. */
    @SuppressLint("NewApi")
    private fun attributionBundle(): Bundle {
        val b = Bundle()
        if (Build.VERSION.SDK_INT >= 31) {
            try {
                val src = AttributionSource.Builder(Shizuku.getUid())
                    .setPackageName(SHELL_PKG)
                    .build()
                b.putParcelable("EXTRA_PARAM_KEY_ATTRIBUTION_SOURCE", src)
            } catch (_: Throwable) {
            }
        }
        return b
    }

    private class Args(val netId: Int = -1, val listener: Any? = null)

    private fun call(svc: Any, name: String, a: Args, log: (String) -> Unit): Any? {
        val m = Class.forName(IWIFI).methods.firstOrNull { it.name == name }
            ?: error("IWifiManager.$name not found")
        log("Using: ${m.toGenericString()}")
        var stringSeen = false
        var intSeen = 0
        val args = m.parameterTypes.map { t ->
            when {
                t == String::class.java -> if (!stringSeen) { stringSeen = true; SHELL_PKG } else null
                t == Bundle::class.java -> attributionBundle()
                t == Integer.TYPE -> if (intSeen++ == 0) a.netId else 0
                t == java.lang.Long.TYPE -> 0L
                t == java.lang.Boolean.TYPE -> false
                t == IBinder::class.java -> Binder()
                t.name == LISTENER -> a.listener
                else -> null
            }
        }.toTypedArray()
        return try {
            m.invoke(svc, *args)
        } catch (e: InvocationTargetException) {
            throw e.targetException ?: e
        }
    }

    /** Saved networks, de-duplicated by netId. */
    fun listSaved(log: (String) -> Unit = {}): List<SavedNet> {
        val svc = iwifi()
        for (name in listOf("getPrivilegedConfiguredNetworks", "getConfiguredNetworks")) {
            val nets = try {
                fetch(svc, name, log)
            } catch (t: Throwable) {
                log("$name failed: ${t.javaClass.simpleName}: ${t.message}")
                emptyList()
            }
            if (nets.isNotEmpty()) return nets
            log("$name returned 0 networks")
        }
        return emptyList()
    }

    private fun fetch(svc: Any, name: String, log: (String) -> Unit): List<SavedNet> {
        val res = call(svc, name, Args(), log)
        log("Return class: ${res?.javaClass?.name}")
        val items: List<*> = when (res) {
            null -> emptyList<Any>()
            is List<*> -> res
            else -> res.javaClass.getMethod("getList").invoke(res) as? List<*> ?: emptyList<Any>()
        }
        log("Elements: ${items.size} / first element type: ${items.firstOrNull()?.javaClass?.name}")
        return items.filterIsInstance<WifiConfiguration>()
            .map { SavedNet(it.networkId, it.SSID.orEmpty().removeSurrounding("\"")) }
            .distinctBy { it.netId }
    }

    private fun makeListener(onResult: (Boolean, Int) -> Unit): Any {
        val iface = Class.forName(LISTENER)
        // Binder that receives the callback from system_server. oneway: 1=onSuccess, 2=onFailure(int)
        val binder = object : Binder() {
            override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean =
                when (code) {
                    1 -> { onResult(true, 0); true }
                    2 -> {
                        val r = try { data.enforceInterface(LISTENER); data.readInt() } catch (_: Throwable) { -1 }
                        onResult(false, r); true
                    }
                    else -> super.onTransact(code, data, reply, flags)
                }
        }
        return Proxy.newProxyInstance(WifiBridge::class.java.classLoader, arrayOf(iface)) { _, method, args ->
            when (method.name) {
                "asBinder" -> binder
                "onSuccess" -> { onResult(true, 0); null }
                "onFailure" -> { onResult(false, (args?.getOrNull(0) as? Int) ?: -1); null }
                else -> null
            }
        }
    }

    /**
     * Connects to a saved network by SSID.
     * Returns a status ("ok" / "requested" / "not_found" / "failed") and a detail message.
     * "ok" only means the connection request was accepted, not that the connection is established.
     */
    fun connect(ssid: String, log: (String) -> Unit = {}): Pair<String, String> {
        val target = listSaved(log).firstOrNull { it.ssid == ssid }
            ?: return "not_found" to "No saved network named '$ssid'"
        val latch = CountDownLatch(1)
        val result = AtomicReference<Pair<Boolean, Int>?>(null)
        val listener = makeListener { ok, reason -> result.set(ok to reason); latch.countDown() }
        call(iwifi(), "connect", Args(target.netId, listener), log)
        latch.await(5, TimeUnit.SECONDS)
        val r = result.get()
        return when {
            r == null -> "requested" to "Connection request sent (no callback received) netId=${target.netId}"
            r.first -> "ok" to "Connection request accepted netId=${target.netId}"
            else -> "failed" to "Request rejected reason=${r.second} netId=${target.netId}"
        }
    }
}

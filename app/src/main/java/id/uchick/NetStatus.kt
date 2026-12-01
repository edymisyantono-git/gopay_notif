package id.uchick

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Overall connection shown in the online/offline badge on every screen. */
enum class ConnLevel(val label: String) {
    ONLINE("Online"),
    SERVER_DOWN("Server Pi?"),
    OFFLINE("Offline"),
}

/** Pure decision for the badge, unit-tested. */
object ConnRules {
    /**
     * [internet]: the phone has a validated internet connection. [serverOk]: the last contact with
     * the shop server (sync / relay) worked, null when this phone does not use the server at all.
     */
    fun level(internet: Boolean, serverOk: Boolean?): ConnLevel = when {
        !internet -> ConnLevel.OFFLINE
        serverOk == false -> ConnLevel.SERVER_DOWN
        else -> ConnLevel.ONLINE
    }

    fun text(level: ConnLevel, pending: Int): String =
        level.label + if (pending > 0) " · $pending tertunda" else ""
}

/**
 * Whether the phone currently has working internet (Android's "validated" network), kept up to
 * date with a ConnectivityManager callback. Needs ACCESS_NETWORK_STATE.
 */
object NetStatus {
    private val _internet = MutableStateFlow(true)
    val internet: StateFlow<Boolean> = _internet
    private var started = false

    @Synchronized
    fun init(ctx: Context) {
        if (started) return
        started = true
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return
        fun usable(caps: NetworkCapabilities?) = caps != null &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        fun set(v: Boolean, why: String) {
            if (_internet.value != v) Log.i("UChick", "internet ${if (v) "ON" else "OFF"} ($why)")
            _internet.value = v
        }
        // Re-reading activeNetwork right after a loss can still return the old network for a
        // moment (that showed "Server Pi?" instead of "Offline"), so trust the callback values.
        fun recheck(why: String) = set(
            try { cm.activeNetwork?.let { usable(cm.getNetworkCapabilities(it)) } ?: false } catch (e: Exception) { false },
            why,
        )
        val callback = if (Build.VERSION.SDK_INT >= 24) {
            // Default network: exactly the one the app's traffic uses.
            object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = set(usable(caps), "caps")
                override fun onLost(network: Network) = set(false, "lost")
            }
        } else {
            // Android 6: any internet network; on a loss ask which network (if any) is left.
            object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                    if (usable(caps)) set(true, "caps") else recheck("caps")
                }
                override fun onLost(network: Network) = recheck("lost")
            }
        }
        try {
            if (Build.VERSION.SDK_INT >= 24) cm.registerDefaultNetworkCallback(callback)
            else cm.registerNetworkCallback(NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(), callback)
        } catch (e: Exception) {
            Log.w("UChick", "network callback not registered", e)
        }
        recheck("start")
    }
}

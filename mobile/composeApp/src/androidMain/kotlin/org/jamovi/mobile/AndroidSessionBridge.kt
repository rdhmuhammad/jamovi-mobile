package org.jamovi.mobile

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner

/**
 * Registers Android foreground/background lifecycle and ConnectivityManager callbacks to drive `JM-203` recovery.
 */
internal fun registerAndroidSessionObservers(
    context: Context,
    lifecycleOwner: LifecycleOwner,
    controller: JamoviWorkspaceController,
): () -> Unit {
    var wasStopped = false

    val lifecycleObserver = LifecycleEventObserver { _, event ->
        when (event) {
            Lifecycle.Event.ON_STOP -> {
                wasStopped = true
            }
            Lifecycle.Event.ON_RESUME -> {
                if (wasStopped) {
                    wasStopped = false
                    controller.onForegroundResumed()
                }
            }
            else -> Unit
        }
    }
    lifecycleOwner.lifecycle.addObserver(lifecycleObserver)

    val connectivityManager = runCatching {
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    }.getOrNull()

    var networkCallback: ConnectivityManager.NetworkCallback? = null
    if (connectivityManager != null) {
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                val caps = connectivityManager.getNetworkCapabilities(network)
                if (caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true) {
                    controller.onNetworkAvailable()
                }
            }
        }
        val registered = runCatching {
            connectivityManager.registerDefaultNetworkCallback(cb)
        }.isSuccess
        if (registered) {
            networkCallback = cb
        }
    }

    return {
        lifecycleOwner.lifecycle.removeObserver(lifecycleObserver)
        if (connectivityManager != null && networkCallback != null) {
            runCatching { connectivityManager.unregisterNetworkCallback(networkCallback) }
        }
    }
}

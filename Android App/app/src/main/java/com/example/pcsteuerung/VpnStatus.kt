package com.example.pcsteuerung

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

/**
 * Kleine Anzeige "VPN aktiv" (z. B. WireGuard, Tailscale, OpenVPN).
 * Ohne aktives VPN wird gar nichts gezeichnet, auch kein Abstand.
 * Android meldet alle VPNs gleich; welche App das VPN macht, ist nicht sichtbar.
 */
@Composable
internal fun VpnIndicator(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val cm = remember(context) {
        context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    }
    var active by remember { mutableStateOf(isVpnActive(context)) }
    DisposableEffect(cm) {
        if (cm == null) return@DisposableEffect onDispose {}
        val update = { active = isVpnActive(context) }
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = update()
            override fun onLost(network: Network) = update()
            override fun onCapabilitiesChanged(
                network: Network,
                networkCapabilities: NetworkCapabilities,
            ) = update()
        }
        cm.registerDefaultNetworkCallback(callback)
        update()
        onDispose { runCatching { cm.unregisterNetworkCallback(callback) } }
    }
    if (!active) return
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(16.dp))
            Text(stringResource(R.string.vpn_active), style = MaterialTheme.typography.labelLarge)
        }
    }
}

/** Prüft, ob auf dem Gerät gerade ein VPN aktiv ist. */
internal fun isVpnActive(context: Context): Boolean {
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
    val active = cm.activeNetwork
    if (active != null) {
        val caps = cm.getNetworkCapabilities(active)
        if (caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return true
        if (caps != null && !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)) return true
    }
    // Split-Tunnel (z. B. WireGuard nur fuer bestimmte Netze): VPN kann neben
    // dem aktiven Netz in der Liste stehen.
    return anyVpnNetwork(cm)
}

// allNetworks ist ab API 36 als veraltet markiert; eine synchrone Alternative
// gibt es nicht (nur Callbacks). Fuer den Schnappschuss beim Oeffnen bleibt es.
@Suppress("DEPRECATION")
private fun anyVpnNetwork(cm: ConnectivityManager): Boolean =
    runCatching {
        cm.allNetworks.any { network ->
            cm.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
        }
    }.getOrDefault(false)

package com.example.pcsteuerung

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkAddress
import android.net.Network
import android.net.NetworkCapabilities
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.URL
import java.util.Collections
import java.util.concurrent.*

/**
 * Ein im lokalen WLAN-Subnetz gefundener PC-Steuerung-Agent.
 */
data class DiscoveredPc(
    val name: String,
    val host: String,
    val port: Int,
    val mac: String?,
    val wolEnabled: Boolean,
)

private const val AGENT_PORT = 8000
private const val CONNECT_TIMEOUT_MS = 800
private const val READ_TIMEOUT_MS = 800
private const val SCAN_THREADS = 50
private const val HOSTS_PER_OCTET = 254

/**
 * Ermittelt die lokale IPv4-Adresse des aktiven WLANs.
 * Liefert null, wenn kein WLAN mit IPv4 aktiv ist.
 */
fun localIpv4(context: Context): String? {
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return null
    val network = discoveryWifiNetwork(cm) ?: return null
    val linkProps = cm.getLinkProperties(network) ?: return null
    return linkProps.linkAddresses
        .firstOrNull { it.address is Inet4Address }?.address?.hostAddress
}

/**
 * Scannt das lokale WLAN-Subnetz nach PC-Steuerung-Agenten (Port 8000, GET /pairing-info).
 * Liefert eine Liste aller gefundenen PCs (blockierend, daher auf Dispatchers.IO rufen).
 */
fun discoverPcs(context: Context): List<DiscoveredPc> {
    val localIp = localIpv4(context) ?: return emptyList()
    val subnet = localIp.substringBeforeLast(".")
    val results = Collections.synchronizedList(mutableListOf<DiscoveredPc>())
    val executor = Executors.newFixedThreadPool(SCAN_THREADS)
    val latch = CountDownLatch(HOSTS_PER_OCTET - 1)

    for (i in 1..(HOSTS_PER_OCTET - 1)) {
        val host = "$subnet.$i"
        executor.execute {
            try {
                val socket = java.net.Socket()
                socket.connect(java.net.InetSocketAddress(host, AGENT_PORT), CONNECT_TIMEOUT_MS)
                socket.use { }
                try {
                    val url = URL("http://$host:$AGENT_PORT/pairing-info")
                    val conn = url.openConnection() as HttpURLConnection
                    conn.connectTimeout = CONNECT_TIMEOUT_MS
                    conn.readTimeout = READ_TIMEOUT_MS
                    conn.requestMethod = "GET"
                    conn.doInput = true
                    if (conn.responseCode == 200) {
                        val body = conn.inputStream.bufferedReader().readText()
                        val json = org.json.JSONObject(body)
                        if (json.optString("app") == "pc-steuerung") {
                            val name = json.optString("name").trim().ifBlank { "PC" }
                            val wolEnabled = json.optBoolean("wol_enabled")
                            val mac = json.optString("mac").trim()
                                .takeIf { it.isNotBlank() && isValidMac(it) }?.uppercase()
                            results.add(DiscoveredPc(name, host, AGENT_PORT, mac, wolEnabled))
                        }
                    }
                } catch (e: Exception) {
                    // Port offen, aber kein PC-Steuerung-Agent – ignoriert
                }
            } catch (e: Exception) {
                // Port geschlossen oder Host nicht erreichbar – ignoriert
            } finally {
                latch.countDown()
            }
        }
    }
    latch.await()
    executor.shutdown()
    return results.toList()
}

/** Bevorzugt das aktive WLAN (gleiches Prinzip wie Wol.kt.wifiNetwork). */
private fun discoveryWifiNetwork(cm: ConnectivityManager): Network? {
    fun isWifi(network: Network): Boolean =
        cm.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
    return cm.activeNetwork?.takeIf { isWifi(it) } ?: cm.allNetworks.firstOrNull(::isWifi)
}

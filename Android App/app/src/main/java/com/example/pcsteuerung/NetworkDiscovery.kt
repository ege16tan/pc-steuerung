package com.example.pcsteuerung

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.URL
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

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
private const val AGENT_APP_ID = "pc-steuerung"
private const val PAIRING_PATH = "/pairing-info"
private const val CONNECT_TIMEOUT_MS = 700
private const val READ_TIMEOUT_MS = 1200
private const val SCAN_THREADS = 64
private const val MAX_SCAN_HOSTS = 254
private const val OVERALL_TIMEOUT_MS = 12_000L

/** WLAN-Netz, ueber das gescannt wird, mit eigener privater IPv4 + Prefix. */
private data class WifiTarget(val network: Network, val ip: String, val prefixLength: Int)

/**
 * Ermittelt die lokale IPv4-Adresse eines WLANs (bevorzugt das aktive Netz).
 * Beruecksichtigt auch dann WLAN, wenn Mobilfunk gerade das Standardnetz ist.
 * Liefert null, wenn kein WLAN mit privater IPv4 aktiv ist.
 */
fun localIpv4(context: Context): String? {
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return null
    return try {
        discoveryWifiTarget(cm)?.ip
    } catch (_: Exception) {
        null
    }
}

/**
 * Scannt das lokale WLAN-Subnetz nach PC-Steuerung-Agenten (Port 8000, GET /pairing-info).
 * Alle Verbindungen werden an das WLAN-Netz gebunden, damit sie auch bei aktivem
 * Mobilfunk-Standardnetz ueber WLAN laufen. Liefert eine Liste aller gefundenen PCs
 * (blockierend, daher auf Dispatchers.IO rufen).
 */
fun discoverPcs(context: Context): List<DiscoveredPc> {
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return emptyList()
    val target = try {
        discoveryWifiTarget(cm)
    } catch (_: Exception) {
        null
    } ?: return emptyList()
    val hosts = scanHosts(target.ip, target.prefixLength)
    if (hosts.isEmpty()) return emptyList()

    val results = Collections.synchronizedList(mutableListOf<DiscoveredPc>())
    val seen = Collections.synchronizedSet(mutableSetOf<String>())
    val executor = Executors.newFixedThreadPool(minOf(SCAN_THREADS, hosts.size))
    val latch = CountDownLatch(hosts.size)
    for (host in hosts) {
        try {
            executor.execute {
                try {
                    val pc = probeHost(target.network, host, AGENT_PORT)
                    if (pc != null && seen.add("${pc.host}:${pc.port}")) {
                        results.add(pc)
                    }
                } catch (_: Exception) {
                    // Einzelner Host fehlerhaft – restlicher Scan laeuft weiter.
                } finally {
                    latch.countDown()
                }
            }
        } catch (_: Exception) {
            latch.countDown()
        }
    }
    try {
        // Gesamtzeit begrenzen: haengende Hosts blockieren das Ergebnis nicht unbegrenzt.
        latch.await(OVERALL_TIMEOUT_MS, TimeUnit.MILLISECONDS)
    } catch (_: InterruptedException) {
        Thread.currentThread().interrupt()
    } finally {
        executor.shutdownNow()
    }
    return results.sortedWith(compareBy({ it.name.lowercase() }, { it.host }, { it.port }))
}

/**
 * Einzelner Host: direkt HTTP statt vorgeschaltetem Roh-Socket. Der HTTP-Aufruf
 * laeuft ueber das gebundene WLAN-Netz (network.openConnection).
 */
private fun probeHost(network: Network, host: String, port: Int): DiscoveredPc? {
    var conn: HttpURLConnection? = null
    return try {
        val url = URL("http://$host:$port$PAIRING_PATH")
        conn = network.openConnection(url) as? HttpURLConnection ?: return null
        conn.connectTimeout = CONNECT_TIMEOUT_MS
        conn.readTimeout = READ_TIMEOUT_MS
        conn.instanceFollowRedirects = false
        conn.useCaches = false
        conn.requestMethod = "GET"
        conn.setRequestProperty("Accept", "application/json")
        conn.setRequestProperty("Connection", "close")
        if (conn.responseCode != HttpURLConnection.HTTP_OK) return null
        val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        parsePairingInfo(body, host, port)
    } catch (_: Exception) {
        // Port geschlossen, Timeout oder kein Agent – ignoriert.
        null
    } finally {
        try {
            conn?.disconnect()
        } catch (_: Exception) {
        }
    }
}

/**
 * Wertet die Antwort von GET /pairing-info aus (reine Funktion, JVM-testbar).
 *
 * Der Agent liefert "app":"pc-steuerung" nicht auf oberster Ebene, sondern nur
 * im JSON-String "payload". Beides wird akzeptiert; ebenso eine Agent-Antwort
 * ohne "app"-Feld, wenn die uebrigen Felder (ready/host/port/payload) passen.
 */
internal fun parsePairingInfo(body: String, host: String, probedPort: Int): DiscoveredPc? {
    val json = try {
        JSONObject(body)
    } catch (_: Exception) {
        return null
    }
    val payload = json.optText("payload").takeIf { it.isNotEmpty() }?.let {
        try {
            JSONObject(it)
        } catch (_: Exception) {
            null
        }
    }
    val app = json.optText("app").ifEmpty { payload?.optText("app").orEmpty() }
    val looksLikeAgent = app == AGENT_APP_ID ||
        (app.isEmpty() && payload != null) ||
        (app.isEmpty() && json.optBoolean("ready", false) && json.has("port") && json.has("host"))
    if (!looksLikeAgent) return null

    val name = json.optText("name")
        .ifEmpty { payload?.optText("name").orEmpty() }
        .ifEmpty { "PC" }
    val port = json.optInt("port", 0).takeIf { it in 1..65535 }
        ?: payload?.optInt("port", 0)?.takeIf { it in 1..65535 }
        ?: probedPort
    val wolEnabled = when {
        json.has("wol_enabled") -> json.optBoolean("wol_enabled", false)
        payload?.has("wol_enabled") == true -> payload.optBoolean("wol_enabled", false)
        else -> false
    }
    val rawMac = json.optText("mac").ifEmpty { payload?.optText("mac").orEmpty() }
    val mac = rawMac.takeIf { it.isNotBlank() && isValidMac(it) }?.uppercase()
    return DiscoveredPc(name, host, port, mac, wolEnabled)
}

/** Liest ein JSON-Stringfeld; JSON null und fehlende Felder ergeben "". */
private fun JSONObject.optText(name: String): String {
    if (!has(name) || isNull(name)) return ""
    return optString(name, "").trim()
}

/**
 * Berechnet die zu scannenden Hosts aus IPv4 und Prefix-Laenge (reine Funktion).
 * - Nur private Bereiche (10/8, 172.16/12, 192.168/16) werden gescannt.
 * - Prefix <= 24 (z. B. /16): auf das eigene /24 begrenzt (max. 254 Hosts).
 * - Prefix 25..30: exakt das Subnetz ohne Netz- und Broadcast-Adresse.
 * - Prefix 31/32: nur die eigene Adresse.
 */
internal fun scanHosts(ip: String, prefixLength: Int): List<String> {
    val value = parseIpv4(ip) ?: return emptyList()
    if (!isPrivateIpv4(value)) return emptyList()
    if (prefixLength !in 0..32) return scanHosts(ip, 24)
    if (prefixLength >= 31) return listOf(formatIpv4(value))
    val prefix = if (prefixLength <= 24) 24 else prefixLength
    val mask = ((1L shl prefix) - 1L) shl (32 - prefix)
    val network = value and mask
    val broadcast = network or (0xFFFFFFFFL xor mask)
    val hosts = ArrayList<String>()
    var current = network + 1
    while (current <= broadcast - 1 && hosts.size < MAX_SCAN_HOSTS) {
        hosts.add(formatIpv4(current))
        current++
    }
    return hosts
}

private fun parseIpv4(ip: String): Long? {
    val parts = ip.trim().split('.')
    if (parts.size != 4) return null
    var result = 0L
    for (part in parts) {
        if (part.isEmpty() || part.length > 3 || part.any { !it.isDigit() }) return null
        val octet = part.toIntOrNull() ?: return null
        if (octet !in 0..255) return null
        result = (result shl 8) or octet.toLong()
    }
    return result
}

private fun formatIpv4(value: Long): String =
    "${(value shr 24) and 0xFF}.${(value shr 16) and 0xFF}.${(value shr 8) and 0xFF}.${value and 0xFF}"

private fun isPrivateIpv4(value: Long): Boolean {
    val a = (value shr 24) and 0xFF
    val b = (value shr 16) and 0xFF
    return a == 10L || (a == 172L && b in 16..31) || (a == 192L && b == 168L)
}

/**
 * Sucht ein WLAN mit privater IPv4-Adresse. Bevorzugt das aktive Netz, faellt
 * aber auch auf andere WLAN-Netze zurueck (z. B. wenn Mobilfunk Default ist).
 */
private fun discoveryWifiTarget(cm: ConnectivityManager): WifiTarget? {
    val candidates = ArrayList<Network>()
    try {
        cm.activeNetwork?.let { candidates.add(it) }
    } catch (_: Exception) {
    }
    try {
        cm.allNetworks?.let { candidates.addAll(it) }
    } catch (_: Exception) {
    }
    for (network in candidates.distinct()) {
        val caps = try {
            cm.getNetworkCapabilities(network)
        } catch (_: Exception) {
            null
        } ?: continue
        if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) continue
        val linkProps = try {
            cm.getLinkProperties(network)
        } catch (_: Exception) {
            null
        } ?: continue
        val link = linkProps.linkAddresses.firstOrNull { linkAddress ->
            val address = linkAddress.address
            address is Inet4Address && !address.isLoopbackAddress &&
                parseIpv4(address.hostAddress.orEmpty())?.let(::isPrivateIpv4) == true
        } ?: continue
        val host = link.address.hostAddress ?: continue
        return WifiTarget(network, host, link.prefixLength)
    }
    return null
}

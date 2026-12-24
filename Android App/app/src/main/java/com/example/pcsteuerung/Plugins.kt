package com.example.pcsteuerung

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Ein Plugin des PC-Agenten. JavaScript-Plugins laufen direkt im Agenten
 * (siehe `jsplugins.rs` im Projekt), alte EXE-Plugins bleiben ueber `kind`
 * erkennbar.
 */
data class PluginInfo(
    val id: String,
    val name: String,
    val description: String,
    val version: String,
    val kind: String,
    val permissions: List<String>,
    val builtin: Boolean,
    val installed: Boolean,
    val running: Boolean,
    val uptime: Int,
    /** Spiel, fuer das das Plugin gestartet wurde (z. B. game-optimizer). */
    val game: String = "",
    val auto: Boolean = false,
    val status: String,
    val tail: List<String>,
)

/** Eintrag im Plugin-Katalog des Agenten (`GET /plugin-catalog`). */
data class PluginCatalogEntry(
    val id: String,
    val name: String,
    val description: String,
    val version: String,
    val installed: Boolean,
    /** Optionaler Hash des Pakets (neuere Agenten); leer = kein Paket-Cache. */
    val sha256: String = "",
    /** Paketgroesse in Bytes; 0 = unbekannt (aeltere Agenten). */
    val size: Long = 0L,
    val permissions: List<String> = emptyList(),
    /** Im Agenten eingebaut (Seed) statt nur aus dem Feed. */
    val bundled: Boolean = false,
    /** Herkunft laut Agent, z. B. "pc-local"; leer = aelterer Agent. */
    val source: String = "",
    /** Vom Agenten gemeldet: installiertes Plugin ist aelter als das Paket. */
    val updateAvailable: Boolean = false,
    val installedVersion: String = "",
    val available: Boolean = true,
)

private fun JSONArray.toStrings(): List<String> =
    (0 until length()).mapNotNull { index -> opt(index)?.toString() }

private fun JSONObject.toStrings(name: String): List<String> {
    val array = optJSONArray(name) ?: return emptyList()
    return array.toStrings()
}

private fun JSONObject.string(name: String, fallback: String = ""): String {
    val value = optString(name, fallback)
    return if (value.isNullOrBlank()) fallback else value
}

/** Antwort von `GET /plugins` auswerten. */
fun parsePlugins(body: String): List<PluginInfo> {
    return runCatching { readPlugins(body) }.getOrDefault(emptyList())
}

private fun readPlugins(body: String): List<PluginInfo> {
    val array = JSONObject(body).getJSONArray("plugins")
    return (0 until array.length()).map { index ->
        val item = array.getJSONObject(index)
        PluginInfo(
            id = item.string("id"),
            name = item.string("name", item.string("id")),
            description = item.string("description"),
            version = item.string("version", "1"),
            kind = item.string("kind", if (item.has("pid")) "exe" else "javascript"),
            permissions = item.toStrings("permissions"),
            builtin = item.optBoolean("builtin", false),
            installed = item.optBoolean("available", false),
            running = item.optBoolean("running", false),
            uptime = item.optInt("uptime", 0),
            game = item.string("game"),
            auto = item.optBoolean("auto", false),
            status = item.string("status"),
            tail = item.toStrings("tail"),
        )
    }.filter { it.id.isNotBlank() }
}

/** Antwort von `GET /plugin-catalog` auswerten. */
fun parsePluginCatalog(body: String): List<PluginCatalogEntry> {
    return runCatching { readCatalog(body) }.getOrDefault(emptyList())
}

private fun readCatalog(body: String): List<PluginCatalogEntry> {
    val array = JSONObject(body).getJSONArray("plugins")
    return (0 until array.length()).map { index ->
        val item = array.getJSONObject(index)
        PluginCatalogEntry(
            id = item.string("id"),
            name = item.string("name", item.string("id")),
            description = item.string("description"),
            version = item.string("version", "1"),
            installed = item.optBoolean("installed", false),
            sha256 = item.optString("sha256", "").trim(),
            size = item.optLong("size", 0L),
            permissions = item.toStrings("permissions"),
            bundled = item.optBoolean("bundled", false),
            // JSON null wird sonst als Text "null" gelesen.
            source = if (item.isNull("source")) "" else item.optString("source", "").trim(),
            updateAvailable = item.optBoolean("update_available", false),
            installedVersion = if (item.isNull("installed_version")) "" else item.optString("installed_version", "").trim(),
            available = item.optBoolean("available", true),
        )
    }.filter { it.id.isNotBlank() }
}

/** Markt+-Zustand eines PC-Plugins: verfuegbar, installiert oder Update noetig. */
enum class PluginMarketState { AVAILABLE, INSTALLED, UPDATE }

internal data class MarketItem(
    val id: String,
    val plugin: PluginInfo?,
    val entry: PluginCatalogEntry?,
) {
    val name = plugin?.name ?: requireNotNull(entry).name
    val state = entry?.let { pluginMarketState(it, plugin?.version ?: it.installedVersion) }
        ?: PluginMarketState.INSTALLED
}

internal fun marketItems(plugins: List<PluginInfo>, catalog: List<PluginCatalogEntry>): List<MarketItem> {
    val installed = plugins.filter { it.installed }.associateBy { it.id }
    val packages = catalog.filter { it.available }.associateBy { it.id }
    return (packages.keys + installed.keys).map { id ->
        MarketItem(id, installed[id], packages[id])
    }
}

/**
 * Punktierte Versionen Zahl fuer Zahl vergleichen ("2.10" > "2.9", "1.2" == "1.2.0").
 * Liefert negativ, 0 oder positiv wie [compareTo].
 */
fun comparePluginVersions(left: String, right: String): Int {
    fun parts(version: String): List<Long> = version.trim()
        .removePrefix("v").removePrefix("V")
        .split('.')
        .map { part -> part.takeWhile { it.isDigit() }.toLongOrNull() ?: 0L }
    val a = parts(left)
    val b = parts(right)
    for (index in 0 until maxOf(a.size, b.size)) {
        val cmp = a.getOrElse(index) { 0L }.compareTo(b.getOrElse(index) { 0L })
        if (cmp != 0) return cmp
    }
    return 0
}

fun pluginMarketState(entry: PluginCatalogEntry, installedVersion: String?): PluginMarketState {
    val hasInstalled = entry.installed || !installedVersion.isNullOrBlank()
    if (!hasInstalled) return PluginMarketState.AVAILABLE
    val newer = entry.updateAvailable || (!installedVersion.isNullOrBlank() &&
        comparePluginVersions(entry.version, installedVersion) > 0)
    return if (newer) PluginMarketState.UPDATE else PluginMarketState.INSTALLED
}

/** Paketgroesse lesbar: Bytes, KB oder MB mit deutschem Komma. */
fun pluginSizeText(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024L * 1024 -> String.format(Locale.GERMANY, "%.1f KB", bytes / 1024.0)
    else -> String.format(Locale.GERMANY, "%.1f MB", bytes / (1024.0 * 1024.0))
}

/** Alles, was der Markt+ fuer Plugins braucht, in einer Antwort. */
data class PluginSnapshot(
    val plugins: List<PluginInfo>,
    val catalog: List<PluginCatalogEntry>,
)

/** Unvollständige Antworten dürfen den letzten gültigen Stand nicht ersetzen. */
internal fun parsePluginSnapshot(list: String, catalog: String): PluginSnapshot? =
    runCatching { PluginSnapshot(readPlugins(list), readCatalog(catalog)) }.getOrNull()

/** Art des Plugins als Kurzzeichen fuer die Oberflaeche ("JS" oder "EXE"). */
fun pluginKindLabel(plugin: PluginInfo): String =
    if (plugin.kind.equals("javascript", ignoreCase = true)) "JS" else "EXE"

// DELETE entfernt nur JS-Pakete. Eingebaute Pakete legt der Agent beim Start wieder an.
internal val PluginInfo.removable: Boolean
    get() = installed && !builtin && kind.equals("javascript", ignoreCase = true)

/**
 * Ausgabe eines Plugins (`GET /plugins/{id}/output?lines=n`) aufbereiten.
 *
 * Der Agent antwortet mit reinem Text (eine Zeile je Eintrag, am Ende ein
 * Zeilenumbruch). HTTP-Fehler kommen als "HTTP 404: ..." an und bleiben
 * sichtbar; ueberzaehlige Leerzeilen am Ende fallen weg.
 */
fun parsePluginOutput(body: String): String = body.trimEnd()

/** Ein strukturiertes Ereignis eines Plugins (`GET /plugins/{id}/events`). */
data class PluginEvent(
    val name: String,
    val payload: String,
    val epoch_ms: Double,
)

/** Ereignisse eines Plugins auswerten. */
fun parsePluginEvents(body: String): List<PluginEvent> {
    if (body.startsWith("HTTP ")) return emptyList()
    return runCatching {
        val array = JSONObject(body).optJSONArray("events") ?: JSONArray()
        (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            PluginEvent(
                name = item.optString("name", ""),
                payload = item.optString("payload", ""),
                epoch_ms = item.optDouble("epoch_ms", 0.0),
            )
        }
    }.getOrDefault(emptyList())
}

/** Freie Daten eines Plugins (`GET /plugins/{id}/data`). */
data class PluginData(val values: Map<String, String>)

/** Daten eines Plugins auswerten. */
fun parsePluginData(body: String): PluginData {
    if (body.startsWith("HTTP ")) return PluginData(emptyMap())
    return runCatching {
        val obj = JSONObject(body)
        val keys = obj.keys()
        val out = LinkedHashMap<String, String>()
        while (keys.hasNext()) {
            val key = keys.next()
            out[key] = obj.get(key).toString()
        }
        PluginData(out)
    }.getOrDefault(PluginData(emptyMap()))
}

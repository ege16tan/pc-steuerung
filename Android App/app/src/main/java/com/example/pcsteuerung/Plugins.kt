package com.example.pcsteuerung

import org.json.JSONArray
import org.json.JSONObject

/**
 * Eine PC-App des PC-Agenten. JavaScript-Plugins laufen direkt im Agenten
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
    /** Spiel, fuer das die App gestartet wurde (z. B. game-optimizer). */
    val game: String = "",
    val auto: Boolean = false,
    /** Auto-Start beim Start des PC-Dienstes (`auto_start`, neuere Agenten). */
    val autoStart: Boolean = false,
    /** Ob Auto-Start fuer diese App erlaubt ist (`auto_start_allowed`). */
    val autoStartAllowed: Boolean = false,
    val status: String,
    val tail: List<String>,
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
            autoStart = item.optBoolean("auto_start", false),
            autoStartAllowed = item.optBoolean("auto_start_allowed", false),
            status = item.string("status"),
            tail = item.toStrings("tail"),
        )
    }.filter { it.id.isNotBlank() }
}

/** Art der PC-App als Kurzzeichen fuer die Oberflaeche ("JS" oder "EXE"). */
fun pluginKindLabel(plugin: PluginInfo): String =
    if (plugin.kind.equals("javascript", ignoreCase = true)) "JS" else "EXE"

/**
 * Ausgabe einer PC-App (`GET /plugins/{id}/output?lines=n`) aufbereiten.
 *
 * Der Agent antwortet mit reinem Text (eine Zeile je Eintrag, am Ende ein
 * Zeilenumbruch). HTTP-Fehler kommen als "HTTP 404: ..." an und bleiben
 * sichtbar; ueberzaehlige Leerzeilen am Ende fallen weg.
 */
fun parsePluginOutput(body: String): String = body.trimEnd()

/** Ein strukturiertes Ereignis einer PC-App (`GET /plugins/{id}/events`). */
data class PluginEvent(
    val name: String,
    val payload: String,
    val epoch_ms: Double,
)

/** Ereignisse einer PC-App auswerten. */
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

/** Freie Daten einer PC-App (`GET /plugins/{id}/data`). */
data class PluginData(val values: Map<String, String>)

/** Daten einer PC-App auswerten. */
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

package com.example.pcsteuerung

import org.json.JSONObject

/**
 * Kleiner Client-Teil fuer den Mini-Agenten (`pc-mini-agent.exe`, Standard-Port
 * 8001). Der Mini-Agent laeuft dauerhaft auf dem PC und startet/stoppt den
 * grossen Service (`pc-agent.exe`). Die App spricht ihn nur an, solange sie
 * sichtbar ist (`Lifecycle.State.STARTED`) - keine Hintergrundverbindung.
 *
 * Reine Funktionen ohne Android-Abhaengigkeiten (JVM-testbar).
 */

/** Antwort von `GET /mini/ping`. */
data class MiniStatus(
    val reachable: Boolean = false,
    val mainRunning: Boolean = false,
    val mainPort: Int = 8000,
    val version: String = "",
)

/** Basis-URL des Mini-Agenten oder null, wenn im Profil keiner eingetragen ist. */
fun miniBase(profile: Profile): String? {
    val port = profile.miniPort.trim()
    if (port.isEmpty() || !isValidPort(port)) return null
    if (profile.host.isBlank()) return null
    return "http://${profile.host}:$port"
}

/** Leer ist erlaubt (= Mini-Agent aus); sonst ein gueltiger TCP-Port. */
fun isValidMiniPort(port: String): Boolean = port.isBlank() || isValidPort(port)

/** Liest `GET /mini/ping`; null = keine brauchbare Antwort. */
fun parseMiniPing(body: String): MiniStatus? {
    if (body.startsWith("HTTP ")) return null
    val json = runCatching { JSONObject(body) }.getOrNull() ?: return null
    if (json.optString("app") != "pc-steuerung-mini") return null
    return MiniStatus(
        reachable = true,
        mainRunning = json.optBoolean("main_running", false),
        mainPort = json.optInt("main_port", 8000),
        version = json.optString("version", ""),
    )
}

/** Erfolgreiche Antwort von `POST /mini/start-main` bzw. `/mini/stop-main`? */
fun parseMiniOk(body: String): Boolean {
    if (body.startsWith("HTTP ")) return false
    val json = runCatching { JSONObject(body) }.getOrNull() ?: return false
    return json.optBoolean("ok", false)
}

/** Verstaendliche Fehlermeldung zu einer Mini-Agent-Antwort (null = ok). */
fun miniErrorMessage(body: String): String? = when {
    body.startsWith("HTTP 403") -> "Zugriff verweigert – Admin-Zugangsdaten im Profil anlegen"
    body.startsWith("HTTP ") -> body
    else -> null
}

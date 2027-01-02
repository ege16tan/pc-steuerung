package com.example.pcsteuerung

import org.json.JSONObject

data class PcSetupQr(
    val name: String,
    val host: String,
    val port: Int,
    val mac: String? = null,
    val user: String? = null,
    val password: String? = null,
)

private const val QR_USER_MAX_LENGTH = 128
private const val QR_PASSWORD_MAX_LENGTH = 256

/**
 * Liest die Verbindungsdaten eines PC-Steuerung-QR-Codes ein.
 * Version 1 (Setup-QR) enthaelt nur PC-Daten, Version 2 (Login-QR) zusaetzlich
 * optional Benutzername und Passwort. Ungueltige oder zu lange Zugangsdaten
 * werden ignoriert, die Verbindungsdaten bleiben nutzbar.
 */
fun parsePcSetupQr(raw: String): PcSetupQr? {
    val json = runCatching { JSONObject(raw) }.getOrNull() ?: return null
    if (json.optString("app") != "pc-steuerung") return null
    val version = json.optInt("version", -1)
    if (version != 1 && version != 2) return null

    val host = json.optString("host").trim()
    val octets = host.split('.')
    if (octets.size != 4 || octets.any { part ->
            part.isEmpty() || part.length > 3 || part.toIntOrNull()?.let { it in 0..255 } != true
        }
    ) return null

    val port = json.optInt("port", -1)
    if (port !in 1..65535) return null
    val name = json.optString("name").trim().ifBlank { "PC" }
    val mac = json.optString("mac").trim()
        .takeIf { it.isNotBlank() && isValidMac(it) }
        ?.uppercase()
    val user = if (version == 2) qrCredential(json, "user", QR_USER_MAX_LENGTH) else null
    val password = if (version == 2) qrCredential(json, "password", QR_PASSWORD_MAX_LENGTH) else null
    return PcSetupQr(name = name, host = host, port = port, mac = mac, user = user, password = password)
}

/** Liefert einen getrimmten, nicht-leeren Zugangsdatenwert oder null bei ungueltigem Inhalt. */
private fun qrCredential(json: JSONObject, key: String, maxLength: Int): String? {
    val value = (json.opt(key) as? String)?.trim() ?: return null
    if (value.isEmpty() || value.length > maxLength) return null
    if (value.any { Character.isISOControl(it) || it == '\uFFFD' }) return null
    return value
}

/** Liest die im PC-Setup hinterlegte WoL-MAC aus der Antwort von /pairing-info. */
fun parsePairingMac(raw: String): String? {
    val json = runCatching { JSONObject(raw) }.getOrNull() ?: return null
    if (!json.optBoolean("wol_enabled")) return null
    val mac = json.optString("mac").trim()
    return mac.takeIf { it.isNotBlank() && isValidMac(it) }?.uppercase()
}

/**
 * Reine Hilfsfunktionen ohne Android-Abhaengigkeiten. Dadurch lassen sie
 * sich mit einfachen JVM-Unit-Tests pruefen.
 */

fun isValidMac(mac: String): Boolean =
    mac.isBlank() || Regex("^([0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2}$").matches(mac.trim())

/** Gueltiger TCP-Port fuer die Agent-URL (1..65535). */
fun isValidPort(port: String): Boolean {
    val value = port.trim().toIntOrNull() ?: return false
    return value in 1..65535
}

fun fmtDuration(seconds: Int): String {
    val s = seconds.coerceAtLeast(0)
    return when {
        s < 60 -> "$s s"
        s < 3600 -> "${s / 60} min"
        else -> "${s / 3600} h ${(s % 3600) / 60} min"
    }
}

/** Liefert den String-Resource-Namen fuer einen Energieplan. */
fun planLabelRes(plan: String): Int = when (plan) {
    "high" -> R.string.plan_high
    "balanced" -> R.string.plan_balanced
    "saver" -> R.string.plan_saver
    "anderer" -> R.string.plan_other
    "unbekannt", "?" -> R.string.plan_unknown
    else -> -1
}

/** Liefert den deutschen Namen fuer einen Energieplan (für Logging/Tests). */
fun planLabel(plan: String): String = when (plan) {
    "high" -> "Höchstleistung"
    "balanced" -> "Ausbalanciert"
    "saver" -> "Energiesparen"
    "anderer" -> "Anderer Plan"
    "unbekannt", "?" -> "Unbekannt"
    else -> plan
}

/**
 * Anzeigename eines Energieplans: eingebaute Plaene fest, eigene Plaene mit
 * dem Namen vom Agenten (sonst die GUID).
 */
fun planDisplayName(plan: String, planName: String?): String {
    if (planLabelRes(plan) != -1) return planLabel(plan)
    return planName?.trim()?.takeIf { it.isNotEmpty() } ?: planLabel(plan)
}

/** Liest `GET /power-plans`; `null` bei Fehler oder unlesbarer Antwort. */
fun parsePowerPlans(body: String): List<PowerPlan>? {
    if (body.isBlank() || body.startsWith("HTTP ")) return null
    return try {
        val root = JSONObject(body)
        val array = root.optJSONArray("plans") ?: return null
        val plans = ArrayList<PowerPlan>(array.length())
        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index) ?: continue
            val guid = item.optString("guid", "").trim().lowercase()
            val name = item.optString("name", "").trim()
            if (guid.isEmpty()) continue
            plans.add(
                PowerPlan(
                    guid = guid,
                    name = name,
                    key = item.optString("key", "").trim(),
                    active = item.optBoolean("active", false),
                    custom = item.optBoolean("custom", false),
                )
            )
        }
        plans
    } catch (e: Exception) {
        null
    }
}

/**
 * Baut das 102-Byte Magic Packet (6 x 0xFF + 16 x MAC-Adresse).
 * Liefert null bei ungueltiger MAC-Adresse.
 */
fun buildMagicPacket(mac: String): ByteArray? {
    val macBytes = try {
        mac.trim().lowercase()
            .replace("-", ":")
            .split(":")
            .map { it.toInt(16).toByte() }
            .toByteArray()
    } catch (e: Exception) {
        return null
    }
    if (macBytes.size != 6) return null

    val packet = ByteArray(6 + 16 * 6)
    for (i in 0 until 6) packet[i] = 0xFF.toByte()
    for (i in 0 until 16) System.arraycopy(macBytes, 0, packet, 6 + i * 6, 6)
    return packet
}

/**
 * Wertet die Antwort der Status-Abfrage aus:
 * - HTTP-Fehler (401/403/...) -> ERROR mit passendem Hinweis
 * - sonst JSON mit power_plan / pending_shutdown -> ONLINE
 * - unlesbar -> ERROR
 */
fun parseStatus(body: String): AgentState = when {
    body.startsWith("HTTP 401") -> AgentState("Login fehlt oder falsch", PcStatus.ERROR, "?", 0)
    body.startsWith("HTTP 403") -> AgentState("Zugriff verweigert", PcStatus.ERROR, "?", 0)
    body.startsWith("HTTP 429") -> AgentState("Zu viele Anmeldeversuche. Bitte 60 Sekunden warten und Zugangsdaten prüfen.", PcStatus.ERROR, "?", 0)
    body.startsWith("HTTP ") -> AgentState(body, PcStatus.ERROR, "?", 0)
    else -> try {
        val json = JSONObject(body)
        val plan = json.optString("power_plan", "?")
        val planName = json.optString("power_plan_name", "").trim()
        val pending = json.optInt("pending_shutdown", 0)
        val bind = json.optString("bind_address", "").ifBlank { null }
        // Web-UI-Zustand nur lesen, wenn der Agent das Feld liefert (alte Agenten nicht).
        val webUi = if (json.has("webui_enabled")) json.optBoolean("webui_enabled", true) else null
        AgentState(
            "Online · ${planDisplayName(plan, planName)}",
            PcStatus.ONLINE,
            plan,
            pending,
            bindAddress = bind,
            webUiEnabled = webUi,
            planName = planName,
        )
    } catch (e: Exception) {
        AgentState("Antwort unlesbar", PcStatus.ERROR, "?", 0)
    }
}

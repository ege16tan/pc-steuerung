package com.example.pcsteuerung

import java.util.Base64

/**
 * Ein PC-Profil: alle Verbindungs- und Zugangsdaten fuer einen Rechner.
 * Die App kann mehrere Profile verwalten und zwischen ihnen umschalten.
 */
data class Profile(
    val id: String,
    val name: String = "PC",
    val host: String = "",
    val port: String = "47821",
    val user: String = "",
    val pass: String = "",
    val mac: String = "",
    val broadcast: String = "255.255.255.255",
    val defaultDelay: Int = 60,
    // Auto-Login nach Wake-on-LAN (ADR-002): Windows-Benutzer und die
    // ausdrueckliche Freigabe, das Kennwort im Klartext ueber das LAN zu
    // schicken. Das Kennwort selbst steht NICHT im Profil, sondern nur
    // verschluesselt in AutoLogonStore (oder gar nicht).
    val autoLogonUser: String = "",
    val autoLogonAllowInsecure: Boolean = false,
    // Port des Mini-Agenten (`pc-mini-agent.exe`, Standard 8001). Leer = aus;
    // der Mini-Agent startet/stoppt den Service, wenn die App sichtbar ist.
    val miniPort: String = "8001",
) {
    val base: String get() = "http://$host:$port"
    val isComplete: Boolean get() = host.isNotBlank() && isValidPort(port)

    /** Basic Auth, wenn Benutzername/Passwort gesetzt sind. */
    fun authHeader(): AuthHeader? =
        if (user.isNotBlank() && pass.isNotBlank()) {
            val raw = "$user:$pass".toByteArray(Charsets.UTF_8)
            AuthHeader("Authorization", "Basic " + Base64.getEncoder().encodeToString(raw))
        } else {
            null
        }
}

data class AuthHeader(val name: String, val value: String)

enum class PcStatus { ONLINE, ERROR, OFFLINE, UNKNOWN }

data class AgentState(
    val text: String = "Verbinde ...",
    val status: PcStatus = PcStatus.UNKNOWN,
    val plan: String = "?",
    val pending: Int = 0,
    val bindAddress: String? = null,
    // Web-UI-Zustand aus `GET /status` (`webui_enabled`). Getrennt vom Service:
    // Start/Stop des Service aendert diesen Wert nicht.
    val webUiEnabled: Boolean? = null,
    // Anzeigename des aktiven Plans aus `GET /status` (`power_plan_name`),
    // vor allem fuer eigene Energieplaene (deren `plan` ist eine GUID).
    val planName: String = "",
)

/** Ein Windows-Energieplan aus `GET /power-plans`; `key` ist bei eingebauten Plaenen gesetzt. */
data class PowerPlan(
    val guid: String = "",
    val name: String = "",
    val key: String = "",
    val active: Boolean = false,
    val custom: Boolean = false,
)

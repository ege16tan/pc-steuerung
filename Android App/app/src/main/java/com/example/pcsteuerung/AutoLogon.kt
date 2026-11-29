package com.example.pcsteuerung

import android.content.Context
import org.json.JSONObject

/**
 * Auto-Login nach Wake-on-LAN (ADR-002, `GET/POST /auto-logon`).
 *
 * Ablauf: am laufenden PC "vormerken" -> herunterfahren -> wecken. Windows
 * meldet sich beim naechsten Hochfahren genau einmal selbst an und zaehlt
 * `AutoLogonCount` dabei herunter; danach gilt wieder der Sperrbildschirm.
 *
 * Umgekehrt geht es nicht: nach einem kalten WoL-Start laeuft der Agent erst,
 * wenn Windows bereits angemeldet ist. Das Vormerken muss deshalb VOR dem
 * Ausschalten passieren - die Seite macht das mit zwei getrennten Knoepfen
 * deutlich ("Fuer naechsten Start vormerken" und "Jetzt wecken").
 *
 * Das Windows-Kennwort ist noetig, weil `HKLM\Winlogon` es im Klartext
 * erwartet. Es wird nur beim Vormerken verschluesselt entschluesselt und
 * verlässt das Geraet ausschliesslich in diesem einen POST.
 */

/** Kopfzeile, ohne die der Agent ARM/DISARM mit 403 ablehnt. */
const val AUTOLOGON_ALLOW_HEADER = "X-Allow-Insecure-Autologon"

/** Status aus `GET /auto-logon`; das Kennwort kommt darin nie vor. */
data class AutoLogonStatus(
    val enabled: Boolean = false,
    val user: String = "",
    val count: Int? = null,
    /** Steht der elevated Import-Task bereit? null = aelterer Agent ohne Feld. */
    val taskReady: Boolean? = null,
)

/** Antwort von `GET`/`POST /auto-logon`; null, wenn die Route fehlt. */
fun parseAutoLogon(raw: String): AutoLogonStatus? {
    val text = raw.trim()
    if (text.isEmpty() || text.startsWith("HTTP ")) return null
    return runCatching {
        val json = JSONObject(text)
        AutoLogonStatus(
            enabled = json.optBoolean("enabled", false),
            user = json.optString("user").trim(),
            count = if (json.isNull("auto_logon_count")) null
            else json.optInt("auto_logon_count", -1).takeIf { it >= 0 },
            taskReady = if (json.has("task_ready")) json.optBoolean("task_ready", false)
            else null,
        )
    }.getOrNull()
}

/** Body fuer `POST /auto-logon`; DISARM schickt bewusst leere Felder. */
fun autoLogonBody(enabled: Boolean, user: String, password: String): String =
    JSONObject()
        .put("enabled", enabled)
        .put("user", if (enabled) user.trim() else "")
        .put("password", if (enabled) password else "")
        .toString()

/**
 * Kennwort-Speicher fuer den Auto-Login, getrennt von den Profilen:
 * verschluesselt mit dem Android-Keystore (AES-256-GCM), ein Eintrag je
 * Profil. Ohne "merken" steht hier nichts, und "vergessen" loescht den
 * Eintrag wieder. Klartext liegt nie auf dem Geraet.
 */
object AutoLogonStore {
    private const val PREFS = "autologon"
    private const val PREFIX = "pass_"

    fun remember(
        context: Context,
        profileId: String,
        password: String,
        codec: SecretCodec = KeystoreCodec,
    ) {
        prefs(context).edit().putString(PREFIX + profileId, codec.encrypt(password)).apply()
    }

    fun forget(context: Context, profileId: String) {
        prefs(context).edit().remove(PREFIX + profileId).apply()
    }

    fun remembered(context: Context, profileId: String): Boolean =
        prefs(context).contains(PREFIX + profileId)

    fun password(
        context: Context,
        profileId: String,
        codec: SecretCodec = KeystoreCodec,
    ): String? {
        val packed = prefs(context).getString(PREFIX + profileId, null) ?: return null
        return codec.decrypt(packed)?.takeIf { it.isNotBlank() }
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

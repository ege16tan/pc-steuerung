package com.example.pcsteuerung

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ADR-002: Parser und Body fuer `GET/POST /auto-logon` sowie die Profilfelder,
 * die den Windows-Benutzer und die Klartext-Freigabe tragen. Reine JVM-Tests
 * ohne Android-Rahmen; der Keystore-Speicher bleibt aussen vor (er braucht ein
 * Geraet, wie bei [ProfileStore]).
 */
class AutoLogonTest {

    @Test
    fun liest_vorgemerkten_status() {
        val status = parseAutoLogon(
            """{"ok":true,"enabled":true,"user":"egeta","auto_logon_count":1}""",
        )
        assertEquals(true, status?.enabled)
        assertEquals("egeta", status?.user)
        assertEquals(1, status?.count)
    }

    @Test
    fun liest_task_bereitschaft() {
        // Neu: der Agent meldet, ob der elevated Import-Task existiert.
        val ready = parseAutoLogon(
            """{"enabled":false,"user":"","auto_logon_count":null,"task_ready":true}""",
        )
        assertEquals(true, ready?.taskReady)
        val missing = parseAutoLogon(
            """{"enabled":false,"user":"","auto_logon_count":null,"task_ready":false}""",
        )
        assertEquals(false, missing?.taskReady)
        // Aelterer Agent ohne Feld: kein falscher Alarm.
        assertNull(parseAutoLogon("""{"enabled":false,"user":""}""")?.taskReady)
    }

    @Test
    fun zaehler_null_bedeutet_verbraucht() {
        val status = parseAutoLogon("""{"enabled":false,"user":"","auto_logon_count":0}""")
        assertEquals(false, status?.enabled)
        assertEquals(0, status?.count)
    }

    @Test
    fun fehlender_zaehler_wird_null() {
        assertNull(parseAutoLogon("""{"enabled":true,"user":"egeta"}""")?.count)
        assertNull(parseAutoLogon("""{"enabled":true,"auto_logon_count":null}""")?.count)
    }

    @Test
    fun alte_agenten_liefern_null() {
        // Route fehlt (404) oder keine Verbindung: die Seite zeigt dann
        // "Status unbekannt" statt einer falschen Vormerkung.
        assertNull(parseAutoLogon(""))
        assertNull(parseAutoLogon("HTTP 404 Not Found"))
        assertNull(parseAutoLogon("<html>kein json</html>"))
    }

    @Test
    fun body_trimmt_benutzer_und_setzt_kennwort() {
        val body = JSONObject(autoLogonBody(true, "  egeta  ", "geheim"))
        assertTrue(body.getBoolean("enabled"))
        assertEquals("egeta", body.getString("user"))
        assertEquals("geheim", body.getString("password"))
    }

    @Test
    fun aufheben_schickt_leere_felder() {
        val body = JSONObject(autoLogonBody(false, "egeta", "geheim"))
        assertFalse(body.getBoolean("enabled"))
        assertEquals("", body.getString("user"))
        assertEquals("", body.getString("password"))
    }

    @Test
    fun kopfzeile_hat_den_erwarteten_namen() {
        // Der Agent vergleicht kleingeschrieben; HTTP-Kopfzeilen sind ohnehin
        // case-insensitiv. Ein Tippfehler hier waere ein 403.
        assertEquals("X-Allow-Insecure-Autologon", AUTOLOGON_ALLOW_HEADER)
        assertEquals("x-allow-insecure-autologon", AUTOLOGON_ALLOW_HEADER.lowercase())
    }

    @Test
    fun profil_hat_autologon_standardwerte() {
        val profile = Profile(id = "p1")
        assertEquals("", profile.autoLogonUser)
        assertFalse(profile.autoLogonAllowInsecure)
        // copy() behaelt die Felder: so wandern sie durch saveProfile().
        val armed = profile.copy(autoLogonUser = "egeta", autoLogonAllowInsecure = true)
        assertEquals("egeta", armed.autoLogonUser)
        assertTrue(armed.autoLogonAllowInsecure)
    }
}

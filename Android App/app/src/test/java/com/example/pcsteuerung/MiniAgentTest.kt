package com.example.pcsteuerung

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Mini-Agent-Anbindung: Ping-Antwort lesen, Basis-URL bauen und die
 * Web-UI-/Status-Felder. Reine JVM-Tests ohne Android-Rahmen.
 */
class MiniAgentTest {

    @Test
    fun ping_liestZustandUndVersion() {
        val ping = parseMiniPing(
            """{"app":"pc-steuerung-mini","version":"0.17.0","main_running":true,"main_port":8000,"last_stop_seconds":null,"last_stop_remote":false}"""
        )
        assertEquals(true, ping?.reachable)
        assertEquals(true, ping?.mainRunning)
        assertEquals(8000, ping?.mainPort)
        assertEquals("0.17.0", ping?.version)
    }

    @Test
    fun ping_erkenntAusgeschaltetenService() {
        val ping = parseMiniPing(
            """{"app":"pc-steuerung-mini","version":"0.17.0","main_running":false,"main_port":8000}"""
        )
        assertEquals(true, ping?.reachable)
        assertEquals(false, ping?.mainRunning)
    }

    @Test
    fun ping_lehntFremdeOderKaputteAntwortenAb() {
        assertNull(parseMiniPing("HTTP 403: {\"detail\":\"nicht erlaubt\"}"))
        assertNull(parseMiniPing("kein json"))
        assertNull(parseMiniPing("""{"app":"pc-steuerung","main_running":true}"""))
    }

    @Test
    fun startUndStopAntwortWerdenGelesen() {
        assertTrue(parseMiniOk("""{"ok":true,"started":true,"already_running":false}"""))
        assertTrue(parseMiniOk("""{"ok":true,"stopped":true}"""))
        assertFalse(parseMiniOk("""{"ok":false}"""))
        assertFalse(parseMiniOk("HTTP 500: {\"detail\":\"kaputt\"}"))
        assertFalse(parseMiniOk("Nicht erreichbar: timeout"))
    }

    @Test
    fun fehlermeldungErkenntFehlendeRechte() {
        assertTrue(miniErrorMessage("HTTP 403: {\"detail\":\"nicht erlaubt\"}")!!.contains("Zugriff verweigert"))
        assertEquals("HTTP 500: kaputt", miniErrorMessage("HTTP 500: kaputt"))
        assertNull(miniErrorMessage("""{"ok":true}"""))
    }

    @Test
    fun basisUrlKommtAusHostUndMiniPort() {
        val profile = Profile(id = "p1", host = "192.168.1.50", miniPort = "8001")
        assertEquals("http://192.168.1.50:8001", miniBase(profile))
        // Eigener Port (PC_AGENT_MINI_PORT) wird uebernommen.
        assertEquals("http://192.168.1.50:9001", miniBase(profile.copy(miniPort = " 9001 ")))
        // Leer oder ungueltig = Mini-Agent aus.
        assertNull(miniBase(profile.copy(miniPort = "")))
        assertNull(miniBase(profile.copy(miniPort = "99999")))
        assertNull(miniBase(profile.copy(host = "")))
        assertTrue(isValidMiniPort(""))
        assertTrue(isValidMiniPort("8001"))
        assertFalse(isValidMiniPort("0"))
        assertFalse(isValidMiniPort("abc"))
    }

    @Test
    fun statusLiefertWebUiZustandGetrenntVomService() {
        val on = parseStatus("""{"power_plan":"balanced","pending_shutdown":0,"simulate":false,"webui_enabled":true}""")
        assertEquals(true, on.webUiEnabled)
        val off = parseStatus("""{"power_plan":"balanced","pending_shutdown":0,"simulate":false,"webui_enabled":false}""")
        assertEquals(false, off.webUiEnabled)
        // Alter Agent ohne Feld: unbekannt statt geraten.
        val old = parseStatus("""{"power_plan":"balanced","pending_shutdown":0,"simulate":false}""")
        assertNull(old.webUiEnabled)
    }
}

package com.example.pcsteuerung

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pruefungen fuer die Programm-Liste (`GET /installed-apps`) und den Start. */
class ProgramsTest {

    @Test
    fun liste_wird_aus_json_gelesen() {
        val body = """
            {"scanned_at":"2026-01-01 10:00:00","count":2,"apps":[
              {"id":"app-1","name":"Firefox","version":"128.0","publisher":"Mozilla",
               "install_location":"C:\\Program Files\\Firefox","exe":"C:\\Program Files\\Firefox\\firefox.exe","launchable":true},
              {"id":"app-2","name":"Nur Doku","version":"","publisher":"","install_location":"",
               "exe":"","launchable":false}
            ]}
        """.trimIndent()
        val apps = parseInstalledApps(body)
        assertEquals(2, apps.size)
        assertEquals("Firefox", apps[0].name)
        assertEquals("Mozilla", apps[0].publisher)
        assertTrue(apps[0].canStart)
        assertFalse(apps[1].canStart)
    }

    @Test
    fun kaputtes_json_und_http_fehler_ergeben_leere_liste() {
        assertTrue(parseInstalledApps("HTTP 404: {\"detail\":\"Not Found\"}").isEmpty())
        assertTrue(parseInstalledApps("kein json").isEmpty())
        assertTrue(parseInstalledApps("{\"apps\":[]}").isEmpty())
    }

    @Test
    fun eintraege_ohne_kennung_oder_name_werden_verworfen() {
        val body = """{"apps":[{"id":"","name":"Ohne ID"},{"id":"app-2","name":""},{"id":"app-3","name":"Gut"}]}"""
        assertEquals(listOf("Gut"), parseInstalledApps(body).map { it.name })
    }

    @Test
    fun suche_filtert_nach_name_und_herausgeber() {
        val apps = listOf(
            PcProgram(id = "1", name = "Firefox", publisher = "Mozilla", launchable = true),
            PcProgram(id = "2", name = "Steam", publisher = "Valve", launchable = true),
        )
        assertEquals(listOf("Firefox"), filterPrograms(apps, "fire").map { it.name })
        assertEquals(listOf("Steam"), filterPrograms(apps, "valve").map { it.name })
        assertEquals(2, filterPrograms(apps, "  ").size)
        assertTrue(filterPrograms(apps, "nichts").isEmpty())
    }

    @Test
    fun zweitzeile_nennt_herausgeber_version_oder_exe() {
        assertEquals("Mozilla · 128.0", programSubtitle(PcProgram(publisher = "Mozilla", version = "128.0")))
        assertEquals("firefox.exe", programSubtitle(PcProgram(exe = "C:\\Program Files\\Firefox\\firefox.exe")))
        assertEquals("", programSubtitle(PcProgram()))
    }

    @Test
    fun start_antwort_wird_gedeutet() {
        assertEquals(
            LaunchOutcome.Started("Firefox"),
            parseLaunchOutcome("{\"ok\":true,\"name\":\"Firefox\",\"exe\":\"C:\\\\x.exe\"}", "Ersatz"),
        )
        assertEquals(
            LaunchOutcome.Started("Ersatz"),
            parseLaunchOutcome("{\"ok\":true}", "Ersatz"),
        )
        assertEquals(
            LaunchOutcome.Failed("Programm nicht gefunden. Bitte die Liste aktualisieren."),
            parseLaunchOutcome("HTTP 404: {\"detail\":\"Programm nicht gefunden. Bitte die Liste aktualisieren.\"}", "X"),
        )
        assertEquals(
            LaunchOutcome.Failed("Nicht erreichbar: timeout"),
            parseLaunchOutcome("Nicht erreichbar: timeout", "X"),
        )
    }
}

package com.example.pcsteuerung

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * PC-Suche im WLAN: Antwort-Parsing und Subnetz-Berechnung als reine JVM-Tests.
 */
class NetworkDiscoveryTest {

    @Test
    fun discoveryPrueftNeuenUndAltenPort() {
        assertEquals(listOf(47821, 8000), AGENT_PORTS)
    }

    // Echte Antwort des Rust-Agenten: "app" steht nur im JSON-String "payload".
    private val echteAntwort =
        """{"ready":true,"host":"192.168.178.173","port":8000,"name":"EVGA","wol_enabled":false,"mac":null,"payload":"{\"app\":\"pc-steuerung\",\"version\":1,\"host\":\"192.168.178.173\",\"port\":8000,\"name\":\"EVGA\"}"}"""

    @Test
    fun echteAgentAntwort_wirdErkannt() {
        val pc = parsePairingInfo(echteAntwort, "192.168.178.173", 8000)
        assertEquals(DiscoveredPc("EVGA", "192.168.178.173", 8000, null, false), pc)
    }

    @Test
    fun antwortMitAppAufObersterEbene_mitMacUndWol() {
        val body = """{"app":"pc-steuerung","version":1,"host":"10.0.0.5","port":8000,"name":"Büro-PC","wol_enabled":true,"mac":"aa:bb:cc:dd:ee:ff"}"""
        val pc = parsePairingInfo(body, "10.0.0.5", 8000)
        assertEquals("Büro-PC", pc?.name)
        assertEquals("AA:BB:CC:DD:EE:FF", pc?.mac)
        assertEquals(true, pc?.wolEnabled)
        assertEquals(8000, pc?.port)
    }

    @Test
    fun agentOhneAppFeldMitPayload_wirdErkannt() {
        val body = """{"ready":true,"host":"192.168.1.20","port":8000,"name":"Wohnzimmer","payload":"{\"app\":\"pc-steuerung\",\"name\":\"Wohnzimmer\"}"}"""
        val pc = parsePairingInfo(body, "192.168.1.20", 8000)
        assertEquals("Wohnzimmer", pc?.name)
        assertEquals("192.168.1.20", pc?.host)
        assertEquals(8000, pc?.port)
    }

    @Test
    fun leererName_faelltAufPCZurueck_undPortAusAntwort() {
        val body = """{"ready":true,"host":"192.168.1.20","port":8000,"name":"","payload":"{\"app\":\"pc-steuerung\"}"}"""
        val pc = parsePairingInfo(body, "192.168.1.20", 8000)
        assertEquals("PC", pc?.name)
    }

    @Test
    fun fremdeOderKaputteAntworten_werdenAbgelehnt() {
        assertNull(parsePairingInfo("kein json", "192.168.1.2", 8000))
        assertNull(parsePairingInfo("", "192.168.1.2", 8000))
        assertNull(parsePairingInfo("""{"app":"anderer-dienst","host":"192.168.1.2","port":80}""", "192.168.1.2", 8000))
        assertNull(parsePairingInfo("""{"ready":false,"message":"Keine LAN-IPv4-Adresse erkannt."}""", "192.168.1.2", 8000))
        assertNull(parsePairingInfo("""{"status":"ok"}""", "192.168.1.2", 8000))
    }

    @Test
    fun macNull_undUngueltigeMac_ergebenNull() {
        val mitNull = """{"app":"pc-steuerung","name":"X","mac":null,"wol_enabled":false}"""
        assertNull(parsePairingInfo(mitNull, "192.168.1.2", 8000)?.mac)
        val kaputt = """{"app":"pc-steuerung","name":"X","mac":"null","wol_enabled":false}"""
        assertNull(parsePairingInfo(kaputt, "192.168.1.2", 8000)?.mac)
    }

    @Test
    fun macroNurImPayload_zaehltEbenfalls() {
        val body = """{"ready":true,"host":"192.168.1.20","port":8000,"name":"PC","wol_enabled":true,"payload":"{\"app\":\"pc-steuerung\",\"mac\":\"11-22-33-44-55-66\"}"}"""
        assertEquals("11-22-33-44-55-66", parsePairingInfo(body, "192.168.1.20", 8000)?.mac)
    }

    @Test
    fun scanHosts24_alle254Adressen() {
        val hosts = scanHosts("192.168.178.79", 24)
        assertEquals(254, hosts.size)
        assertEquals("192.168.178.1", hosts.first())
        assertEquals("192.168.178.254", hosts.last())
        assertTrue("192.168.178.173" in hosts)
    }

    @Test
    fun scanHostsEngeresSubnetz_beruecksichtigtPrefix() {
        // /25 auf .79: Netz .0, Broadcast .127 -> .1 ... .126
        val halb = scanHosts("192.168.178.79", 25)
        assertEquals(126, halb.size)
        assertEquals("192.168.178.1", halb.first())
        assertEquals("192.168.178.126", halb.last())

        // /26 auf .130: Netz .128, Broadcast .191 -> .129 ... .190
        val viertel = scanHosts("192.168.178.130", 26)
        assertEquals(62, viertel.size)
        assertEquals("192.168.178.129", viertel.first())
        assertEquals("192.168.178.190", viertel.last())

        // /30 auf .5: Netz .4, Broadcast .7 -> .5, .6
        assertEquals(listOf("10.0.0.5", "10.0.0.6"), scanHosts("10.0.0.5", 30))
    }

    @Test
    fun scanHostsGrosseNetze_aufEigenes24Begrenzt() {
        val hosts = scanHosts("192.168.178.79", 16)
        assertEquals(254, hosts.size)
        assertEquals("192.168.178.1", hosts.first())
        assertEquals("192.168.178.254", hosts.last())
        assertEquals(254, scanHosts("10.1.2.3", 8).size)
        assertEquals("10.1.2.1", scanHosts("10.1.2.3", 8).first())
    }

    @Test
    fun scanHosts31Und32_nurEigeneAdresse() {
        assertEquals(listOf("192.168.178.79"), scanHosts("192.168.178.79", 31))
        assertEquals(listOf("192.168.178.79"), scanHosts("192.168.178.79", 32))
    }

    @Test
    fun scanHosts_privateBereicheUndUngueltigeEingaben() {
        // 172.16/12 ist privat, 172.32 und oeffentliche Adressen nicht.
        assertEquals("172.16.5.1", scanHosts("172.16.5.9", 24).first())
        assertTrue(scanHosts("172.31.5.9", 24).isNotEmpty())
        assertTrue(scanHosts("172.32.5.9", 24).isEmpty())
        assertTrue(scanHosts("8.8.8.8", 24).isEmpty())
        assertTrue(scanHosts("10.205.212.30", 24).isNotEmpty())
        // Mobilfunk-/Fremdnetze im oeffentlichen Bereich werden nicht gescannt.
        assertTrue(scanHosts("100.64.0.1", 24).isEmpty())
        assertTrue(scanHosts("kein-ip", 24).isEmpty())
        assertTrue(scanHosts("192.168.178.300", 24).isEmpty())
        assertTrue(scanHosts("", 24).isEmpty())
        // Ungueltige Prefix-Laenge: konservativ eigenes /24.
        assertEquals(254, scanHosts("192.168.178.79", -1).size)
        assertEquals(254, scanHosts("192.168.178.79", 99).size)
    }
}

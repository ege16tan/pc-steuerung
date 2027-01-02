package com.example.pcsteuerung

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreTest {

    @Test
    fun macValid_acceptsColonFormat() {
        assertTrue(isValidMac("AA:BB:CC:DD:EE:FF"))
        assertTrue(isValidMac("aa:bb:cc:dd:ee:ff"))
    }

    @Test
    fun macValid_acceptsDashFormat() {
        assertTrue(isValidMac("AA-BB-CC-DD-EE-FF"))
    }

    @Test
    fun macValid_acceptsBlank() {
        assertTrue(isValidMac(""))
        assertTrue(isValidMac("   "))
    }

    @Test
    fun macValid_rejectsBadFormats() {
        assertFalse(isValidMac("AA:BB:CC:DD:EE"))
        assertFalse(isValidMac("AA:BB:CC:DD:EE:FF:11"))
        assertFalse(isValidMac("GG:BB:CC:DD:EE:FF"))
        assertFalse(isValidMac("hello"))
    }

    @Test
    fun portValid_acceptsValidPorts() {
        assertTrue(isValidPort("8000"))
        assertTrue(isValidPort("1"))
        assertTrue(isValidPort("65535"))
        assertTrue(isValidPort(" 8080 "))
    }

    @Test
    fun portValid_rejectsInvalidPorts() {
        assertFalse(isValidPort(""))
        assertFalse(isValidPort("0"))
        assertFalse(isValidPort("65536"))
        assertFalse(isValidPort("-1"))
        assertFalse(isValidPort("abc"))
    }

    @Test
    fun duration_formatsSeconds() {
        assertEquals("0 s", fmtDuration(0))
        assertEquals("59 s", fmtDuration(59))
    }

    @Test
    fun duration_formatsMinutes() {
        assertEquals("1 min", fmtDuration(60))
        assertEquals("59 min", fmtDuration(3599))
    }

    @Test
    fun duration_formatsHours() {
        assertEquals("1 h 0 min", fmtDuration(3600))
        assertEquals("2 h 30 min", fmtDuration(9000))
    }

    @Test
    fun duration_clampsNegativeToZero() {
        assertEquals("0 s", fmtDuration(-5))
    }

    @Test
    fun planLabel_mapsKnownPlans() {
        assertEquals("Höchstleistung", planLabel("high"))
        assertEquals("Ausbalanciert", planLabel("balanced"))
        assertEquals("Energiesparen", planLabel("saver"))
        assertEquals("Anderer Plan", planLabel("anderer"))
        assertEquals("Unbekannt", planLabel("unbekannt"))
        assertEquals("Unbekannt", planLabel("?"))
    }

    @Test
    fun planLabel_passesThroughUnknown() {
        assertEquals("custom", planLabel("custom"))
    }

    @Test
    fun planDisplayName_usesAgentNameForCustomPlan() {
        val guid = "11111111-2222-3333-4444-555555555555"
        assertEquals("Mein Plan", planDisplayName(guid, "Mein Plan"))
        assertEquals(guid, planDisplayName(guid, ""))
        // Eingebaute Plaene bleiben fest benannt, auch wenn der Agent einen Namen liefert.
        assertEquals("Ausbalanciert", planDisplayName("balanced", "Balanced"))
    }

    @Test
    fun parsePowerPlans_liestEingebauteUndEigene() {
        val body = """{"active":"high","active_name":"Höchstleistung","plans":[
            {"guid":"381b4222-f694-41f0-9685-ff5bb260df2e","name":"Ausbalanciert","key":"balanced","active":false,"custom":false},
            {"guid":"8C5E7FDA-E8BF-4A96-9A85-A6E23A8C635C","name":"Höchstleistung","key":"high","active":true,"custom":false},
            {"guid":"11111111-2222-3333-4444-555555555555","name":"Mein Plan","key":"","active":false,"custom":true}
        ]}"""
        val plans = parsePowerPlans(body)
        assertEquals(3, plans?.size)
        assertEquals("balanced", plans?.get(0)?.key)
        assertEquals("8c5e7fda-e8bf-4a96-9a85-a6e23a8c635c", plans?.get(1)?.guid)
        assertTrue(plans?.get(1)?.active == true)
        assertEquals("Mein Plan", plans?.get(2)?.name)
        assertTrue(plans?.get(2)?.custom == true)
        assertEquals("11111111-2222-3333-4444-555555555555", plans?.get(2)?.guid)
    }

    @Test
    fun parsePowerPlans_rejectsErrorsAndBrokenJson() {
        assertNull(parsePowerPlans("HTTP 404: {\"detail\":\"Not Found\"}"))
        assertNull(parsePowerPlans(""))
        assertNull(parsePowerPlans("kaputt"))
        assertNull(parsePowerPlans("{\"active\":\"high\"}"))
    }

    @Test
    fun status_usesPlanNameForCustomPlan() {
        val guid = "11111111-2222-3333-4444-555555555555"
        val state = parseStatus("""{"power_plan":"$guid","power_plan_name":"Mein Plan","pending_shutdown":0}""")
        assertEquals(PcStatus.ONLINE, state.status)
        assertEquals(guid, state.plan)
        assertEquals("Mein Plan", state.planName)
        assertEquals("Online · Mein Plan", state.text)
    }

    @Test
    fun status_parsesOnlineJson() {
        val state = parseStatus("""{"power_plan":"balanced","pending_shutdown":120}""")
        assertEquals(PcStatus.ONLINE, state.status)
        assertEquals("balanced", state.plan)
        assertEquals(120, state.pending)
        assertEquals("Online · Ausbalanciert", state.text)
    }

    @Test
    fun status_mapsUnauthorized() {
        val state = parseStatus("HTTP 401: wrong")
        assertEquals(PcStatus.ERROR, state.status)
        assertEquals("Login fehlt oder falsch", state.text)
    }

    @Test
    fun status_mapsForbidden() {
        val state = parseStatus("HTTP 403: denied")
        assertEquals(PcStatus.ERROR, state.status)
        assertEquals("Zugriff verweigert", state.text)
    }

    @Test
    fun statusRateLimitExplainsRetry() {
        val state = parseStatus("HTTP 429: Zu viele Anmeldeversuche")
        assertEquals(PcStatus.ERROR, state.status)
        assertTrue(state.text.contains("60 Sekunden"))
    }

    @Test
    fun status_mapsOtherHttpError() {
        val state = parseStatus("HTTP 500: kaputt")
        assertEquals(PcStatus.ERROR, state.status)
        assertEquals("HTTP 500: kaputt", state.text)
    }

    @Test
    fun status_handlesMalformedJson() {
        val state = parseStatus("kein json")
        assertEquals(PcStatus.ERROR, state.status)
        assertEquals("Antwort unlesbar", state.text)
    }

    @Test
    fun setupQr_parsesNameHostPort() {
        val qr = parsePcSetupQr(
            """{"app":"pc-steuerung","version":1,"host":"192.168.178.20","port":8000,"name":"EVGA"}"""
        )
        assertEquals("EVGA", qr?.name)
        assertEquals("192.168.178.20", qr?.host)
        assertEquals(8000, qr?.port)
        assertEquals(null, qr?.mac)
        assertNull(qr?.user)
        assertNull(qr?.password)
    }

    @Test
    fun setupQr_readsOptionalMac() {
        val qr = parsePcSetupQr(
            """{"app":"pc-steuerung","version":1,"host":"192.168.178.20","port":8000,"name":"EVGA","mac":"aa:bb:cc:dd:ee:ff"}"""
        )
        assertEquals("AA:BB:CC:DD:EE:FF", qr?.mac)
    }

    @Test
    fun setupQr_rejectsWrongAppOrHost() {
        assertEquals(null, parsePcSetupQr("""{"app":"other","version":1,"host":"192.168.1.2","port":8000}"""))
        assertEquals(null, parsePcSetupQr("""{"app":"pc-steuerung","version":1,"host":"192.168.1","port":8000}"""))
        assertEquals(null, parsePcSetupQr("""{"app":"pc-steuerung","version":1,"host":"192.168.1.2","port":0}"""))
    }

    @Test
    fun setupQr_v2_readsUserAndPassword() {
        val qr = parsePcSetupQr(
            """{"app":"pc-steuerung","version":2,"host":"192.168.178.20","port":8000,"name":"EVGA","mac":"aa:bb:cc:dd:ee:ff","user":" admin ","password":" Geheim123! "}"""
        )
        assertEquals("EVGA", qr?.name)
        assertEquals("192.168.178.20", qr?.host)
        assertEquals(8000, qr?.port)
        assertEquals("AA:BB:CC:DD:EE:FF", qr?.mac)
        assertEquals("admin", qr?.user)
        assertEquals("Geheim123!", qr?.password)
    }

    @Test
    fun setupQr_v2_withoutCredentialsIsValid() {
        val qr = parsePcSetupQr(
            """{"app":"pc-steuerung","version":2,"host":"192.168.178.20","port":8000,"name":"EVGA"}"""
        )
        assertEquals("EVGA", qr?.name)
        assertEquals("192.168.178.20", qr?.host)
        assertEquals(8000, qr?.port)
        assertNull(qr?.mac)
        assertNull(qr?.user)
        assertNull(qr?.password)
    }

    @Test
    fun setupQr_v1_ignoresCredentials() {
        val qr = parsePcSetupQr(
            """{"app":"pc-steuerung","version":1,"host":"192.168.178.20","port":8000,"name":"EVGA","user":"admin","password":"geheim"}"""
        )
        assertEquals("EVGA", qr?.name)
        assertNull(qr?.user)
        assertNull(qr?.password)
    }

    @Test
    fun setupQr_rejectsWrongVersion() {
        assertEquals(null, parsePcSetupQr("""{"app":"pc-steuerung","version":0,"host":"192.168.1.2","port":8000}"""))
        assertEquals(null, parsePcSetupQr("""{"app":"pc-steuerung","version":3,"host":"192.168.1.2","port":8000}"""))
        assertEquals(null, parsePcSetupQr("""{"app":"pc-steuerung","host":"192.168.1.2","port":8000}"""))
    }

    @Test
    fun setupQr_rejectsBrokenJson() {
        assertEquals(null, parsePcSetupQr("""{"app":"pc-steuerung","version":2,"host":"192.168.1.2","port":8000"""))
        assertEquals(null, parsePcSetupQr("kein json"))
        assertEquals(null, parsePcSetupQr(""))
    }

    @Test
    fun setupQr_ignoresInvalidOptionalCredentials() {
        val tooLong = "a".repeat(129)
        val qr = parsePcSetupQr(
            """{"app":"pc-steuerung","version":2,"host":"192.168.1.2","port":8000,"name":"PC","user":"$tooLong","password":"gehe\u0000im"}"""
        )
        assertEquals("192.168.1.2", qr?.host)
        assertNull(qr?.user)
        assertNull(qr?.password)

        val onlyPassword = parsePcSetupQr(
            """{"app":"pc-steuerung","version":2,"host":"192.168.1.2","port":8000,"user":"   ","password":"geheim"}"""
        )
        assertNull(onlyPassword?.user)
        assertEquals("geheim", onlyPassword?.password)

        val wrongTypes = parsePcSetupQr(
            """{"app":"pc-steuerung","version":2,"host":"192.168.1.2","port":8000,"user":123,"password":null}"""
        )
        assertNull(wrongTypes?.user)
        assertNull(wrongTypes?.password)
    }

    @Test
    fun pairingInfo_readsMacOnlyWhenWolEnabled() {
        val enabled = parsePairingMac(
            """{"ready":true,"wol_enabled":true,"mac":"AA:BB:CC:DD:EE:FF"}"""
        )
        assertEquals("AA:BB:CC:DD:EE:FF", enabled)
        assertEquals(
            null,
            parsePairingMac("""{"ready":true,"wol_enabled":false,"mac":"AA:BB:CC:DD:EE:FF"}""")
        )
        assertEquals(null, parsePairingMac("""{"ready":false}"""))
    }
}

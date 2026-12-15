package com.example.pcsteuerung

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatTest {

    /** Vollstaendige Antwort laut Vertrag von `GET /chat/sessions`. */
    private val sessionsJson = """
        {
          "sessions": [
            {"id": "session-1475822a-d652-45b8-9c88-b56113dc6773",
             "workspace": "--D-Goodnight~0020my~0020pc--",
             "updated_at": 1797368282878,
             "title": "Chat-Kachel bauen"},
            {"id": "session-aelter",
             "workspace": "--D-Other--",
             "updated_at": 1797000000000,
             "title": "Aeltere Unterhaltung"}
          ]
        }
    """.trimIndent()

    /** Vollstaendige Antwort laut Vertrag von `GET /chat/messages`. */
    private val messagesJson = """
        {
          "session": {
            "id": "session-1475822a-d652-45b8-9c88-b56113dc6773",
            "workspace": "--D-Goodnight~0020my~0020pc--",
            "cwd": "D:\\Goodnight my pc",
            "title": "Chat-Kachel bauen",
            "updated_at": 1797368282878
          },
          "messages": [
            {"role": "user", "text": "Bau eine Chat-Kachel.", "time": 1797368200000, "seq": 1},
            {"role": "assistant", "text": "Alles klar, ich lege los.\nZweite Zeile mit Ümlaut.", "time": 1797368282878, "seq": 2},
            {"role": "user", "text": "Danke!", "time": 1797368290000, "seq": 3}
          ],
          "total": 43
        }
    """.trimIndent()

    // -----------------------------------------------------------------------
    // parseChatSessions
    // -----------------------------------------------------------------------

    @Test
    fun chatSessions_liestGueltigeAntwortInAgentenReihenfolge() {
        val sessions = parseChatSessions(sessionsJson)
        assertEquals(2, sessions.size)

        val first = sessions[0]
        assertEquals("session-1475822a-d652-45b8-9c88-b56113dc6773", first.id)
        assertEquals("--D-Goodnight~0020my~0020pc--", first.workspace)
        assertEquals(1797368282878L, first.updatedAt)
        assertEquals("Chat-Kachel bauen", first.title)

        // Neueste zuerst: die Reihenfolge des Agenten bleibt erhalten.
        val second = sessions[1]
        assertEquals("session-aelter", second.id)
        assertEquals("--D-Other--", second.workspace)
        assertEquals(1797000000000L, second.updatedAt)
        assertEquals("Aeltere Unterhaltung", second.title)
    }

    @Test
    fun chatSessions_leereListeUndFehlendeListeErgebenLeer() {
        assertTrue(parseChatSessions("""{"sessions":[]}""").isEmpty())
        assertTrue(parseChatSessions("{}").isEmpty())
        assertTrue(parseChatSessions("""{"sessions":null}""").isEmpty())
        assertTrue(parseChatSessions("""{"sessions":"keine Liste"}""").isEmpty())
    }

    @Test
    fun chatSessions_ueberspringtEintraegeOhneIdUndNichtObjekte() {
        val body = """
            {"sessions":[
              null, 42, "text",
              {"workspace":"--ohne-id--","title":"Ohne ID"},
              {"id":"   ","title":"Nur Leerzeichen"},
              {"id":"session-ok"}
            ]}
        """.trimIndent()
        val sessions = parseChatSessions(body)
        assertEquals(1, sessions.size)
        assertEquals("session-ok", sessions[0].id)
        // Fehlende Felder werden zu leeren Strings bzw. 0.
        assertEquals("", sessions[0].workspace)
        assertEquals("", sessions[0].title)
        assertEquals(0L, sessions[0].updatedAt)
    }

    @Test
    fun chatSessions_kaputtesJsonUndHttpFehlerErgebenLeer() {
        assertTrue(parseChatSessions("").isEmpty())
        assertTrue(parseChatSessions("   ").isEmpty())
        assertTrue(parseChatSessions("{kaputt").isEmpty())
        assertTrue(parseChatSessions("[1,2,3]").isEmpty())
        assertTrue(parseChatSessions("HTTP 404: Not Found").isEmpty())
        assertTrue(parseChatSessions("HTTP 500: {\"error\":\"intern\"}").isEmpty())
    }

    // -----------------------------------------------------------------------
    // parseChatMessages
    // -----------------------------------------------------------------------

    @Test
    fun chatMessages_liestGueltigeAntwortMitRollenReihenfolgeUndTotal() {
        val chat = parseChatMessages(messagesJson)!!

        assertEquals("session-1475822a-d652-45b8-9c88-b56113dc6773", chat.sessionId)
        assertEquals("Chat-Kachel bauen", chat.title)
        assertEquals("D:\\Goodnight my pc", chat.cwd)
        assertEquals(1797368282878L, chat.updatedAt)
        assertEquals(43, chat.total)

        assertEquals(3, chat.messages.size)
        assertEquals(listOf("user", "assistant", "user"), chat.messages.map { it.role })

        val first = chat.messages[0]
        assertEquals("Bau eine Chat-Kachel.", first.text)
        assertEquals(1797368200000L, first.time)
        assertEquals(1L, first.seq)

        // Reihenfolge und Inhalt (inkl. Zeilenumbruch/Umlaut) bleiben erhalten.
        val second = chat.messages[1]
        assertEquals("assistant", second.role)
        assertEquals("Alles klar, ich lege los.\nZweite Zeile mit Ümlaut.", second.text)
        assertEquals(1797368282878L, second.time)
        assertEquals(2L, second.seq)

        assertEquals("Danke!", chat.messages[2].text)
        assertEquals(3L, chat.messages[2].seq)
    }

    @Test
    fun chatMessages_fehlendeFelderStuerzenNichtAb() {
        // Leeres Objekt: Sitzungskopf und Nachrichten fehlen komplett.
        val leer = parseChatMessages("{}")!!
        assertEquals("", leer.sessionId)
        assertEquals("", leer.title)
        assertEquals("", leer.cwd)
        assertEquals(0L, leer.updatedAt)
        assertTrue(leer.messages.isEmpty())
        assertEquals(0, leer.total)

        // Sitzung ohne Felder, Nachrichten mit Luecken: nur Eintraege mit Text zaehlen.
        val body = """
            {
              "session": {},
              "messages": [
                null,
                {"role":"user"},
                {"text":"   "},
                {"text":"Nur Text"},
                {"role":"ASSISTANT","text":"Antwort","time":"1797368282878","seq":"7"}
              ]
            }
        """.trimIndent()
        val chat = parseChatMessages(body)!!
        assertEquals("", chat.sessionId)
        assertEquals(2, chat.messages.size)

        assertEquals("", chat.messages[0].role)
        assertEquals("Nur Text", chat.messages[0].text)
        assertEquals(0L, chat.messages[0].time)
        assertEquals(0L, chat.messages[0].seq)

        // Rollen werden klein geschrieben, Zahlen auch als String gelesen.
        assertEquals("assistant", chat.messages[1].role)
        assertEquals(1797368282878L, chat.messages[1].time)
        assertEquals(7L, chat.messages[1].seq)

        // Ohne total: Anzahl der tatsaechlich gelesenen Nachrichten.
        assertEquals(2, chat.total)
    }

    @Test
    fun chatMessages_liestWorkingTolerant() {
        val basis = """{"session":{"id":"s"},"messages":[],"total":0,"working":%s}"""
        assertTrue(parseChatMessages(basis.format("true"))!!.working)
        assertEquals(false, parseChatMessages(basis.format("false"))!!.working)
        assertEquals(false, parseChatMessages("""{"session":{"id":"s"},"messages":[]}""")!!.working)
        assertEquals(false, parseChatMessages(basis.format("\"ja\""))!!.working)
        assertEquals(false, parseChatMessages(basis.format("null"))!!.working)
    }

    @Test
    fun chatMessages_leereNachrichtenlisteMitTotal() {
        val chat = parseChatMessages(
            """{"session":{"id":"session-x","title":"Leer"},"messages":[],"total":12}"""
        )!!
        assertEquals("session-x", chat.sessionId)
        assertEquals("Leer", chat.title)
        assertTrue(chat.messages.isEmpty())
        assertEquals(12, chat.total)
    }

    @Test
    fun chatMessages_kaputtesJsonUndHttpFehlerErgebenNull() {
        assertNull(parseChatMessages(""))
        assertNull(parseChatMessages("   "))
        assertNull(parseChatMessages("{kaputt"))
        assertNull(parseChatMessages("kein json"))
        // Wurzel muss ein Objekt sein (Liste ist ungueltig).
        assertNull(parseChatMessages("""[{"role":"user","text":"hallo"}]"""))
        assertNull(parseChatMessages("HTTP 404: session nicht gefunden"))
        assertNull(parseChatMessages("HTTP 500: {\"error\":\"intern\"}"))
    }

    @Test
    fun chatMessages_falscheTypenErgebenLeereWerte() {
        val body = """
            {
              "session": "keine Sitzung",
              "messages": "keine Liste",
              "total": "viele"
            }
        """.trimIndent()
        val chat = parseChatMessages(body)!!
        assertEquals("", chat.sessionId)
        assertTrue(chat.messages.isEmpty())
        // Nicht lesbares total faellt auf die Nachrichtenzahl (0) zurueck.
        assertEquals(0, chat.total)
    }

    // -----------------------------------------------------------------------
    // chatTimeText
    // -----------------------------------------------------------------------

    @Test
    fun chatTimeText_lehntFehlendeZeitAbUndFormatiertSonstHhMm() {
        assertEquals("", chatTimeText(0L))
        assertEquals("", chatTimeText(-5L))
        val text = chatTimeText(1797368282878L)
        assertTrue("Erwartet HH:mm, war: $text", Regex("""\d{2}:\d{2}""").matches(text))
    }

    // -----------------------------------------------------------------------
    // parseChatSendError
    // -----------------------------------------------------------------------

    @Test
    fun parseChatSendError_liestDetailAusHttpAntworten() {
        assertEquals(
            "Chat-Bruecke nicht erreichbar. Laeuft DSH mit der Chat-Bruecke?",
            parseChatSendError("""HTTP 503: {"detail":"Chat-Bruecke nicht erreichbar. Laeuft DSH mit der Chat-Bruecke?"}""")
        )
        assertEquals(
            "Ungueltige Sitzungs-ID",
            parseChatSendError("""HTTP 400: {"detail":"Ungueltige Sitzungs-ID"}""")
        )
        assertEquals(
            "Sitzung ist beschaeftigt",
            parseChatSendError("""HTTP 502: {"detail":"  Sitzung   ist\nbeschaeftigt  "}""")
        )
        // Auch ohne HTTP-Praefix und mit Zahl als detail tolerant.
        assertEquals("kein Platz", parseChatSendError("""{"detail":"kein Platz"}"""))
        assertEquals("42", parseChatSendError("""HTTP 502: {"detail":42}"""))
    }

    @Test
    fun parseChatSendError_faelltBeiUnlesbaremAufLeerZurueck() {
        assertEquals("", parseChatSendError(""))
        assertEquals("", parseChatSendError("   "))
        assertEquals("", parseChatSendError("HTTP 500: Internal Server Error"))
        assertEquals("", parseChatSendError("HTTP 500: {kaputt"))
        assertEquals("", parseChatSendError("HTTP 500: {\"error\":\"intern\"}"))
        assertEquals("", parseChatSendError("HTTP 503"))
        assertEquals("", parseChatSendError("""{"detail":null}"""))
        assertEquals("", parseChatSendError("""{"detail":{"text":"x"}}"""))
        assertEquals("", parseChatSendError("""{"detail":"   "}"""))
        assertEquals("", parseChatSendError("""[1,2,3]"""))
        // Sehr lange Details werden gekuerzt.
        val lang = "x".repeat(500)
        assertEquals(300, parseChatSendError("HTTP 502: {\"detail\":\"$lang\"}").length)
    }
}

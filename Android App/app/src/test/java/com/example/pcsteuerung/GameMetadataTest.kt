package com.example.pcsteuerung

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pruefungen fuer die oeffentlichen Spiel-Metadaten (Steam Store): Parser,
 * Trefferauswahl, URL-Bau und der JSON-Cache fuer den naechsten App-Start.
 */
class GameMetadataTest {

    @Test
    fun `parseSteamSearch liest Treffer und ueberspringt kaputte Eintraege`() {
        val body = """
            {"total":4,"items":[
              {"type":"app","name":"Alan Wake","id":108710},
              {"type":"sub","name":"Alan Wake Bundle","id":15407},
              {"type":"app","name":"","id":5},
              {"type":"app","name":"Ohne Id"}
            ]}
        """
        assertEquals(
            listOf(
                SteamSearchItem(108710, "Alan Wake", "app"),
                SteamSearchItem(15407, "Alan Wake Bundle", "sub"),
            ),
            parseSteamSearch(body),
        )
        assertTrue(parseSteamSearch("").isEmpty())
        assertTrue(parseSteamSearch("kein json").isEmpty())
        assertTrue(parseSteamSearch("""{"items":"keine Liste"}""").isEmpty())
    }

    @Test
    fun `pickSteamMatch bevorzugt den exakten Namen vor anderen Treffern`() {
        val items = listOf(
            SteamSearchItem(2661250, "Dead by Daylight - Alan Wake Chapter"),
            SteamSearchItem(202750, "Alan Wake's American Nightmare"),
            SteamSearchItem(108710, "Alan Wake"),
        )
        assertEquals(108710, pickSteamMatch("Alan Wake", items)?.id)
        assertEquals(108710, pickSteamMatch("  alan   wake ", items)?.id)
    }

    @Test
    fun `pickSteamMatch findet zusammengeschriebene Namen und ignoriert Apostrophe`() {
        val items = listOf(SteamSearchItem(108710, "Alan Wake", "app"))
        assertEquals(108710, pickSteamMatch("AlanWake", items)?.id)
        assertEquals(108710, pickSteamMatch("Alan-Wake™", items)?.id)
        assertEquals(
            1233570,
            pickSteamMatch(
                "Mirrors Edge Catalyst",
                listOf(SteamSearchItem(1233570, "Mirror's Edge™ Catalyst")),
            )?.id,
        )
    }

    @Test
    fun `pickSteamMatch raet nicht bei aehnlichen Titeln`() {
        // "The Crew" darf nicht die Daten von "The Crew 2" bekommen.
        assertNull(
            pickSteamMatch("The Crew", listOf(SteamSearchItem(646910, "The Crew™ 2"))),
        )
        // "HITMAN 3" darf nicht auf einem Deluxe-Pack landen.
        assertNull(
            pickSteamMatch("HITMAN 3", listOf(SteamSearchItem(1829591, "HITMAN 3 - Deluxe Pack"))),
        )
    }

    @Test
    fun `pickSteamMatch ignoriert Pakete und unbekannte Spiele`() {
        assertNull(pickSteamMatch("Alan Wake", listOf(SteamSearchItem(15407, "Alan Wake", "sub"))))
        assertNull(pickSteamMatch("Unbekanntes Spiel", listOf(SteamSearchItem(108710, "Alan Wake"))))
        assertNull(pickSteamMatch("   ", listOf(SteamSearchItem(108710, "Alan Wake"))))
        assertNull(pickSteamMatch("Alan Wake", emptyList()))
    }

    @Test
    fun `parseSteamAppDetails liest Beschreibung Genres und Wertungen`() {
        val body = """
            {"108710":{"success":true,"data":{
              "name":"Alan Wake",
              "header_image":"https://example.test/header.jpg",
              "short_description":"Eine dunkle Präsenz belagert Bright Falls.",
              "developers":["Remedy Entertainment"],
              "publishers":["Xbox Game Studios"],
              "genres":[{"id":"1","description":"Action"},{"id":"25","description":"Abenteuer"}],
              "release_date":{"coming_soon":false,"date":"16. Feb. 2012"},
              "metacritic":{"score":83,"url":"https://example.test/mc"},
              "website":"https://www.alanwake.com"
            }}}
        """
        val meta = parseSteamAppDetails(body, 108710)
        assertEquals(108710, meta?.appId)
        assertEquals("Alan Wake", meta?.name)
        assertEquals(steamCoverUrl(108710), meta?.coverUrl)
        assertEquals("https://example.test/header.jpg", meta?.headerUrl)
        assertEquals("Eine dunkle Präsenz belagert Bright Falls.", meta?.shortDescription)
        assertEquals(listOf("Remedy Entertainment"), meta?.developers)
        assertEquals(listOf("Xbox Game Studios"), meta?.publishers)
        assertEquals(listOf("Action", "Abenteuer"), meta?.genres)
        assertEquals("16. Feb. 2012", meta?.releaseDate)
        assertEquals(83, meta?.metacritic)
        assertEquals("https://www.alanwake.com", meta?.website)
        assertEquals("https://store.steampowered.com/app/108710/", meta?.storeUrl)
    }

    @Test
    fun `parseSteamAppDetails toleriert fehlende Felder`() {
        val meta = parseSteamAppDetails("""{"42":{"success":true,"data":{"name":"Nur Name"}}}""", 42)
        assertEquals(42, meta?.appId)
        assertEquals("Nur Name", meta?.name)
        assertEquals(steamHeaderUrl(42), meta?.headerUrl)
        assertNull(meta?.metacritic)
        assertTrue(meta?.genres?.isEmpty() == true)
        assertTrue(meta?.developers?.isEmpty() == true)
    }

    @Test
    fun `parseSteamAppDetails liefert bei Fehlern null`() {
        assertNull(parseSteamAppDetails("""{"108710":{"success":false}}""", 108710))
        assertNull(parseSteamAppDetails("""{"108710":{"success":true}}""", 108710))
        assertNull(parseSteamAppDetails("""{"999":{"success":true,"data":{"name":"Falsch"}}}""", 108710))
        assertNull(parseSteamAppDetails("""{"108710":{"success":true,"data":{"name":""}}}""", 108710))
        assertNull(parseSteamAppDetails("kein json", 108710))
        assertNull(parseSteamAppDetails("", 108710))
    }

    @Test
    fun `Steam-URLs kodieren den Namen und enthalten die App-ID`() {
        assertEquals(
            "https://store.steampowered.com/api/storesearch/?term=Alan%20Wake&l=german&cc=DE",
            steamStoreSearchUrl("Alan Wake"),
        )
        assertTrue(steamStoreSearchUrl("Baldur's Gate 3").contains("Baldur%27s%20Gate%203"))
        assertEquals(
            "https://store.steampowered.com/api/appdetails?appids=108710&l=german&cc=DE",
            steamAppDetailsUrl(108710),
        )
        assertEquals(
            "https://shared.cloudflare.steamstatic.com/store_item_assets/steam/apps/108710/library_600x900.jpg",
            steamCoverUrl(108710),
        )
    }

    @Test
    fun `gameMetaKey normalisiert Schreibweise und Leerzeichen`() {
        assertEquals("alan wake", gameMetaKey("  Alan   Wake  "))
        assertEquals("", gameMetaKey("   "))
        assertEquals("alan wake#108710", gameMetaCacheKey("Alan Wake", 108710))
        assertEquals("alan wake", gameMetaCacheKey("Alan Wake"))
    }

    @Test
    fun `Metadaten-Cache uebersteht die JSON-Runde`() {
        val withMeta = GameMeta(
            appId = 108710,
            name = "Alan Wake",
            coverUrl = steamCoverUrl(108710),
            headerUrl = steamHeaderUrl(108710),
            shortDescription = "Beschreibung mit Ümlauten",
            developers = listOf("Remedy Entertainment"),
            publishers = listOf("Xbox Game Studios"),
            genres = listOf("Action", "Abenteuer"),
            releaseDate = "16. Feb. 2012",
            metacritic = 83,
            website = "https://www.alanwake.com",
        )
        val withoutExtras = GameMeta(
            appId = 7,
            name = "Ohne Extras",
            coverUrl = steamCoverUrl(7),
            headerUrl = steamHeaderUrl(7),
        )
        val key = gameMetaKey("Alan Wake")
        val json = gameMetaCacheJson(mapOf(key to withMeta, "ohne extras" to withoutExtras))
        val back = parseGameMetaCache(json)
        assertEquals(mapOf(key to withMeta, "ohne extras" to withoutExtras), back)
        assertTrue(parseGameMetaCache(null).isEmpty())
        assertTrue(parseGameMetaCache("   ").isEmpty())
        assertTrue(parseGameMetaCache("kein json").isEmpty())
        assertTrue(parseGameMetaCache("""{"x":{"app_id":0,"name":"kaputt"}}""").isEmpty())
    }
}

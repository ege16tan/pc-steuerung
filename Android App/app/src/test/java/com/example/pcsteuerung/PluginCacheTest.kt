package com.example.pcsteuerung

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PluginCacheTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun cache() = PluginCache(tmp.root)

    private val bundleBody = """{"id":"game-optimizer","version":"3","files":{"plugin.json":"{}"}}"""

    private fun bundleHash(body: String) = sha256Hex(body.toByteArray(Charsets.UTF_8))

    @Test
    fun huelle_schreiben_und_lesen() {
        val c = cache()
        assertTrue(c.write("p1", CACHE_PLUGINS, """{"plugins":[{"id":"a"}]}""", now = 1234L))

        val entry = c.read("p1", CACHE_PLUGINS)!!
        assertEquals(1234L, entry.fetchedAt)
        assertEquals("a", org.json.JSONObject(entry.data).getJSONArray("plugins").getJSONObject(0).getString("id"))
    }

    @Test
    fun kaputter_oder_unvollstaendiger_cache_ergibt_null() {
        val c = cache()
        val dir = c.profileDir("p1")
        dir.mkdirs()
        File(dir, CACHE_PLUGINS).writeText("{kaputt")
        assertNull(c.read("p1", CACHE_PLUGINS))

        File(dir, CACHE_PLUGINS).writeText("""{"data":{"plugins":[]}}""") // ohne fetchedAt
        assertNull(c.read("p1", CACHE_PLUGINS))

        File(dir, CACHE_PLUGINS).writeText("""{"fetchedAt":1,"data":"text"}""") // data kein JSON-Objekt
        assertNull(c.read("p1", CACHE_PLUGINS))

        File(dir, CACHE_PLUGINS).writeText("")
        assertNull(c.read("p1", CACHE_PLUGINS))

        assertNull(c.readList("p1", CACHE_PLUGINS, ::parsePlugins))
    }

    @Test
    fun profile_sind_getrennt() {
        val c = cache()
        c.write("alpha", CACHE_ROUTINES, """{"routines":[{"id":"r1"}]}""")

        assertNull(c.read("beta", CACHE_ROUTINES))
        assertEquals(1, c.readList("alpha", CACHE_ROUTINES, ::parseRoutines)!!.value.size)
        assertNull(c.readList("beta", CACHE_ROUTINES, ::parseRoutines))
        assertFalse(c.profileDir("alpha") == c.profileDir("beta"))
    }

    @Test
    fun profil_id_verlaesst_den_cache_ordner_nicht() {
        val c = cache()
        val cacheRoot = File(tmp.root, "plugin-cache")
        assertEquals(cacheRoot, c.profileDir("..").parentFile)
        assertEquals(cacheRoot, c.profileDir("../../evil").parentFile)
        assertEquals("default", safeCacheName(".."))
        assertEquals("a_b_c", safeCacheName("a/b\\c"))
    }

    @Test
    fun schreiben_ist_atomar_ohne_rest_datei() {
        val c = cache()
        c.write("p1", CACHE_PLUGINS, """{"plugins":[]}""", now = 1L)
        c.write("p1", CACHE_PLUGINS, """{"plugins":[{"id":"neu"}]}""", now = 2L)

        val dir = c.profileDir("p1")
        assertFalse(File(dir, CACHE_PLUGINS + ".tmp").exists())
        assertEquals(2L, c.read("p1", CACHE_PLUGINS)!!.fetchedAt)
    }

    @Test
    fun ungueltige_daten_werden_nicht_gespeichert() {
        val c = cache()
        assertFalse(c.write("p1", CACHE_PLUGINS, "kein json"))
        assertFalse(c.write("p1", CACHE_PLUGINS, """{"a":1} muell"""))
        assertFalse(c.write("p1", CACHE_PLUGINS, "null"))
        assertFalse(File(c.profileDir("p1"), CACHE_PLUGINS).exists())
    }

    @Test
    fun paket_mit_richtigem_hash_wird_gespeichert() {
        val c = cache()
        assertTrue(c.storeBundle("p1", "game-optimizer", "3", bundleBody, bundleHash(bundleBody)))
        assertTrue(c.hasBundle("p1", "game-optimizer", "3"))
        assertEquals("3", org.json.JSONObject(c.read(
            "p1", "bundles/game-optimizer/3.json"
        )?.data ?: "{}").optString("version"))
    }

    @Test
    fun paket_hash_vergleich_ignoriert_gross_und_kleinschreibung() {
        val c = cache()
        assertTrue(c.storeBundle("p1", "game-optimizer", "3", bundleBody, bundleHash(bundleBody).uppercase()))
    }

    @Test
    fun paket_mit_falschem_hash_wird_abgelehnt() {
        val c = cache()
        val manipuliert = bundleBody.replace("\"{}\"", "\"{\\\"evil\\\":1}\"")
        assertFalse(c.storeBundle("p1", "game-optimizer", "3", manipuliert, bundleHash(bundleBody)))
        assertFalse(c.hasBundle("p1", "game-optimizer", "3"))
    }

    @Test
    fun paket_ohne_erwarteten_hash_wird_abgelehnt() {
        val c = cache()
        assertFalse(c.storeBundle("p1", "game-optimizer", "3", bundleBody, ""))
        assertFalse(c.hasBundle("p1", "game-optimizer", "3"))
    }

    @Test
    fun hash_pruefung_bekannter_vektor() {
        val abc = "abc".toByteArray(Charsets.UTF_8)
        val expected = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        assertTrue(bundleIntegrityOk(abc, expected))
        assertTrue(bundleIntegrityOk(abc, expected.uppercase()))
        assertFalse(bundleIntegrityOk("abd".toByteArray(), expected))
        assertFalse(bundleIntegrityOk(ByteArray(0), sha256Hex(ByteArray(0))))
    }

    @Test
    fun paket_groessenlimit() {
        val erlaubt = ByteArray(BUNDLE_MAX_BYTES)
        assertTrue(bundleIntegrityOk(erlaubt, sha256Hex(erlaubt)))

        val zuGross = ByteArray(BUNDLE_MAX_BYTES + 1)
        assertFalse(bundleIntegrityOk(zuGross, sha256Hex(zuGross)))

        val c = cache()
        val grossJson = "{\"d\":\"" + "a".repeat(BUNDLE_MAX_BYTES) + "\"}"
        assertFalse(c.storeBundle("p1", "game-optimizer", "3", grossJson, bundleHash(grossJson)))
    }

    @Test
    fun alte_paket_versionen_werden_aufgeraeumt() {
        val c = cache()
        val v2 = """{"id":"game-optimizer","version":"2"}"""
        val other = """{"id":"system-monitor","version":"1"}"""
        assertTrue(c.storeBundle("p1", "game-optimizer", "2", v2, bundleHash(v2)))
        assertTrue(c.storeBundle("p1", "system-monitor", "1", other, bundleHash(other)))
        assertTrue(c.storeBundle("p1", "game-optimizer", "3", bundleBody, bundleHash(bundleBody)))

        assertFalse(c.bundleFile("p1", "game-optimizer", "2").exists())
        assertTrue(c.bundleFile("p1", "game-optimizer", "3").exists())
        assertTrue("fremdes Plugin bleibt", c.bundleFile("p1", "system-monitor", "1").exists())
    }

    @Test
    fun ids_mit_gemeinsamem_praefix_loeschen_sich_nicht_gegenseitig() {
        val c = cache()
        val a1 = """{"id":"a","version":"1"}"""
        val ab1 = """{"id":"a-b","version":"1"}"""
        val a2 = """{"id":"a","version":"2"}"""
        assertTrue(c.storeBundle("p1", "a", "1", a1, bundleHash(a1)))
        assertTrue(c.storeBundle("p1", "a-b", "1", ab1, bundleHash(ab1)))
        assertTrue(c.storeBundle("p1", "a", "2", a2, bundleHash(a2)))

        assertFalse("alte Version von a wird entfernt", c.bundleFile("p1", "a", "1").exists())
        assertTrue(c.bundleFile("p1", "a", "2").exists())
        assertTrue("a-b bleibt erhalten", c.bundleFile("p1", "a-b", "1").exists())
        assertTrue(c.hasBundle("p1", "a-b", "1"))
    }

    @Test
    fun modul_katalog_persistieren_und_lesen() {
        val c = cache()
        val body = """{"modules":[{"id":"timer","name":"Zeitschaltuhr","description":"x","version":2}]}"""
        assertTrue(c.writeModules(body, now = 99L))

        val entry = c.readModules()!!
        assertEquals(99L, entry.fetchedAt)
        val modules = parseCatalog(entry.data)
        assertEquals(listOf("timer"), modules.map { it.id })
        assertEquals(2, modules.single().version)
    }

    @Test
    fun kaputter_modul_cache_ist_kein_absturz() {
        val c = cache()
        File(tmp.root, CACHE_MODULES).writeText("{kaputt")
        assertNull(c.readModules())
    }

    @Test
    fun alte_agenten_ohne_neue_felder_werden_toleriert() {
        // Plugin ohne version/kind/permissions und Katalog ohne sha256 (alter Agent)
        val plugins = parsePlugins("""{"plugins":[{"id":"x"}]}""")
        assertEquals(1, plugins.size)
        assertEquals("1", plugins[0].version)
        assertEquals("javascript", plugins[0].kind)
        assertEquals(emptyList<String>(), plugins[0].permissions)

        val catalog = parsePluginCatalog("""{"plugins":[{"id":"x","installed":true}]}""")
        assertEquals("", catalog.single().sha256)
        assertEquals("abc", parsePluginCatalog("""{"plugins":[{"id":"x","sha256":" abc "}]}""").single().sha256)
    }

    @Test
    fun fehler_antworten_und_muell_ergeben_leere_listen() {
        assertTrue(parsePlugins("HTTP 404: nicht gefunden").isEmpty())
        assertTrue(parsePlugins("{kaputt").isEmpty())
        assertTrue(parseRoutines("HTTP 500: fehler").isEmpty())
        assertTrue(parseRoutineTemplates("{kaputt").isEmpty())
    }

    @Test
    fun routinen_cache_wird_mit_bestehendem_parser_gelesen() {
        val c = cache()
        // Alter Agent: Routine ohne Zusatzfelder; ohne id faellt sie weg.
        c.write("p1", CACHE_ROUTINES, """{"routines":[{"id":"r1","name":"Abend"},{"name":"ohne id"}]}""", now = 5L)

        val cached = c.readList("p1", CACHE_ROUTINES, ::parseRoutines)!!
        assertEquals(5L, cached.fetchedAt)
        assertEquals(listOf("r1"), cached.value.map { it.id })
    }
}

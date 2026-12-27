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
        // App ohne version/kind/permissions und ohne auto_start (alter Agent)
        val plugins = parsePlugins("""{"plugins":[{"id":"x"}]}""")
        assertEquals(1, plugins.size)
        assertEquals("1", plugins[0].version)
        assertEquals("javascript", plugins[0].kind)
        assertEquals(emptyList<String>(), plugins[0].permissions)
        assertFalse(plugins[0].autoStart)
        assertFalse(plugins[0].autoStartAllowed)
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

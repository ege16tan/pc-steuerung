package com.example.pcsteuerung

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MarketPluginsTest {

    @Test
    fun katalog_mit_neuen_feldern_wird_gelesen() {
        val body = """{"plugins":[{"id":"game-optimizer","name":"Game Optimization","version":"4",
            "installed":true,"sha256":"ab","size":3924,"permissions":["log","status"],
            "bundled":true,"source":"pc-local","update_available":true,"installed_version":"3"}]}"""
        val entry = parsePluginCatalog(body).single()
        assertEquals(3924L, entry.size)
        assertEquals(listOf("log", "status"), entry.permissions)
        assertTrue(entry.bundled)
        assertEquals("pc-local", entry.source)
        assertTrue(entry.updateAvailable)
        assertEquals("3", entry.installedVersion)
    }

    @Test
    fun alter_agent_ohne_neue_felder_nutzt_defaults() {
        val body = """{"plugins":[{"id":"steam","name":"Steam","version":"1","installed":false}]}"""
        val entry = parsePluginCatalog(body).single()
        assertEquals(0L, entry.size)
        assertTrue(entry.permissions.isEmpty())
        assertFalse(entry.bundled)
        assertEquals("", entry.source)
        assertFalse(entry.updateAvailable)
        assertEquals("", entry.installedVersion)
    }

    @Test
    fun json_null_wird_nicht_als_text_null_gelesen() {
        val body = """{"plugins":[{"id":"a","installed_version":null,"source":null}]}"""
        val entry = parsePluginCatalog(body).single()
        assertEquals("", entry.installedVersion)
        assertEquals("", entry.source)
    }

    @Test
    fun http_fehler_ergibt_leere_liste() {
        assertTrue(parsePluginCatalog("HTTP 500: kaputt").isEmpty())
    }

    @Test
    fun marktzustand_verfuegbar_installiert_update() {
        val base = PluginCatalogEntry("p", "P", "", "2", installed = false)
        assertEquals(PluginMarketState.AVAILABLE, pluginMarketState(base, null))

        val installed = base.copy(installed = true)
        assertEquals(PluginMarketState.INSTALLED, pluginMarketState(installed, "2"))

        // Neuere Version im Katalog, auch ohne Agent-Flag (alter Agent).
        assertEquals(PluginMarketState.UPDATE, pluginMarketState(installed, "1"))

        // Agent meldet das Update selbst.
        assertEquals(PluginMarketState.UPDATE, pluginMarketState(installed.copy(updateAvailable = true), "2"))
    }

    @Test
    fun laufender_plugin_auf_pc_gilt_als_installiert() {
        val entry = PluginCatalogEntry("p", "P", "", "2", installed = false)
        assertEquals(PluginMarketState.INSTALLED, pluginMarketState(entry, "2"))
    }

    @Test
    fun punktierte_versionen_werden_zahl_fuer_zahl_verglichen() {
        val base = PluginCatalogEntry("p", "P", "", "2.1", installed = true)
        assertEquals(PluginMarketState.UPDATE, pluginMarketState(base, "2.0"))
        assertEquals(PluginMarketState.UPDATE, pluginMarketState(base, "2.0.9"))
        assertEquals(PluginMarketState.INSTALLED, pluginMarketState(base, "2.1"))
        assertEquals(PluginMarketState.INSTALLED, pluginMarketState(base, "2.1.0"))
        assertEquals(PluginMarketState.INSTALLED, pluginMarketState(base, "2.2"))
        assertTrue(comparePluginVersions("2.10", "2.9") > 0)
        assertTrue(comparePluginVersions("2.9", "2.10") < 0)
        assertEquals(0, comparePluginVersions("1.2", "1.2.0"))
    }

    @Test
    fun groesse_lesbar_formatiert() {
        assertEquals("512 B", pluginSizeText(512))
        assertEquals("3,8 KB", pluginSizeText(3924))
        assertEquals("2,0 MB", pluginSizeText(2L * 1024 * 1024))
    }
}

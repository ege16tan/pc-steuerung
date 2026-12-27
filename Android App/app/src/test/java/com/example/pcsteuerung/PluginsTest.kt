package com.example.pcsteuerung

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginsTest {
    @Test
    fun parse_plugins_liest_auto_start_felder() {
        val entries = parsePlugins("""{"plugins":[
            {"id":"app","name":"App","version":"2","available":true,"running":true,
             "auto_start":true,"auto_start_allowed":true}
        ]}""")
        val app = entries.single()
        assertEquals("App", app.name)
        assertTrue(app.installed)
        assertTrue(app.running)
        assertTrue(app.autoStart)
        assertTrue(app.autoStartAllowed)
    }

    @Test
    fun alter_agent_ohne_auto_start_nutzt_defaults_false() {
        val entries = parsePlugins("""{"plugins":[
            {"id":"legacy","available":true},
            {"id":"builtin","kind":"javascript","builtin":true,"available":true}
        ]}""")
        assertEquals(2, entries.size)
        entries.forEach { app ->
            assertFalse(app.autoStart)
            assertFalse(app.autoStartAllowed)
        }
        // Aeltere Agenten liefern keinen Auto-Start -> Schalter deaktiviert.
        assertFalse(entries.first().autoStartAllowed)
    }

    @Test
    fun plugin_kind_label_unterscheidet_js_und_exe() {
        val entries = parsePlugins("""{"plugins":[
            {"id":"legacy","pid":null,"available":true},
            {"id":"js","kind":"javascript","available":true}
        ]}""")
        assertEquals("EXE", pluginKindLabel(entries.first()))
        assertEquals("JS", pluginKindLabel(entries.last()))
    }

    @Test
    fun parse_plugins_toleriert_fehler_und_muell() {
        assertTrue(parsePlugins("HTTP 500: kaputt").isEmpty())
        assertTrue(parsePlugins("{kaputt").isEmpty())
        assertTrue(parsePlugins("""{"plugins":[{"name":"ohne id"}]}""").isEmpty())
    }

    @Test
    fun parse_plugins_uebernimmt_version_kind_und_rechte_mit_defaults() {
        val entries = parsePlugins("""{"plugins":[
            {"id":"x"},
            {"id":"y","version":"3","kind":"exe","permissions":["log","status"]}
        ]}""")
        val plain = entries.first { it.id == "x" }
        assertEquals("1", plain.version)
        assertEquals("javascript", plain.kind)
        assertTrue(plain.permissions.isEmpty())
        assertEquals(listOf("log", "status"), entries.first { it.id == "y" }.permissions)
    }

    @Test
    fun parse_plugin_output_schneidet_ende_ab() {
        assertEquals("Zeile 1\nZeile 2", parsePluginOutput("Zeile 1\nZeile 2\n\n"))
        assertEquals("", parsePluginOutput("  \n"))
    }

    @Test
    fun parse_plugin_events_liest_strukturierte_ereignisse() {
        val events = parsePluginEvents("""{"events":[
            {"name":"start","payload":"ok","epoch_ms":1.5},
            {"name":"tick"}
        ]}""")
        assertEquals(2, events.size)
        assertEquals("start", events[0].name)
        assertEquals("ok", events[0].payload)
        assertEquals(1.5, events[0].epoch_ms, 0.0)
        assertEquals("", events[1].payload)
        assertTrue(parsePluginEvents("HTTP 404: fehlt").isEmpty())
    }

    @Test
    fun parse_plugin_data_liest_freie_werte() {
        val data = parsePluginData("""{"a":1,"b":"text"}""")
        assertEquals(mapOf("a" to "1", "b" to "text"), data.values)
        assertTrue(parsePluginData("HTTP 404: fehlt").values.isEmpty())
    }
}

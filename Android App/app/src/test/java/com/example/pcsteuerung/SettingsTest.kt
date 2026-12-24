package com.example.pcsteuerung

import android.content.SharedPreferences
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Phase G: Suche, Reset je Bereich, Export/Import und die Plugin-Einstellungen
 * aus dem Manifest-Schema. Reine JVM-Tests ohne Android-Rahmen (wie
 * `WarningsTest`); die Logik liegt vollstaendig in `Settings.kt`.
 */
class SettingsTest {

    // -----------------------------------------------------------------------
    // G1 - Suche
    // -----------------------------------------------------------------------

    private fun entry(key: String, title: String, subtitle: String, section: String, aliases: String = "") =
        SettingsSearchEntry(
            key = key,
            title = title,
            subtitle = subtitle,
            section = section,
            aliases = aliases,
        )

    private val sections = listOf(
        SettingsSearchSection(
            title = "Darstellung",
            entries = listOf(
                entry("appearance", "Darstellung", "System · Material 3 Expressive", "Darstellung", "Design-Stil Debug"),
            ),
        ),
        SettingsSearchSection(
            title = "Steuerung",
            entries = listOf(
                entry("refresh", "Status aktualisieren", "Alle 5 Sekunden", "Steuerung", "Status-Aktualisierung Intervall"),
            ),
        ),
        SettingsSearchSection(
            title = "Benachrichtigungen",
            entries = listOf(
                entry("online_card", "PC-Status anzeigen", "Aktiv", "Benachrichtigungen", "Dauerkarte Live-Karte Statusleiste"),
            ),
        ),
        SettingsSearchSection(
            title = "Verlauf",
            entries = listOf(
                entry("history", "Zeilen pro Abruf", "200 Zeilen", "Verlauf", "Aufbewahrung im Verlauf"),
            ),
        ),
    )

    @Test
    fun `Suche findet Treffer im Titel`() {
        val hits = searchSettings(sections, "PC-Status")
        assertEquals(1, hits.size)
        assertEquals("Benachrichtigungen", hits[0].title)
        assertEquals(listOf("online_card"), hits[0].entries.map { it.key })
    }

    @Test
    fun `Suche findet alte Begriffe ueber Aliase`() {
        assertEquals(listOf("online_card"), searchSettings(sections, "Dauerkarte")[0].entries.map { it.key })
        assertEquals(listOf("online_card"), searchSettings(sections, "Live-Karte")[0].entries.map { it.key })
        assertEquals(listOf("history"), searchSettings(sections, "Aufbewahrung")[0].entries.map { it.key })
        assertEquals(listOf("appearance"), searchSettings(sections, "Debug")[0].entries.map { it.key })
        assertEquals(listOf("refresh"), searchSettings(sections, "Status-Aktualisierung")[0].entries.map { it.key })
    }

    @Test
    fun `Suche findet Treffer im Untertitel`() {
        val hits = searchSettings(sections, "200 Zeilen")
        assertEquals(1, hits.size)
        assertEquals("Verlauf", hits[0].title)
        assertEquals(listOf("history"), hits[0].entries.map { it.key })
    }

    @Test
    fun `Suche findet Treffer im Bereich und behaelt dessen Ueberschrift`() {
        val hits = searchSettings(sections, "benachrichtigungen")
        assertEquals(1, hits.size)
        assertEquals("Benachrichtigungen", hits[0].title)
        assertEquals(listOf("online_card"), hits[0].entries.map { it.key })
    }

    @Test
    fun `Suche ignoriert Gross- und Kleinschreibung`() {
        val hits = searchSettings(sections, "pC-sTaTuS")
        assertEquals(listOf("online_card"), hits[0].entries.map { it.key })
        // Auch der Bereich selbst ist unabhaengig von der Schreibweise.
        val appearance = searchSettings(sections, "DARSTELLUNG")
        assertEquals(1, appearance.size)
        assertEquals("Darstellung", appearance[0].title)
        assertEquals(listOf("appearance"), appearance[0].entries.map { it.key })
    }

    @Test
    fun `Suche trimmt den Begriff`() {
        val hits = searchSettings(sections, "  PC-Status  ")
        assertEquals(1, hits.size)
        assertEquals(listOf("online_card"), hits[0].entries.map { it.key })
    }

    @Test
    fun `Leere Suche zeigt alle Bereiche und Eintraege`() {
        val all = searchSettings(sections, "")
        assertEquals(sections.map { it.title }, all.map { it.title })
        assertEquals(4, all.size)
        assertEquals(4, all.sumOf { it.entries.size })
        // Nur Leerzeichen zaehlt wie eine leere Suche.
        assertEquals(4, searchSettings(sections, "   ").sumOf { it.entries.size })
    }

    @Test
    fun `Suche ohne Treffer liefert eine leere Liste`() {
        assertTrue(searchSettings(sections, "Zebrastreifen").isEmpty())
        // Normalisierung: der Begriff wird fuer den Vergleich geglaettet.
        assertEquals("pc-status", normalizeSettingsQuery("  PC-Status "))
    }

    // -----------------------------------------------------------------------
    // G2 - Zuruecksetzen je Bereich
    // -----------------------------------------------------------------------

    /** Alle Felder bewusst vom Standard weg - so faellt jede Aenderung auf. */
    private val changedSettings = AppSettings(
        themeMode = ThemeMode.DARK,
        paletteMode = PaletteMode.ONE_UI,
        refreshSeconds = 30,
        updateInstallMethod = UpdateInstallMethod.SHIZUKU,
        onlineCard = false,
        liveDownloads = false,
        liveCountdown = false,
        liveWarnings = false,
        liveStarting = false,
        miniAutoStart = false,
        pluginAutoClose = mapOf("game-optimizer" to true, "system-monitor" to false),
        historyLines = 1000,
        accentColor = AccentColor.ERROR,
        tileColumns = 3,
    )

    @Test
    fun `Reset Darstellung setzt nur die Darstellung zurueck`() {
        val reset = resetSettingsArea(changedSettings, SettingsArea.APPEARANCE)
        assertEquals(ThemeMode.SYSTEM, reset.themeMode)
        assertEquals(PaletteMode.MATERIAL_YOU, reset.paletteMode)
        assertEquals(AppSettings().accentColor, reset.accentColor)
        assertEquals(2, reset.tileColumns)
        // Alles andere bleibt, wie es war (Intervall gehoert zur Steuerung).
        assertEquals(30, reset.refreshSeconds)
        assertEquals(UpdateInstallMethod.SHIZUKU, reset.updateInstallMethod)
        assertFalse(reset.onlineCard)
        assertFalse(reset.liveDownloads)
        assertFalse(reset.miniAutoStart)
        assertEquals(mapOf("game-optimizer" to true, "system-monitor" to false), reset.pluginAutoClose)
        assertEquals(1000, reset.historyLines)
    }

    @Test
    fun `Reset Steuerung setzt nur die Steuerung zurueck`() {
        val reset = resetSettingsArea(changedSettings, SettingsArea.CONTROL)
        assertTrue(reset.miniAutoStart)
        assertEquals(5, reset.refreshSeconds)
        // Der PC-Status gehoert jetzt zu den Benachrichtigungen.
        assertFalse(reset.onlineCard)
        assertFalse(reset.liveDownloads)
        assertEquals(ThemeMode.DARK, reset.themeMode)
        assertEquals(AccentColor.ERROR, reset.accentColor)
        assertEquals(3, reset.tileColumns)
        assertEquals(UpdateInstallMethod.SHIZUKU, reset.updateInstallMethod)
        assertEquals(mapOf("game-optimizer" to true, "system-monitor" to false), reset.pluginAutoClose)
        assertEquals(1000, reset.historyLines)
    }

    @Test
    fun `Reset Benachrichtigungen setzt PC-Status und Ereignisse zurueck`() {
        val reset = resetSettingsArea(changedSettings, SettingsArea.LIVE_CARD)
        assertTrue(reset.onlineCard)
        assertTrue(reset.liveDownloads)
        assertTrue(reset.liveCountdown)
        assertTrue(reset.liveWarnings)
        assertTrue(reset.liveStarting)
        assertEquals(ThemeMode.DARK, reset.themeMode)
        assertEquals(30, reset.refreshSeconds)
        assertFalse(reset.miniAutoStart)
        assertEquals(UpdateInstallMethod.SHIZUKU, reset.updateInstallMethod)
        assertEquals(mapOf("game-optimizer" to true, "system-monitor" to false), reset.pluginAutoClose)
        assertEquals(1000, reset.historyLines)
    }

    @Test
    fun `Reset Verlauf setzt nur die Verlaufsfelder zurueck`() {
        val reset = resetSettingsArea(changedSettings, SettingsArea.HISTORY)
        assertEquals(200, reset.historyLines)
        assertEquals(ThemeMode.DARK, reset.themeMode)
        assertEquals(30, reset.refreshSeconds)
        assertEquals(UpdateInstallMethod.SHIZUKU, reset.updateInstallMethod)
        assertFalse(reset.onlineCard)
        assertEquals(mapOf("game-optimizer" to true, "system-monitor" to false), reset.pluginAutoClose)
    }

    @Test
    fun `Reset Plugins setzt nur die Plugin-Einstellung zurueck`() {
        val reset = resetSettingsArea(changedSettings, SettingsArea.PLUGINS)
        assertEquals(emptyMap<String, Boolean>(), reset.pluginAutoClose)
        assertEquals(ThemeMode.DARK, reset.themeMode)
        assertEquals(30, reset.refreshSeconds)
        assertEquals(UpdateInstallMethod.SHIZUKU, reset.updateInstallMethod)
        assertFalse(reset.onlineCard)
        assertEquals(1000, reset.historyLines)
    }

    @Test
    fun `Reset aller Bereiche ergibt die Standardwerte`() {
        var settings = changedSettings
        SettingsArea.entries.forEach { area ->
            settings = resetSettingsArea(settings, area)
        }
        assertEquals(AppSettings(), settings)
        // Jeder Bereich nennt genau seine Felder.
        assertEquals(
            listOf("theme_mode", "palette_mode", "accent_color", "tile_columns"),
            settingsAreaFields(SettingsArea.APPEARANCE),
        )
        assertEquals(listOf("mini_auto_start", "refresh_seconds"), settingsAreaFields(SettingsArea.CONTROL))
        assertEquals(listOf("history_lines"), settingsAreaFields(SettingsArea.HISTORY))
        assertEquals(listOf("plugin_auto_close"), settingsAreaFields(SettingsArea.PLUGINS))
        assertEquals(
            listOf("online_card", "live_downloads", "live_countdown", "live_warnings", "live_starting"),
            settingsAreaFields(SettingsArea.LIVE_CARD),
        )
        assertEquals(listOf("update_install_method"), settingsAreaFields(SettingsArea.UPDATES))
    }

    // -----------------------------------------------------------------------
    // G3 - Export
    // -----------------------------------------------------------------------

    @Test
    fun `Export schreibt Format Version und alle Einstellungen`() {
        val json = JSONObject(
            settingsExportJson(
                settings = changedSettings,
                modules = setOf("timer", "log"),
                exportedAt = "2026-11-24 10:00:00",
            )
        )
        assertEquals("pc-steuerung-settings", json.getString("format"))
        assertEquals(SETTINGS_EXPORT_FORMAT, json.getString("format"))
        assertEquals(1, json.getInt("version"))
        assertEquals(SETTINGS_EXPORT_VERSION, json.getInt("version"))
        assertEquals("2026-11-24 10:00:00", json.getString("exported_at"))

        val settings = json.getJSONObject("settings")
        assertEquals("dark", settings.getString("theme_mode"))
        assertEquals("one_ui", settings.getString("palette_mode"))
        assertEquals(30, settings.getInt("refresh_seconds"))
        assertEquals("shizuku", settings.getString("update_install_method"))
        assertFalse(settings.getBoolean("online_card"))
        assertFalse(settings.getBoolean("live_downloads"))
        assertFalse(settings.getBoolean("live_countdown"))
        assertFalse(settings.getBoolean("live_warnings"))
        assertFalse(settings.getBoolean("live_starting"))
        assertFalse(settings.getBoolean("mini_auto_start"))
        val pluginAutoCloseObj = settings.getJSONObject("plugin_auto_close")
        assertTrue(pluginAutoCloseObj.getBoolean("game-optimizer"))
        assertFalse(pluginAutoCloseObj.getBoolean("system-monitor"))
        assertEquals(1000, settings.getInt("history_lines"))
        assertEquals("error", settings.getString("accent_color"))
        assertEquals(3, settings.getInt("tile_columns"))

        val modules = json.getJSONArray("modules")
        assertEquals(listOf("log", "timer"), (0 until modules.length()).map { modules.getString(it) })
        assertFalse(json.has("profiles"))
    }

    @Test
    fun `Export enthaelt keine Profile oder Zugangsdaten`() {
        val text = settingsExportJson(
            settings = changedSettings,
            modules = emptySet(),
            exportedAt = "2026-11-24 10:00:00",
        )
        val json = JSONObject(text)
        // Profile sind nicht Teil der Sicherung; Zugangsdaten tauchen nirgends auf.
        assertFalse(json.has("profiles"))
        assertEquals(
            setOf("format", "version", "exported_at", "settings", "modules"),
            json.keys().asSequence().toSet(),
        )
        assertFalse(text.contains("pass"))
        assertFalse(text.contains("token"))
        assertFalse(text.contains("192.168.1"))
    }

    @Test
    fun `Export-Dateiname hat das Datum im Namen`() {
        assertEquals(
            "pc-steuerung-einstellungen-2026-11-24.json",
            settingsExportFileName(java.time.LocalDate.of(2026, 11, 24)),
        )
    }

    // -----------------------------------------------------------------------
    // G3 - Import
    // -----------------------------------------------------------------------

    private fun exportOf(
        settings: AppSettings = changedSettings,
        modules: Set<String> = setOf("log"),
    ): String = settingsExportJson(settings, modules, "2026-11-24 10:00:00")

    @Test
    fun `Import uebernimmt Einstellungen und Module`() {
        val result = parseSettingsImport(exportOf())
        assertTrue(result is SettingsImportResult.Ok)
        val ok = result as SettingsImportResult.Ok
        assertEquals(changedSettings, ok.settings)
        assertEquals(setOf("log"), ok.modules)
        assertFalse(ok.profilesIgnored)
    }

    @Test
    fun `Import ignoriert Profile aus alten Sicherungen`() {
        val body = """
            {
              "format": "pc-steuerung-settings",
              "version": 1,
              "settings": {"theme_mode": "light"},
              "modules": ["log"],
              "profiles": [
                {"name": "Wohnzimmer-PC", "host": "192.168.1.50", "port": "8080", "mac": "AA:BB:CC:DD:EE:FF"}
              ]
            }
        """.trimIndent()
        val ok = parseSettingsImport(body) as SettingsImportResult.Ok
        assertEquals(ThemeMode.LIGHT, ok.settings.themeMode)
        assertEquals(setOf("log"), ok.modules)
        assertTrue(ok.profilesIgnored)
    }

    @Test
    fun `Import ignoriert unbekannte Felder`() {
        val body = """
            {
              "format": "pc-steuerung-settings",
              "version": 1,
              "irgendwas": "egal",
              "settings": {
                "theme_mode": "light",
                "refresh_seconds": 10,
                "zukunft": true,
                "verschachtelt": {"a": 1}
              },
              "modules": ["timer", "unbekannt"]
            }
        """.trimIndent()
        val ok = parseSettingsImport(body) as SettingsImportResult.Ok
        assertEquals(ThemeMode.LIGHT, ok.settings.themeMode)
        assertEquals(10, ok.settings.refreshSeconds)
        // Nicht genannt = Standardwert, unbekannte Module bleiben erhalten.
        assertEquals(UpdateInstallMethod.SYSTEM, ok.settings.updateInstallMethod)
        assertTrue(ok.settings.miniAutoStart)
        assertEquals(PaletteMode.MATERIAL_YOU, ok.settings.paletteMode)
        assertEquals(setOf("timer", "unbekannt"), ok.modules)
        assertFalse(ok.profilesIgnored)
    }

    @Test
    fun `Import uebernimmt One UI als Palette unabhaengig von der Schreibweise`() {
        val body = """
            {
              "format": "pc-steuerung-settings",
              "version": 1,
              "settings": { "palette_mode": "one_ui" }
            }
        """.trimIndent()
        val ok = parseSettingsImport(body) as SettingsImportResult.Ok
        assertEquals(PaletteMode.ONE_UI, ok.settings.paletteMode)
        // Unbekannter Palettenname faellt auf den Standard zurueck.
        val bad = """
            {
              "format": "pc-steuerung-settings",
              "version": 1,
              "settings": { "palette_mode": "neon" }
            }
        """.trimIndent()
        val fallback = parseSettingsImport(bad) as SettingsImportResult.Ok
        assertEquals(PaletteMode.MATERIAL_YOU, fallback.settings.paletteMode)
    }

    @Test
    fun `Import ohne Felder ergibt die Standardwerte`() {
        val body = """{"format":"pc-steuerung-settings","version":1}"""
        val ok = parseSettingsImport(body) as SettingsImportResult.Ok
        assertEquals(AppSettings(), ok.settings)
        assertTrue(ok.modules.isEmpty())
        assertFalse(ok.profilesIgnored)
    }

    @Test
    fun `Import zieht ungueltige Werte auf die Standardwerte`() {
        val body = """
            {
              "format": "pc-steuerung-settings",
              "version": 1,
              "settings": {
                "theme_mode": "neon",
                "refresh_seconds": 7,
                "online_card": "quatsch",
                "history_lines": 200.0
              }
            }
        """.trimIndent()
        val ok = parseSettingsImport(body) as SettingsImportResult.Ok
        assertEquals(ThemeMode.SYSTEM, ok.settings.themeMode)
        assertEquals(5, ok.settings.refreshSeconds)
        assertTrue(ok.settings.onlineCard)
        assertEquals(200, ok.settings.historyLines)
    }

    @Test
    fun `Import lehnt fremden Inhalt ab`() {
        assertEquals(
            SettingsImportResult.Failed(SettingsImportError.INVALID_JSON),
            parseSettingsImport(""),
        )
        assertEquals(
            SettingsImportResult.Failed(SettingsImportError.INVALID_JSON),
            parseSettingsImport("{kaputt"),
        )
        assertEquals(
            SettingsImportResult.Failed(SettingsImportError.WRONG_FORMAT),
            parseSettingsImport("""{"format":"etwas-anderes","version":1}"""),
        )
        assertEquals(
            SettingsImportResult.Failed(SettingsImportError.WRONG_FORMAT),
            parseSettingsImport("""{"version":1,"settings":{}}"""),
        )
        assertEquals(
            SettingsImportResult.Failed(SettingsImportError.WRONG_VERSION),
            parseSettingsImport("""{"format":"pc-steuerung-settings","version":2}"""),
        )
    }

    // -----------------------------------------------------------------------
    // G4 - Plugin-Einstellungen aus dem Schema
    // -----------------------------------------------------------------------

    private val schemaBody = """
        {
          "id": "game-optimizer",
          "schema": [
            {"key": "refresh_s", "label": "Aktualisierung (s)", "type": "number",
             "default": 5, "min": 1, "max": 600},
            {"key": "mode", "label": "Modus", "type": "select",
             "default": "auto", "options": ["auto", "manuell"]},
            {"key": "notify", "label": "Benachrichtigen", "type": "switch", "default": true},
            {"key": "note", "label": "Notiz", "type": "text", "default": ""}
          ],
          "values": {"refresh_s": 15, "mode": "manuell"}
        }
    """.trimIndent()

    @Test
    fun `Plugin-Schema liest Typen Grenzen Optionen und Werte`() {
        val schema = parsePluginSettings(schemaBody)!!
        assertFalse(schema.isEmpty)
        assertEquals(
            listOf("refresh_s", "mode", "notify", "note"),
            schema.fields.map { it.key },
        )
        assertEquals(
            listOf(
                PluginSettingType.NUMBER,
                PluginSettingType.SELECT,
                PluginSettingType.SWITCH,
                PluginSettingType.TEXT,
            ),
            schema.fields.map { it.type },
        )
        val number = schema.fields[0]
        assertEquals("Aktualisierung (s)", number.label)
        assertEquals(1.0, number.min!!, 0.0)
        assertEquals(600.0, number.max!!, 0.0)
        assertEquals("5", number.defaultValue)
        assertEquals(listOf("auto", "manuell"), schema.fields[1].options)
        assertEquals("auto", schema.fields[1].defaultValue)
        assertEquals("true", schema.fields[2].defaultValue)
        // Werte aus der Antwort, fehlende Felder bleiben aussen vor.
        assertEquals(mapOf("refresh_s" to "15", "mode" to "manuell"), schema.values)
    }

    @Test
    fun `Plugin-Werte nehmen den Standardwert, wenn nichts gespeichert ist`() {
        val values = pluginSettingValues(parsePluginSettings(schemaBody)!!)
        assertEquals("15", values["refresh_s"])
        assertEquals("manuell", values["mode"])
        assertEquals("true", values["notify"])
        assertEquals("", values["note"])
    }

    @Test
    fun `Ohne Schema bleibt der Abschnitt aus`() {
        assertNull(parsePluginSettings(""))
        assertNull(parsePluginSettings("HTTP 404: {\"detail\":\"Not Found\"}"))
        assertNull(parsePluginSettings("{\"schema\": []}"))
        assertNull(parsePluginSettings("{kaputt"))
        // Unbekannter Typ wird uebersprungen, ohne das ganze Schema zu kippen.
        val schema = parsePluginSettings(
            """{"schema":[{"key":"farbe","label":"Farbe","type":"color"},
                        {"key":"note","label":"Notiz","type":"text"}]}"""
        )!!
        assertEquals(listOf("note"), schema.fields.map { it.key })
    }

    @Test
    fun `Zahlenfeld prueft Grenzen und Unsinn`() {
        val field = PluginSettingField(
            key = "refresh_s",
            label = "Aktualisierung (s)",
            type = PluginSettingType.NUMBER,
            defaultValue = "5",
            min = 1.0,
            max = 600.0,
        )
        assertNull(checkPluginNumber(field, "5"))
        assertNull(checkPluginNumber(field, " 1 "))
        assertNull(checkPluginNumber(field, "600"))
        assertNull(checkPluginNumber(field, "12,5"))
        assertEquals(PluginNumberError.TOO_SMALL, checkPluginNumber(field, "0"))
        assertEquals(PluginNumberError.TOO_SMALL, checkPluginNumber(field, "0,5"))
        assertEquals(PluginNumberError.TOO_LARGE, checkPluginNumber(field, "601"))
        assertEquals(PluginNumberError.NOT_A_NUMBER, checkPluginNumber(field, "abc"))
        assertEquals(PluginNumberError.EMPTY, checkPluginNumber(field, "   "))
        // Ohne Grenzen ist jede Zahl in Ordnung.
        val open = field.copy(min = null, max = null)
        assertNull(checkPluginNumber(open, "999999"))
    }

    @Test
    fun `Plugin-Speichern schickt echte JSON-Typen`() {
        val schema = parsePluginSettings(schemaBody)!!
        val body = pluginSettingsBody(
            schema,
            mapOf("refresh_s" to "15", "mode" to "manuell", "notify" to "true", "note" to "Test"),
        )
        val values = JSONObject(body).getJSONObject("values")
        assertEquals(15, values.getInt("refresh_s"))
        assertEquals("manuell", values.getString("mode"))
        assertTrue(values.getBoolean("notify"))
        assertEquals("Test", values.getString("note"))
    }

    @Test
    fun `Antwort des Speicherns wird gelesen`() {
        val saved = parsePluginSettingsSave(
            """{"ok": true, "values": {"refresh_s": 15, "notify": true, "mode": "manuell"}}"""
        )
        assertEquals(
            PluginSettingsSave.Saved(
                mapOf("refresh_s" to "15", "notify" to "true", "mode" to "manuell")
            ),
            saved,
        )
        // Fehlerantworten behalten Code und deutschen Text des Agenten.
        assertEquals(
            PluginSettingsSave.Rejected(422, "Wert fuer 'Modus' (mode) ist ungueltig"),
            parsePluginSettingsSave(
                """HTTP 422: {"detail":"Wert fuer 'Modus' (mode) ist ungueltig"}"""
            ),
        )
        assertEquals(
            PluginSettingsSave.Rejected(400, "Unbekannter Einstellungsschluessel 'x'"),
            parsePluginSettingsSave(
                """HTTP 400: {"detail":"Unbekannter Einstellungsschluessel 'x'"}"""
            ),
        )
        assertEquals(PluginSettingsSave.Rejected(null, ""), parsePluginSettingsSave("kaputt"))
    }

    // -----------------------------------------------------------------------
    // G5 - Polygon-Palette: Speichern/Laden, Debug-Laufzeit-Default, Export/Import
    // -----------------------------------------------------------------------

    private val polygonSettings = changedSettings.copy(paletteMode = PaletteMode.POLYGON)

    @Test
    fun `Speichern und Laden erhaelt Polygon`() {
        val prefs = InMemoryPrefs()
        AppSettingsStore.save(prefs, polygonSettings)
        assertEquals("POLYGON", prefs.getString("palette_mode", null))
        assertEquals(polygonSettings, AppSettingsStore.load(prefs, debuggable = false))
        // Auch im Debug-Build gilt nach dem Speichern der gespeicherte Wert.
        assertEquals(polygonSettings, AppSettingsStore.load(prefs, debuggable = true))
    }

    @Test
    fun `Debug-Build nutzt Material 3 Expressive ohne gespeicherte Palette`() {
        val prefs = InMemoryPrefs()
        val first = AppSettingsStore.load(prefs, debuggable = true)
        assertEquals(PaletteMode.MATERIAL_YOU, first.paletteMode)
        // Der Default wird nicht gespeichert: kein Schreiben in die Release-Prefs.
        assertFalse(prefs.contains("palette_mode"))
        assertFalse(prefs.contains("polygon_preview_default"))
        assertTrue(prefs.all.isEmpty())
        // Auch beim zweiten Laden bleibt es beim Laufzeit-Default, ohne zu schreiben.
        assertEquals(PaletteMode.MATERIAL_YOU, AppSettingsStore.load(prefs, debuggable = true).paletteMode)
        assertFalse(prefs.contains("palette_mode"))
    }

    @Test
    fun `Debug-Build respektiert gespeicherte Palette`() {
        val oneUi = InMemoryPrefs()
        // Bestehende Auswahl vor dem Update: One UI gewinnt auch im Debug-Build.
        AppSettingsStore.save(oneUi, changedSettings)
        assertEquals(PaletteMode.ONE_UI, AppSettingsStore.load(oneUi, debuggable = true).paletteMode)
        assertEquals("ONE_UI", oneUi.getString("palette_mode", null))

        val materialYou = InMemoryPrefs()
        materialYou.edit().putString("palette_mode", PaletteMode.MATERIAL_YOU.name).apply()
        assertEquals(PaletteMode.MATERIAL_YOU, AppSettingsStore.load(materialYou, debuggable = true).paletteMode)
        assertEquals("MATERIAL_YOU", materialYou.getString("palette_mode", null))

        // Nutzer wechselt im Debug-Build auf One UI: bleibt gespeichert erhalten.
        val prefs = InMemoryPrefs()
        val first = AppSettingsStore.load(prefs, debuggable = true)
        AppSettingsStore.save(prefs, first.copy(paletteMode = PaletteMode.ONE_UI))
        assertEquals(PaletteMode.ONE_UI, AppSettingsStore.load(prefs, debuggable = true).paletteMode)
    }

    @Test
    fun `Release-Build nutzt ohne gespeicherte Palette Material You`() {
        val prefs = InMemoryPrefs()
        assertEquals(PaletteMode.MATERIAL_YOU, AppSettingsStore.load(prefs, debuggable = false).paletteMode)
        assertFalse(prefs.contains("polygon_preview_default"))
        assertNull(prefs.getString("palette_mode", null))
        assertTrue(prefs.all.isEmpty())
        // Gespeichertes One UI bleibt im Release-Build unveraendert.
        AppSettingsStore.save(prefs, changedSettings)
        assertEquals(PaletteMode.ONE_UI, AppSettingsStore.load(prefs, debuggable = false).paletteMode)
    }

    @Test
    fun `Unbekannter Palettenname faellt beim Laden auf Material You zurueck`() {
        val prefs = InMemoryPrefs()
        prefs.edit().putString("palette_mode", "neon").apply()
        // Ein gespeicherter (auch ungueltiger) Wert vorhanden: kein Debug-Default,
        // unbekannter Name -> Standard in Debug und Release.
        assertEquals(PaletteMode.MATERIAL_YOU, AppSettingsStore.load(prefs, debuggable = true).paletteMode)
        assertEquals(PaletteMode.MATERIAL_YOU, AppSettingsStore.load(prefs, debuggable = false).paletteMode)
        assertEquals("neon", prefs.getString("palette_mode", null))
    }

    @Test
    fun `Export und Import uebernehmen Polygon`() {
        val json = JSONObject(exportOf(settings = polygonSettings))
        assertEquals("polygon", json.getJSONObject("settings").getString("palette_mode"))
        val ok = parseSettingsImport(exportOf(settings = polygonSettings)) as SettingsImportResult.Ok
        assertEquals(PaletteMode.POLYGON, ok.settings.paletteMode)
        // Schreibweise egal, unbekannter Name faellt weiter auf Material You.
        fun importPalette(name: String): PaletteMode =
            (parseSettingsImport(
                """{"format":"pc-steuerung-settings","version":1,"settings":{"palette_mode":"$name"}}"""
            ) as SettingsImportResult.Ok).settings.paletteMode
        assertEquals(PaletteMode.POLYGON, importPalette("Polygon"))
        assertEquals(PaletteMode.MATERIAL_YOU, importPalette("neon"))
    }
}

/** Kleine In-Memory-Arbeitskopie fuer AppSettingsStore ohne Android-Rahmen. */
private class InMemoryPrefs : SharedPreferences {
    private val values = mutableMapOf<String, Any?>()

    override fun getAll(): MutableMap<String, *> = values.toMutableMap()
    override fun getString(key: String?, defValue: String?): String? = values[key] as? String ?: defValue
    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String?, defValues: Set<String>?): Set<String>? =
        (values[key] as? Set<String>) ?: defValues
    override fun getInt(key: String?, defValue: Int): Int = values[key] as? Int ?: defValue
    override fun getLong(key: String?, defValue: Long): Long = values[key] as? Long ?: defValue
    override fun getFloat(key: String?, defValue: Float): Float = values[key] as? Float ?: defValue
    override fun getBoolean(key: String?, defValue: Boolean): Boolean = values[key] as? Boolean ?: defValue
    override fun contains(key: String?): Boolean = values.containsKey(key)
    override fun edit(): SharedPreferences.Editor = InMemoryEditor()
    override fun registerOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?,
    ) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?,
    ) = Unit

    private inner class InMemoryEditor : SharedPreferences.Editor {
        private val updates = mutableMapOf<String, Any?>()
        private val removals = mutableSetOf<String>()
        private var clearAll = false

        override fun putString(key: String?, value: String?): SharedPreferences.Editor = apply {
            if (key != null) updates[key] = value
        }

        override fun putStringSet(key: String?, values: Set<String>?): SharedPreferences.Editor = apply {
            if (key != null) updates[key] = values?.toSet()
        }

        override fun putInt(key: String?, value: Int): SharedPreferences.Editor = apply {
            if (key != null) updates[key] = value
        }

        override fun putLong(key: String?, value: Long): SharedPreferences.Editor = apply {
            if (key != null) updates[key] = value
        }

        override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = apply {
            if (key != null) updates[key] = value
        }

        override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = apply {
            if (key != null) updates[key] = value
        }

        override fun remove(key: String?): SharedPreferences.Editor = apply {
            if (key != null) removals.add(key)
        }

        override fun clear(): SharedPreferences.Editor = apply { clearAll = true }

        override fun commit(): Boolean {
            apply()
            return true
        }

        override fun apply() {
            if (clearAll) values.clear()
            removals.forEach { values.remove(it) }
            updates.forEach { (key, value) ->
                if (value == null) values.remove(key) else values[key] = value
            }
        }
    }
}

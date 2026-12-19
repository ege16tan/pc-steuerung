package com.example.pcsteuerung

import android.content.Context
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.lang.reflect.Type

/** Darstellung: der Systemeinstellung folgen oder fest hell/dunkel. */
enum class ThemeMode { SYSTEM, LIGHT, DARK }
/**
 * Theme-Palette ("Design-Stil"), unabhaengig vom Hell/Dunkel-Modus:
 * MATERIAL_YOU = dynamische Systemfarben ab Android 12 (sonst M3-Basis),
 * ONE_UI = festes, ruhiges Farbschema im One-UI-Stil (keine Samsung-Assets),
 * POLYGON = experimentelle Vorschau mit dunklem Polygon-Verlauf, blauen
 * Akzenten und fein umrandeten Karten (im Debug-Build einmalig voreingestellt).
 */
enum class PaletteMode { MATERIAL_YOU, ONE_UI, POLYGON }
enum class UpdateInstallMethod { SYSTEM, SHIZUKU }
enum class AccentColor { PRIMARY, SECONDARY, TERTIARY, ERROR, SURFACE }
/** Akzentfarbe fuer die UI (fester Material-Palette-Katalog). */
val ACCENT_COLOR_DEFAULT = AccentColor.PRIMARY

/**
 * Kleine UI-Einstellungen, die fuer alle PC-Profile gelten.
 * Getrennt von den Profilen, weil sie nichts mit der Verbindung zu tun haben.
 */
data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    /** Farbschema/Design-Stil: Material You (dynamisch) oder One UI (statisch). */
    val paletteMode: PaletteMode = PaletteMode.MATERIAL_YOU,
    val refreshSeconds: Int = 5,
    val updateInstallMethod: UpdateInstallMethod = UpdateInstallMethod.SYSTEM,
    /** Dauerkarte in der Statusleiste ("PC ist an" mit zwei Knoepfen). */
    val onlineCard: Boolean = true,
    /** Live-Benachrichtigungen: Steam-Downloads. */
    val liveDownloads: Boolean = true,
    /** Live-Benachrichtigungen: Shutdown-Countdown. */
    val liveCountdown: Boolean = true,
    /** Live-Benachrichtigungen: Warnungen. */
    val liveWarnings: Boolean = true,
    /** Live-Benachrichtigungen: Startphase. */
    val liveStarting: Boolean = true,
    /**
     * Plugin-Detailseite nach einem erfolgreichen Start automatisch schliessen
     * (zurueck zur Uebersicht). Default aus = "Manager offen lassen".
     * Pro Plugin-ID speicherbar.
     */
    val pluginAutoClose: Map<String, Boolean> = emptyMap(),
    /**
     * Aufbewahrung im Verlauf: Anzahl der Zeilen, die die App aus dem Log des
     * Agenten laedt (`GET /log?lines=`). Auswahl 200/500/1000, Default 200.
     */
    val historyLines: Int = HISTORY_LINES_DEFAULT,
    /** Akzentfarbe fuer die UI (fester Material-Palette-Katalog). */
    val accentColor: AccentColor = ACCENT_COLOR_DEFAULT,
    /** Kachelanzahl in der Home-Ansicht: 2 oder 3. */
    val tileColumns: Int = 2,
    /**
     * Service automatisch starten, wenn die App geoeffnet wird und der
     * Mini-Agent erreichbar ist, aber der Service aus ist.
     */
    val miniAutoStart: Boolean = true,
)

object AppSettingsStore {

    private const val PREFS = "settings"
    private const val KEY_THEME = "theme_mode"
    private const val KEY_PALETTE = "palette_mode"
    /** Einmal-Marker fuer die Polygon-Vorschau im Debug-Build. */
    private const val KEY_POLYGON_PREVIEW_DEFAULT = "polygon_preview_default"
    private const val KEY_REFRESH = "refresh_seconds"
    private const val KEY_UPDATE_INSTALL_METHOD = "update_install_method"
    private const val KEY_ONLINE_CARD = "online_card"
    private const val KEY_LIVE_DOWNLOADS = "live_downloads"
    private const val KEY_LIVE_COUNTDOWN = "live_countdown"
    private const val KEY_LIVE_WARNINGS = "live_warnings"
    private const val KEY_LIVE_STARTING = "live_starting"
    private const val KEY_PLUGIN_AUTO_CLOSE = "plugin_auto_close_map"
    private const val LEGACY_KEY_PLUGIN_AUTO_CLOSE = "plugin_auto_close"
    private const val KEY_HISTORY_LINES = "history_lines"
    private const val KEY_ACCENT_COLOR = "accent_color"
    private const val KEY_TILE_COLUMNS = "tile_columns"
    private const val KEY_MINI_AUTO_START = "mini_auto_start"

    /** Erlaubte Abstaende fuer die Status-Abfrage (Sekunden). */
    val REFRESH_CHOICES = listOf(2, 5, 10, 30)

    private val gson = Gson()
    private val mapType: Type = object : TypeToken<Map<String, Boolean>>() {}.type

    fun load(context: Context): AppSettings {
        val debuggable =
            (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        return load(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE), debuggable)
    }

    /**
     * Liest die Einstellungen aus [prefs]. Sichtbar fuer Unit-Tests, die ohne
     * Android-Rahmen mit einer eigenen SharedPreferences-Arbeitskopie laufen.
     *
     * Im Debug-Build wird die Polygon-Vorschau genau einmal voreingestellt:
     * Fehlt der Marker, wird er gesetzt und POLYGON gespeichert. Danach gilt
     * wieder der gespeicherte Wert, damit der Nutzer umschalten kann.
     * Release-Builds (nicht debuggable) bleiben unveraendert.
     */
    internal fun load(prefs: SharedPreferences, debuggable: Boolean): AppSettings {
        val theme = prefs.getString(KEY_THEME, null)
            ?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() }
            ?: ThemeMode.SYSTEM
        var palette = prefs.getString(KEY_PALETTE, null)
            ?.let { runCatching { PaletteMode.valueOf(it) }.getOrNull() }
        if (debuggable && !prefs.contains(KEY_POLYGON_PREVIEW_DEFAULT)) {
            palette = PaletteMode.POLYGON
            prefs.edit()
                .putBoolean(KEY_POLYGON_PREVIEW_DEFAULT, true)
                .putString(KEY_PALETTE, PaletteMode.POLYGON.name)
                .apply()
        }
        val paletteSafe = palette ?: PaletteMode.MATERIAL_YOU
        val saved = prefs.getInt(KEY_REFRESH, 5)
        val refresh = if (saved in REFRESH_CHOICES) saved else 5
        val installMethod = prefs.getString(KEY_UPDATE_INSTALL_METHOD, null)
            ?.let { runCatching { UpdateInstallMethod.valueOf(it) }.getOrNull() }
            ?: UpdateInstallMethod.SYSTEM
        val autoCloseJson = prefs.getString(KEY_PLUGIN_AUTO_CLOSE, null)
        val pluginAutoClose: Map<String, Boolean> = if (autoCloseJson != null) {
            runCatching<Map<String, Boolean>> { gson.fromJson(autoCloseJson, mapType) }.getOrDefault(emptyMap())
        } else if (prefs.contains(LEGACY_KEY_PLUGIN_AUTO_CLOSE)) {
            // Migration vom alten Einzel-Schalter: "*" gilt als Standard fuer alle Plugins
            // und wird sofort dauerhaft gespeichert (der alte Schluessel entfaellt).
            val migrated: Map<String, Boolean> =
                if (prefs.getBoolean(LEGACY_KEY_PLUGIN_AUTO_CLOSE, false)) mapOf("*" to true) else emptyMap()
            prefs.edit()
                .putString(KEY_PLUGIN_AUTO_CLOSE, gson.toJson(migrated))
                .remove(LEGACY_KEY_PLUGIN_AUTO_CLOSE)
                .apply()
            migrated
        } else {
            emptyMap()
        }
        val accentColor = prefs.getString(KEY_ACCENT_COLOR, null)
            ?.let { runCatching { AccentColor.valueOf(it) }.getOrNull() }
            ?: ACCENT_COLOR_DEFAULT
        val tileColumns = prefs.getInt(KEY_TILE_COLUMNS, 2)
        val tileColumnsSafe = if (tileColumns in listOf(2, 3)) tileColumns else 2
        return AppSettings(
            themeMode = theme,
            paletteMode = paletteSafe,
            refreshSeconds = refresh,
            updateInstallMethod = installMethod,
            onlineCard = prefs.getBoolean(KEY_ONLINE_CARD, true),
            liveDownloads = prefs.getBoolean(KEY_LIVE_DOWNLOADS, true),
            liveCountdown = prefs.getBoolean(KEY_LIVE_COUNTDOWN, true),
            liveWarnings = prefs.getBoolean(KEY_LIVE_WARNINGS, true),
            liveStarting = prefs.getBoolean(KEY_LIVE_STARTING, true),
            pluginAutoClose = pluginAutoClose,
            historyLines = decodeHistoryLines(prefs.getString(KEY_HISTORY_LINES, null)),
            accentColor = accentColor,
            tileColumns = tileColumnsSafe,
            miniAutoStart = prefs.getBoolean(KEY_MINI_AUTO_START, true),
        )
    }

    fun save(context: Context, settings: AppSettings) {
        save(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE), settings)
    }

    /** Sichtbar fuer Unit-Tests (siehe [load] ohne Context). */
    internal fun save(prefs: SharedPreferences, settings: AppSettings) {
        prefs.edit()
            .putString(KEY_THEME, settings.themeMode.name)
            .putString(KEY_PALETTE, settings.paletteMode.name)
            .putInt(KEY_REFRESH, settings.refreshSeconds)
            .putString(KEY_UPDATE_INSTALL_METHOD, settings.updateInstallMethod.name)
            .putBoolean(KEY_ONLINE_CARD, settings.onlineCard)
            .putBoolean(KEY_LIVE_DOWNLOADS, settings.liveDownloads)
            .putBoolean(KEY_LIVE_COUNTDOWN, settings.liveCountdown)
            .putBoolean(KEY_LIVE_WARNINGS, settings.liveWarnings)
            .putBoolean(KEY_LIVE_STARTING, settings.liveStarting)
            .putString(KEY_PLUGIN_AUTO_CLOSE, gson.toJson(settings.pluginAutoClose))
            .putString(KEY_HISTORY_LINES, encodeHistoryLines(settings.historyLines))
            .putString(KEY_ACCENT_COLOR, settings.accentColor.name)
            .putInt(KEY_TILE_COLUMNS, settings.tileColumns)
            .putBoolean(KEY_MINI_AUTO_START, settings.miniAutoStart)
            .apply()
    }
}

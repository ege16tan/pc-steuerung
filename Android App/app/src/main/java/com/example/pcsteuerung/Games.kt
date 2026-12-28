package com.example.pcsteuerung

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Spiele-Optimierung des Agenten: Spiele-Liste und Konfiguration.
 *
 * Vertrag (Kurzform), wie ihn `PC Agent Rust/src/games.rs` liefert:
 *  GET  /games       -> {"scanned_at":"2026-01-01 10:00:00",
 *                        "games":[{"name":"...","exe":"D:\\...","source":"Steam",
 *                                  "running":false,"hidden":false,"appid":108710}]}
 *  POST /games/scan  -> sucht neu (Antwort wird nicht ausgewertet)
 *  GET  /game-config -> {"kill_list":["Discord.exe"],"scan_paths":[],"auto":false,
 *                        "hidden":["D:\\..."],
 *                        "custom":[{"name":"...","exe":"...","source":"manuell"}],
 *                        "game_profiles":{"d:\\steam\\...\\game.exe":{
 *                          "power_plan":"high","close_apps":true,
 *                          "clean_memory":true,"boost_game":true}}}
 *  POST /game-config <- derselbe Koerper (immer der komplette Zustand)
 *
 * Gelesen wird bewusst tolerant (`optJSON*`): fehlende Felder, ein leerer Body
 * oder ein alter Agent ohne `hidden` duerfen nicht zu Fehlern fuehren. Weil
 * `hidden` im Vertrag neu ist, rechnet [isHiddenGame] das Kennzeichen zusaetzlich
 * aus der Konfiguration nach - Ausblenden wirkt damit auch dann, wenn die
 * Spiele-Antwort das Feld noch nicht enthaelt. `appid` (Steam-App-ID) ist
 * ebenfalls optional; fehlt sie (alter Agent), werden Metadaten ueber den
 * Namen gesucht.
 */

/** Quelle fuer manuell in der App hinzugefuegte Spiele (wie im Agenten). */
const val GAME_SOURCE_MANUAL = "manuell"

/** Ein Eintrag der Spiele-Liste: gescannt oder manuell hinzugefuegt. */
data class GameEntry(
    val name: String = "",
    val exe: String = "",
    val source: String = "",
    val running: Boolean = false,
    val hidden: Boolean = false,
    /** Steam-App-ID aus dem Agenten-Scan; 0 = unbekannt (alter Agent/manuell). */
    val appId: Int = 0,
) {
    /** Manuell hinzugefuegt (darf in der App auch wieder geloescht werden). */
    val isManual: Boolean get() = source.equals(GAME_SOURCE_MANUAL, ignoreCase = true)
}

/** Kompletter Zustand von `GET/POST /game-config`. */
data class GameConfig(
    val killList: List<String> = emptyList(),
    val scanPaths: List<String> = emptyList(),
    val auto: Boolean = false,
    val hidden: List<String> = emptyList(),
    val custom: List<GameEntry> = emptyList(),
    /** Spiel-Einstellungen je EXE-Pfad ([gamePathKey]); leer = Standard. */
    val gameProfiles: Map<String, GameProfile> = emptyMap(),
)

internal data class GameBrowseEntry(val name: String, val path: String, val directory: Boolean, val exe: String?)

internal data class GameBrowseResult(
    val roots: List<String>,
    val entries: List<GameBrowseEntry>,
    val truncated: Boolean,
)

internal fun parseGameBrowse(body: String): GameBrowseResult {
    val json = JSONObject(body)
    val entries = json.getJSONArray("entries")
    return GameBrowseResult(
        roots = json.getJSONArray("roots").gameTexts(),
        entries = List(entries.length()) { index ->
            val entry = entries.getJSONObject(index)
            GameBrowseEntry(
                name = entry.getString("name"),
                path = entry.getString("path"),
                directory = entry.getBoolean("directory"),
                exe = if (entry.isNull("exe")) null else entry.getString("exe"),
            )
        },
        truncated = json.getBoolean("truncated"),
    )
}

/** Erlaubte Energieplaene fuer ein Spiel-Profil. */
val GAME_PROFILE_PLANS: List<String> = listOf("high", "balanced", "saver")

/**
 * Einstellungen nur fuer ein einzelnes Spiel (nicht global). Der Agent wendet
 * sie beim Start von `game-optimizer` fuer genau dieses Spiel an.
 */
data class GameProfile(
    val powerPlan: String = "high",
    val closeApps: Boolean = true,
    val cleanMemory: Boolean = true,
    val boostGame: Boolean = true,
)

/** Profil eines Spiels: gespeicherter Eintrag oder die Standardwerte. */
fun profileForGame(config: GameConfig, game: GameEntry): GameProfile =
    config.gameProfiles[gamePathKey(game.exe)] ?: GameProfile()

/** Profil fuer genau dieses Spiel setzen; andere Spiele bleiben unveraendert. */
fun withGameProfile(config: GameConfig, game: GameEntry, profile: GameProfile): GameConfig {
    val key = gamePathKey(game.exe)
    if (key.isEmpty()) return config
    val clean = profile.copy(
        powerPlan = profile.powerPlan.takeIf { it in GAME_PROFILE_PLANS } ?: "high",
    )
    return config.copy(gameProfiles = config.gameProfiles + (key to clean))
}

// ---------------------------------------------------------------------------
// JSON-Hilfen (tolerant, Datei-privat wie in Plugins.kt/Sensors.kt)
// ---------------------------------------------------------------------------

private fun JSONArray.gameTexts(): List<String> =
    (0 until length()).mapNotNull { index -> opt(index)?.toString()?.trim() }
        .filter { it.isNotEmpty() }

private fun JSONObject.gameTexts(name: String): List<String> =
    optJSONArray(name)?.gameTexts().orEmpty()

private fun JSONObject.gameText(name: String, fallback: String = ""): String {
    val value = optString(name, fallback)
    return if (value.isNullOrBlank()) fallback else value
}

/** Ein Objekt aus `games`/`custom` in ein [GameEntry] umwandeln. */
private fun JSONObject.toGameEntry(): GameEntry = GameEntry(
    name = gameText("name"),
    exe = gameText("exe"),
    source = gameText("source"),
    running = optBoolean("running", false),
    hidden = optBoolean("hidden", false),
    appId = optInt("appid", 0),
)

private fun JSONArray.gameEntries(): List<GameEntry> =
    (0 until length()).mapNotNull { index -> optJSONObject(index)?.toGameEntry() }
        .filter { it.name.isNotBlank() || it.exe.isNotBlank() }

// ---------------------------------------------------------------------------
// Parser
// ---------------------------------------------------------------------------

/**
 * Antwort von `GET /games` auswerten. Akzeptiert auch eine reine Liste
 * (`[{...}]`) und liefert bei HTTP-Fehlern oder kaputtem JSON eine leere Liste.
 */
fun parseGames(body: String): List<GameEntry> {
    if (body.startsWith("HTTP ")) return emptyList()
    return runCatching {
        val text = body.trim()
        val array = if (text.startsWith("[")) {
            JSONArray(text)
        } else {
            JSONObject(text).optJSONArray("games")
        }
        array?.gameEntries().orEmpty()
    }.getOrDefault(emptyList())
}

/**
 * Antwort von `GET /game-config` auswerten. Fehlende Felder werden zu leeren
 * Listen bzw. `false`; ein HTTP-Fehler oder kaputtes JSON ergibt `null`
 * (die Seite zeigt dann einen Hinweis statt Fantasiewerten).
 */
fun parseGameConfig(body: String): GameConfig? {
    if (body.startsWith("HTTP ")) return null
    return runCatching {
        val json = JSONObject(body.trim())
        GameConfig(
            killList = json.optJSONArray("kill_list")?.let { list ->
                (0 until list.length()).mapNotNull { list.opt(it) as? String }
            }.orEmpty(),
            scanPaths = json.gameTexts("scan_paths"),
            auto = json.optBoolean("auto", false),
            hidden = json.gameTexts("hidden"),
            custom = json.optJSONArray("custom")?.gameEntries().orEmpty(),
            gameProfiles = json.optJSONObject("game_profiles")?.let { profiles ->
                val out = LinkedHashMap<String, GameProfile>()
                val keys = profiles.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val item = profiles.optJSONObject(key) ?: continue
                    if (key.isBlank()) continue
                    out[key] = GameProfile(
                        powerPlan = item.optString("power_plan", "high")
                            .takeIf { it in GAME_PROFILE_PLANS } ?: "high",
                        closeApps = item.optBoolean("close_apps", true),
                        cleanMemory = item.optBoolean("clean_memory", true),
                        boostGame = item.optBoolean("boost_game", true),
                    )
                }
                out
            }.orEmpty(),
        )
    }.getOrNull()
}

/** Kompletten Zustand als JSON fuer `POST /game-config` schreiben. */
fun gameConfigJson(config: GameConfig): String {
    val custom = JSONArray()
    config.custom.forEach { game ->
        custom.put(
            JSONObject()
                .put("name", game.name)
                .put("exe", game.exe)
                .put("source", game.source.ifBlank { GAME_SOURCE_MANUAL })
        )
    }
    val profiles = JSONObject()
    config.gameProfiles.forEach { (key, profile) ->
        profiles.put(
            key,
            JSONObject()
                .put("power_plan", profile.powerPlan)
                .put("close_apps", profile.closeApps)
                .put("clean_memory", profile.cleanMemory)
                .put("boost_game", profile.boostGame)
        )
    }
    return JSONObject()
        .put("kill_list", JSONArray(config.killList))
        .put("scan_paths", JSONArray(config.scanPaths))
        .put("auto", config.auto)
        .put("hidden", JSONArray(config.hidden))
        .put("custom", custom)
        .put("game_profiles", profiles)
        .toString()
}

// ---------------------------------------------------------------------------
// Reine Hilfsfunktionen fuer die Oberflaeche (Ausblenden, manuelle Spiele)
// ---------------------------------------------------------------------------

/** Vergleichsschluessel eines EXE-Pfads: getrimmt, `\` und `/` gleich, klein. */
fun gamePathKey(exe: String): String = exe.trim().replace('/', '\\').lowercase()

/** Vergleichsschluessel eines Anzeigenamens: getrimmt, klein. */
fun gameNameKey(name: String): String = name.trim().lowercase()

/** Passt ein Eintrag der Ausblende-Liste (Pfad **oder** Name) zu diesem Spiel? */
private fun hiddenEntryMatches(entry: String, pathKey: String, nameKey: String): Boolean {
    val entryPath = gamePathKey(entry)
    val entryName = gameNameKey(entry)
    if (entryPath.isEmpty() && entryName.isEmpty()) return false
    return (pathKey.isNotEmpty() && entryPath == pathKey) ||
        (nameKey.isNotEmpty() && entryName == nameKey)
}

/** Ist das Spiel ausgeblendet (Kennzeichen der Liste **oder** `hidden` der Konfiguration)? */
fun isHiddenGame(game: GameEntry, hidden: List<String>): Boolean {
    if (game.hidden) return true
    val pathKey = gamePathKey(game.exe)
    val nameKey = gameNameKey(game.name)
    return hidden.any { entry -> hiddenEntryMatches(entry, pathKey, nameKey) }
}

/** Eintrag, der beim Ausblenden in `hidden` landet: EXE-Pfad, sonst der Name. */
fun hiddenEntryFor(game: GameEntry): String = game.exe.trim().ifBlank { game.name.trim() }

/**
 * Ausblenden/Einblenden umschalten und das **neue** `hidden`-Array liefern.
 *
 * [hide] = true haengt den Pfad an (falls nicht schon vorhanden), [hide] = false
 * entfernt alle passenden Eintraege (Pfad- oder Namensvergleich). Die uebergebene
 * Liste bleibt unveraendert.
 */
fun withHidden(hidden: List<String>, game: GameEntry, hide: Boolean): List<String> {
    val pathKey = gamePathKey(game.exe)
    val nameKey = gameNameKey(game.name)
    val rest = hidden.filterNot { entry -> hiddenEntryMatches(entry, pathKey, nameKey) }
    if (!hide) return rest
    val entry = hiddenEntryFor(game)
    return if (entry.isEmpty()) rest else rest + entry
}

/** Gescannte Spiele plus manuelle Eintraege; doppelte Pfade fallen weg. */
fun mergeCustomGames(games: List<GameEntry>, custom: List<GameEntry>): List<GameEntry> {
    val merged = games.toMutableList()
    val seen = games.map { gamePathKey(it.exe) }.filter { it.isNotEmpty() }.toMutableSet()
    custom.forEach { game ->
        val key = gamePathKey(game.exe)
        if (key.isEmpty() || seen.add(key)) {
            merged.add(game.copy(source = game.source.ifBlank { GAME_SOURCE_MANUAL }))
        }
    }
    return merged
}

/** Manuelles Spiel aufnehmen (gleicher Pfad wird ersetzt, nicht doppelt). */
fun withCustomGame(config: GameConfig, game: GameEntry): GameConfig {
    val key = gamePathKey(game.exe)
    val rest = config.custom.filterNot { existing ->
        key.isNotEmpty() && gamePathKey(existing.exe) == key
    }
    return config.copy(
        custom = rest + game.copy(source = game.source.ifBlank { GAME_SOURCE_MANUAL })
    )
}

/** Manuelles Spiel entfernen (Vergleich ueber den EXE-Pfad, sonst den Namen). */
fun withoutCustomGame(config: GameConfig, game: GameEntry): GameConfig {
    val pathKey = gamePathKey(game.exe)
    val nameKey = gameNameKey(game.name)
    val rest = config.custom.filterNot { existing ->
        if (pathKey.isNotEmpty()) {
            gamePathKey(existing.exe) == pathKey
        } else {
            gameNameKey(existing.name) == nameKey
        }
    }
    return config.copy(custom = rest)
}

/**
 * Kill-Liste aendern: [present] = true nimmt [name] auf (ohne Doppelte, die
 * vorhandene Schreibweise bleibt erhalten), `false` entfernt ihn. Der Vergleich
 * ignoriert Gross-/Kleinschreibung.
 */
fun withKillEntry(killList: List<String>, name: String, present: Boolean): List<String> {
    val entry = name.trim()
    if (entry.isEmpty()) return killList
    val exists = killList.any { it.equals(entry, ignoreCase = true) }
    if (present) return if (exists) killList else killList + entry
    return killList.filterNot { it.equals(entry, ignoreCase = true) }
}

// ---------------------------------------------------------------------------
// RAM-Bereinigung: Ergebnis von `POST /clean-memory`
// ---------------------------------------------------------------------------

/** Vorher/Nachher-Belegung aus `POST /clean-memory` (in MB). */
data class MemoryCleanResult(
    val beforeUsedMb: Long,
    val afterUsedMb: Long,
    val freedMb: Long,
)

/**
 * Antwort von `POST /clean-memory` auswerten. Der Wert `freed_mb` kommt vom
 * Agenten; aeltere Agenten ohne dieses Feld werden aus vorher/nachher gerechnet.
 */
fun parseMemoryCleanResult(body: String): MemoryCleanResult? {
    if (body.startsWith("HTTP ")) return null
    return runCatching {
        val json = JSONObject(body.trim())
        val before = json.optLong("before_used_mb", -1L)
        val after = json.optLong("used_mb", -1L)
        if (before < 0 || after < 0) return@runCatching null
        val freed = if (json.has("freed_mb")) {
            json.optLong("freed_mb", 0L)
        } else {
            (before - after).coerceAtLeast(0L)
        }
        MemoryCleanResult(before, after, freed.coerceAtLeast(0L))
    }.getOrNull()
}

/** RAM-Menge deutsch formatieren: unter 1 GB in MB, sonst in GB mit Komma. */
fun formatMemoryMb(mb: Long): String =
    if (mb >= 1024) String.format(Locale.GERMANY, "%.1f GB", mb / 1024.0) else "$mb MB"

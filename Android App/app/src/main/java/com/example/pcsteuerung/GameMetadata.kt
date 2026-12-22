package com.example.pcsteuerung

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

/**
 * Oeffentliche Spieldaten fuer die Cover-Ansicht der Spiele-Optimierung.
 *
 * Quelle ist der kostenlose Steam-Store-Endpunkt (kein Key, kein Login):
 *  - storesearch?term=...        -> Trefferliste (App-ID zum Namen)
 *  - appdetails?appids=...&l=german -> Beschreibung, Genres, Entwickler, ...
 *  - shared.cloudflare.steamstatic.com/.../library_600x900.jpg -> Cover
 *
 * Auch Spiele aus Epic/GOG/manuell werden ueber den Namen gesucht; passt kein
 * Treffer, bleibt das Spiel ohne Metadaten und zeigt einen Platzhalter.
 */
data class GameMeta(
    val appId: Int,
    val name: String,
    val coverUrl: String,
    val headerUrl: String,
    val shortDescription: String = "",
    val developers: List<String> = emptyList(),
    val publishers: List<String> = emptyList(),
    val genres: List<String> = emptyList(),
    val releaseDate: String = "",
    val metacritic: Int? = null,
    val website: String = "",
) {
    val storeUrl: String get() = "https://store.steampowered.com/app/$appId/"
}

/** Ein Treffer aus der Steam-Store-Suche. */
data class SteamSearchItem(
    val id: Int,
    val name: String,
    val type: String = "app",
)

/** Schluessel fuer Metadaten-Vergleich und -Cache: getrimmt, klein, einfache Leerzeichen. */
fun gameMetaKey(name: String): String =
    name.trim().lowercase(Locale.ROOT).replace(Regex("\\s+"), " ")

/** Cache-Schluessel je Spiel: Name, bei bekannten Steam-Spielen zusaetzlich die App-ID. */
fun gameMetaCacheKey(name: String, appId: Int = 0): String {
    val key = gameMetaKey(name)
    return if (appId > 0) "$key#$appId" else key
}

/** Nur Buchstaben/Ziffern, klein, mit einfachen Leerzeichen - fuer den Namensvergleich. */
private fun normalizedGameName(raw: String): String {
    val out = StringBuilder(raw.length)
    for (ch in raw.lowercase(Locale.ROOT)) {
        // Apostrophe ganz entfernen, damit "Mirror's Edge" und "Mirrors Edge" passen.
        if (ch == '\'' || ch == '\u2019') continue
        out.append(if (ch.isLetterOrDigit()) ch else ' ')
    }
    return out.toString().trim().replace(Regex("\\s+"), " ")
}

private fun compactGameName(raw: String): String = normalizedGameName(raw).replace(" ", "")

// ---------------------------------------------------------------------------
// URLs
// ---------------------------------------------------------------------------

fun steamStoreSearchUrl(name: String): String {
    val query = URLEncoder.encode(name.trim(), "UTF-8").replace("+", "%20")
    return "https://store.steampowered.com/api/storesearch/?term=$query&l=german&cc=DE"
}

fun steamAppDetailsUrl(appId: Int): String =
    "https://store.steampowered.com/api/appdetails?appids=$appId&l=german&cc=DE"

fun steamCoverUrl(appId: Int): String =
    "https://shared.cloudflare.steamstatic.com/store_item_assets/steam/apps/$appId/library_600x900.jpg"

fun steamHeaderUrl(appId: Int): String =
    "https://shared.cloudflare.steamstatic.com/store_item_assets/steam/apps/$appId/header.jpg"

// ---------------------------------------------------------------------------
// Parser (tolerant, damit ein API-Wechsel nur den Platzhalter zeigt)
// ---------------------------------------------------------------------------

fun parseSteamSearch(body: String): List<SteamSearchItem> = runCatching {
    val items = JSONObject(body).optJSONArray("items") ?: return@runCatching emptyList()
    (0 until items.length()).mapNotNull { index ->
        val item = items.optJSONObject(index) ?: return@mapNotNull null
        val id = item.optInt("id", 0)
        val name = if (item.isNull("name")) "" else item.optString("name", "").trim()
        val type = if (item.isNull("type")) "app" else item.optString("type", "app")
        if (id <= 0 || name.isEmpty()) null else SteamSearchItem(id, name, type)
    }
}.getOrDefault(emptyList())

/**
 * Besten Steam-Treffer zu einem gescannten Spielnamen waehlen.
 *
 * Nur exakte Namen (auch ohne Leerzeichen/Sonderzeichen, z. B. "AlanWake" vs
 * "Alan Wake") gelten als Treffer. Bewusst kein Praefix-Raten: "The Crew"
 * darf nicht auf "The Crew 2" und "HITMAN 3" nicht auf ein Deluxe-Pack zeigen.
 * Steam-Spiele mit App-ID aus dem Agenten brauchen diese Suche nicht.
 */
fun pickSteamMatch(query: String, items: List<SteamSearchItem>): SteamSearchItem? {
    val apps = items.filter { item ->
        item.id > 0 && item.name.isNotBlank() &&
            (item.type.isBlank() || item.type.equals("app", ignoreCase = true))
    }
    val wanted = normalizedGameName(query)
    if (wanted.isEmpty()) return null
    val wantedCompact = wanted.replace(" ", "")
    apps.firstOrNull { normalizedGameName(it.name) == wanted }?.let { return it }
    apps.firstOrNull { compactGameName(it.name) == wantedCompact }?.let { return it }
    return null
}

private fun JSONArray.stringValues(): List<String> {
    val out = ArrayList<String>(length())
    for (index in 0 until length()) {
        if (isNull(index)) continue
        val value = optString(index, "").trim()
        if (value.isNotEmpty()) out.add(value)
    }
    return out
}

private fun JSONArray.objectDescriptions(): List<String> {
    val out = ArrayList<String>(length())
    for (index in 0 until length()) {
        val value = optJSONObject(index)?.optString("description", "")?.trim().orEmpty()
        if (value.isNotEmpty()) out.add(value)
    }
    return out
}

/**
 * `appdetails`-Antwort (`{"<appid>":{"success":true,"data":{...}}}`) in
 * [GameMeta] umwandeln. Fehlgeschlagene oder kaputte Antworten ergeben `null`.
 */
fun parseSteamAppDetails(body: String, appId: Int): GameMeta? = runCatching {
    val entry = JSONObject(body).optJSONObject(appId.toString()) ?: return@runCatching null
    if (!entry.optBoolean("success", false)) return@runCatching null
    val data = entry.optJSONObject("data") ?: return@runCatching null
    val name = if (data.isNull("name")) "" else data.optString("name", "").trim()
    if (name.isEmpty()) return@runCatching null
    val header = if (data.isNull("header_image")) "" else data.optString("header_image", "").trim()
    val description = if (data.isNull("short_description")) "" else data.optString("short_description", "").trim()
    val releaseDate = data.optJSONObject("release_date")?.let { date ->
        if (date.isNull("date")) "" else date.optString("date", "").trim()
    }.orEmpty()
    val website = if (data.isNull("website")) "" else data.optString("website", "").trim()
    GameMeta(
        appId = appId,
        name = name,
        coverUrl = steamCoverUrl(appId),
        headerUrl = header.ifEmpty { steamHeaderUrl(appId) },
        shortDescription = description,
        developers = data.optJSONArray("developers")?.stringValues().orEmpty(),
        publishers = data.optJSONArray("publishers")?.stringValues().orEmpty(),
        genres = data.optJSONArray("genres")?.objectDescriptions().orEmpty(),
        releaseDate = releaseDate,
        metacritic = data.optJSONObject("metacritic")?.optInt("score", 0)?.takeIf { it > 0 },
        website = website,
    )
}.getOrNull()

// ---------------------------------------------------------------------------
// Persistenter Cache (SharedPreferences, JSON)
// ---------------------------------------------------------------------------

private fun gameMetaToJson(meta: GameMeta): JSONObject = JSONObject()
    .put("app_id", meta.appId)
    .put("name", meta.name)
    .put("cover_url", meta.coverUrl)
    .put("header_url", meta.headerUrl)
    .put("short_description", meta.shortDescription)
    .put("developers", JSONArray(meta.developers))
    .put("publishers", JSONArray(meta.publishers))
    .put("genres", JSONArray(meta.genres))
    .put("release_date", meta.releaseDate)
    .put("metacritic", meta.metacritic ?: JSONObject.NULL)
    .put("website", meta.website)

fun gameMetaCacheJson(metas: Map<String, GameMeta>): String {
    val root = JSONObject()
    metas.forEach { (key, meta) -> root.put(key, gameMetaToJson(meta)) }
    return root.toString()
}

fun parseGameMetaCache(raw: String?): Map<String, GameMeta> {
    if (raw.isNullOrBlank()) return emptyMap()
    return runCatching {
        val root = JSONObject(raw)
        val result = LinkedHashMap<String, GameMeta>()
        val keys = root.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val obj = root.optJSONObject(key) ?: continue
            val appId = obj.optInt("app_id", 0)
            val name = if (obj.isNull("name")) "" else obj.optString("name", "").trim()
            if (appId <= 0 || name.isEmpty()) continue
            val cover = if (obj.isNull("cover_url")) "" else obj.optString("cover_url", "").trim()
            val header = if (obj.isNull("header_url")) "" else obj.optString("header_url", "").trim()
            result[key] = GameMeta(
                appId = appId,
                name = name,
                coverUrl = cover.ifEmpty { steamCoverUrl(appId) },
                headerUrl = header.ifEmpty { steamHeaderUrl(appId) },
                shortDescription = if (obj.isNull("short_description")) "" else obj.optString("short_description", ""),
                developers = obj.optJSONArray("developers")?.stringValues().orEmpty(),
                publishers = obj.optJSONArray("publishers")?.stringValues().orEmpty(),
                genres = obj.optJSONArray("genres")?.stringValues().orEmpty(),
                releaseDate = if (obj.isNull("release_date")) "" else obj.optString("release_date", ""),
                metacritic = if (obj.isNull("metacritic")) null else obj.optInt("metacritic", 0).takeIf { it > 0 },
                website = if (obj.isNull("website")) "" else obj.optString("website", ""),
            )
        }
        result
    }.getOrDefault(emptyMap())
}

// ---------------------------------------------------------------------------
// Abruf mit Speicher + persistentem Cache
// ---------------------------------------------------------------------------

/**
 * Laedt Metadaten hoechstens einmal je Spielname und merkt sie sich im
 * Speicher sowie in SharedPreferences (offline/naechster App-Start sofort da).
 */
object GameMetadataRepository {
    private const val PREFS_NAME = "game_meta_cache"
    private const val PREF_KEY = "meta_v1"
    private const val MAX_PARALLEL = 4

    private val lock = Any()
    private val gate = Semaphore(MAX_PARALLEL)
    private var loaded = false
    private val memory = LinkedHashMap<String, GameMeta>()

    private fun ensureLoadedLocked(context: Context) {
        if (loaded) return
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        memory.putAll(parseGameMetaCache(prefs.getString(PREF_KEY, null)))
        loaded = true
    }

    /** Bereits bekannter Eintrag (Speicher oder Cache), ohne Netzwerk. */
    fun cached(context: Context, name: String, appId: Int = 0): GameMeta? {
        val key = gameMetaCacheKey(name, appId)
        if (key.isEmpty()) return null
        synchronized(lock) {
            ensureLoadedLocked(context)
            return memory[key]
        }
    }

    /**
     * Metadaten zu [name] liefern: Cache, sonst Details zur bekannten [appId]
     * (Steam-Scan) oder Steam-Store-Suche + Details. `null` heisst "kein
     * Treffer oder kein Netz" und wird nicht gespeichert.
     */
    suspend fun lookup(context: Context, name: String, appId: Int = 0): GameMeta? {
        val key = gameMetaCacheKey(name, appId)
        if (key.isEmpty()) return null
        cached(context, name, appId)?.let { return it }
        val appContext = context.applicationContext
        return withContext(Dispatchers.IO) {
            gate.withPermit {
                val known = synchronized(lock) {
                    ensureLoadedLocked(appContext)
                    memory[key]
                }
                if (known != null) return@withPermit known
                val fetched = fetchSteamMeta(name, appId) ?: return@withPermit null
                synchronized(lock) {
                    ensureLoadedLocked(appContext)
                    memory[key] = fetched
                    appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                        .edit()
                        .putString(PREF_KEY, gameMetaCacheJson(memory))
                        .apply()
                }
                fetched
            }
        }
    }

    private fun fetchSteamMeta(name: String, appId: Int): GameMeta? {
        if (appId > 0) {
            val details = httpGetText(steamAppDetailsUrl(appId)) ?: return null
            return parseSteamAppDetails(details, appId)
        }
        val search = httpGetText(steamStoreSearchUrl(name)) ?: return null
        val match = pickSteamMatch(name, parseSteamSearch(search)) ?: return null
        val details = httpGetText(steamAppDetailsUrl(match.id)) ?: return null
        return parseSteamAppDetails(details, match.id)
    }

    private fun httpGetText(url: String): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8000
                readTimeout = 10000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) PCSteuerung")
                setRequestProperty("Accept", "application/json,text/plain,*/*")
            }
            if (conn.responseCode !in 200..299) return null
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }
}

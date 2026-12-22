package com.example.pcsteuerung

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import java.net.URLEncoder
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Offline-Cache (Phase P2). Alles liegt app-privat unter `filesDir`:
 *   plugin-cache/<profileId>/plugin-catalog.json   (GET /plugin-catalog)
 *   plugin-cache/<profileId>/plugins.json          (GET /plugins)
 *   plugin-cache/<profileId>/routines.json         (GET /routines)
 *   plugin-cache/<profileId>/routine-templates.json
 *   plugin-cache/<profileId>/bundles/<id>-<version>.json
 *   module-cache.json                              (Remote-Modulkatalog, profilunabhaengig)
 * Jede Datei ist eine Huelle `{"fetchedAt": <epoch_ms>, "data": <Antwort>}`.
 * Die Antwort bleibt als JSON-Text, damit die bestehenden Parser (optJSON*)
 * unveraendert weiterlaufen.
 */

/** Gespeicherter Stand: Zeitpunkt des Abrufs und die rohe Antwort als JSON-Text. */
data class CacheEntry(val fetchedAt: Long, val data: String)

/** Geparster Stand eines Caches inklusive Zeitpunkt (fuer den Offline-Hinweis). */
data class Cached<T>(val fetchedAt: Long, val value: T)

/** Obergrenze fuer ein Plugin-Paket (Bytes, UTF-8). */
const val BUNDLE_MAX_BYTES = 1024 * 1024

/** Dateinamen im Profil-Ordner bzw. im Datenordner der App. */
const val CACHE_PLUGIN_CATALOG = "plugin-catalog.json"
const val CACHE_PLUGINS = "plugins.json"
const val CACHE_ROUTINES = "routines.json"
const val CACHE_ROUTINE_TEMPLATES = "routine-templates.json"
const val CACHE_MODULES = "module-cache.json"

/**
 * Macht aus einer Profil- oder Paket-Kennung einen sicheren Dateinamen
 * (keine Pfadtrenner, kein `.`/`..`). Leer ergibt "default".
 */
fun safeCacheName(raw: String): String {
    // shortcut: Profile mit gleichem Namen nach Bereinigung teilen sich einen Ordner, Upgrade: Hash-Suffix
    val cleaned = raw.trim().replace(Regex("[^A-Za-z0-9_.-]"), "_").take(64)
    return if (cleaned.isEmpty() || cleaned.all { it == '.' }) "default" else cleaned
}

/** Huelle als JSON-Text; null, wenn `data` kein JSON-Objekt/-Array ist. */
internal fun wrapEntry(fetchedAt: Long, data: String): String? {
    val tokener = JSONTokener(data.trim())
    val value = runCatching { tokener.nextValue() }.getOrNull()
    if (value !is JSONObject && value !is JSONArray) return null
    if (tokener.nextClean() != 0.toChar()) return null // Muell nach dem JSON
    return JSONObject().put("fetchedAt", fetchedAt).put("data", value).toString()
}

/** Huelle lesen; kaputtes JSON oder fehlende Felder ergeben null (kein Crash). */
internal fun unwrapEntry(text: String): CacheEntry? = try {
    val obj = JSONObject(text)
    val data = obj.opt("data")
    if (!obj.has("fetchedAt") || (data !is JSONObject && data !is JSONArray)) {
        null
    } else {
        CacheEntry(obj.getLong("fetchedAt"), data.toString())
    }
} catch (e: Exception) {
    null
}

/** Schreibt atomar (Temp-Datei + Umbenennen); false statt Ausnahme bei Fehlern. */
internal fun writeAtomic(target: File, text: String): Boolean {
    val tmp = File(target.parentFile, target.name + ".tmp")
    return try {
        target.parentFile?.mkdirs()
        tmp.writeText(text, Charsets.UTF_8)
        Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        true
    } catch (e: Exception) {
        tmp.delete()
        false
    }
}

/** SHA-256 als Kleinbuchstaben-Hex. */
fun sha256Hex(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

/**
 * Prueft ein Paket: nicht leer, nicht groesser als [BUNDLE_MAX_BYTES] und der
 * SHA-256 stimmt (Gross-/Kleinschreibung egal). Ohne erwarteten Hash gilt
 * nichts als geprueft - dann wird nichts gespeichert.
 */
fun bundleIntegrityOk(bytes: ByteArray, expectedSha256: String): Boolean {
    val expected = expectedSha256.trim()
    if (expected.isEmpty() || bytes.isEmpty() || bytes.size > BUNDLE_MAX_BYTES) return false
    return sha256Hex(bytes).equals(expected, ignoreCase = true)
}

/** Datum/Uhrzeit fuer "Zuletzt bekannter Stand: ..." (deutsches Format). */
fun formatCacheTime(epochMs: Long): String =
    SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.GERMANY).format(Date(epochMs))

/**
 * Cache-Zugriff. [root] ist `context.filesDir`; in Tests ein Temp-Ordner.
 * Lesen liefert null bei jedem Problem, Schreiben liefert false bei Fehlern.
 */
class PluginCache(private val root: File) {

    fun profileDir(profileId: String): File = File(root, "plugin-cache/${safeCacheName(profileId)}")

    fun read(profileId: String, name: String): CacheEntry? = readEntry(File(profileDir(profileId), name))

    fun write(
        profileId: String,
        name: String,
        data: String,
        now: Long = System.currentTimeMillis(),
    ): Boolean = writeEntry(File(profileDir(profileId), name), data, now)

    /** Liste aus dem Cache parsen; fehlt der Cache, bleibt es null. */
    fun <T> readList(profileId: String, name: String, parse: (String) -> List<T>): Cached<List<T>>? =
        read(profileId, name)?.let { Cached(it.fetchedAt, parse(it.data)) }

    fun readModules(): CacheEntry? = readEntry(File(root, CACHE_MODULES))

    fun writeModules(data: String, now: Long = System.currentTimeMillis()): Boolean =
        writeEntry(File(root, CACHE_MODULES), data, now)

    fun hasBundle(profileId: String, id: String, version: String): Boolean =
        bundleFile(profileId, id, version).isFile

    /**
     * Paket speichern, wenn der Hash stimmt. Danach bleibt nur diese Version
     * desselben Plugins im Cache (alte Versionen werden geloescht).
     */
    fun storeBundle(
        profileId: String,
        id: String,
        version: String,
        body: String,
        expectedSha256: String,
        now: Long = System.currentTimeMillis(),
    ): Boolean {
        if (!bundleIntegrityOk(body.toByteArray(Charsets.UTF_8), expectedSha256)) return false
        val target = bundleFile(profileId, id, version)
        if (!writeEntry(target, body, now)) return false
        // shortcut: Ids wie "a" und "a-b" koennen sich beim Aufraeumen treffen, Upgrade: Unterordner je Plugin
        val prefix = "${safeCacheName(id)}-"
        target.parentFile?.listFiles { f ->
            f.name.startsWith(prefix) && f.name.endsWith(".json") && f != target
        }?.forEach { it.delete() }
        return true
    }

    fun bundleFile(profileId: String, id: String, version: String): File =
        File(profileDir(profileId), "bundles/${safeCacheName(id)}-${safeCacheName(version)}.json")

    private fun readEntry(file: File): CacheEntry? = try {
        if (file.isFile) unwrapEntry(file.readText(Charsets.UTF_8)) else null
    } catch (e: Exception) {
        null
    }

    private fun writeEntry(file: File, data: String, now: Long): Boolean {
        val text = wrapEntry(now, data) ?: return false
        return writeAtomic(file, text)
    }
}

/** Cache des Geraets (Datenordner der App). */
fun pluginCacheOf(context: Context): PluginCache = PluginCache(context.filesDir)

/**
 * Paket vom PC holen (`GET /plugin-bundles/{id}`) und nur mit gueltigem Hash
 * speichern. Gibt false zurueck, wenn der PC nicht antwortet, der Hash nicht
 * passt oder das Paket zu gross ist.
 */
fun downloadPluginBundle(
    cache: PluginCache,
    profileId: String,
    base: String,
    auth: AuthHeader?,
    id: String,
    version: String,
    expectedSha256: String,
): Boolean {
    val body = try {
        httpCall(base, "/plugin-bundles/${URLEncoder.encode(id, "UTF-8")}", auth)
    } catch (e: Exception) {
        return false
    }
    if (body.startsWith("HTTP ")) return false
    return cache.storeBundle(profileId, id, version, body, expectedSha256)
}

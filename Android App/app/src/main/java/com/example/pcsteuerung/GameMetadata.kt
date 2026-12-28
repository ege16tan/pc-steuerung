package com.example.pcsteuerung

import android.content.Context
import java.util.Locale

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
)

fun gameMetaKey(name: String): String =
    name.trim().lowercase(Locale.ROOT).replace(Regex("\\s+"), " ")

/** Cache-Schluessel je Spiel: Name, bei bekannten Steam-Spielen zusaetzlich die App-ID. */
fun gameMetaCacheKey(name: String, appId: Int = 0): String {
    val key = gameMetaKey(name)
    return if (appId > 0) "$key#$appId" else key
}

object GameMetadataRepository {
    // Existing cached metadata is left on disk, but Steam content is no longer loaded.
    fun cached(context: Context, name: String, appId: Int = 0): GameMeta? = null

    suspend fun lookup(context: Context, name: String, appId: Int = 0): GameMeta? = null
}

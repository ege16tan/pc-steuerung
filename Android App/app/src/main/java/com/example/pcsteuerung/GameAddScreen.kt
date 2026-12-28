package com.example.pcsteuerung

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject

@Composable
internal fun GameAddScreen(
    profile: Profile,
    games: List<GameEntry>,
    busy: Boolean,
    scanning: Boolean,
    onScan: () -> Unit,
    onAdd: (String, String, () -> Unit) -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val preferences = remember { context.getSharedPreferences("game_ratings", 0) }
    var name by remember { mutableStateOf("") }
    var exe by remember { mutableStateOf("") }
    var rating by remember { mutableIntStateOf(0) }
    var browsing by remember { mutableStateOf(false) }

    BackHandler { onBack() }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Installierte Spiele auf dem PC suchen", style = MaterialTheme.typography.titleMedium)
        OutlinedButton(onClick = onScan, enabled = !busy && !scanning, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(if (scanning) "Suche läuft …" else "Spiele suchen")
        }
        val scannedGames = remember(games) { games.filter { !it.isManual } }
        if (scannedGames.isNotEmpty()) {
            // Lazy: bei vielen Funden werden nur die sichtbaren Zeilen komponiert.
            LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp)) {
                items(scannedGames) { game ->
                    TextButton(onClick = { name = game.name; exe = game.exe }, enabled = !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Text(game.name)
                    }
                }
            }
        }
        Text("Oder Programmdatei auf dem PC angeben", style = MaterialTheme.typography.titleMedium)
        OutlinedButton(onClick = { browsing = true }, enabled = !busy, modifier = Modifier.heightIn(min = 48.dp)) {
            Text("Programmdatei auswählen")
        }
        OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(exe, { exe = it }, label = { Text("EXE-Pfad auf dem PC") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Text("Bewertung (optional)", style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            (1..5).forEach { value ->
                val description = stringResource(R.string.games_rating_value, value)
                FilterChip(
                    selected = rating == value,
                    onClick = { rating = if (rating == value) 0 else value },
                    label = { Text(if (!preferences.getBoolean("show_stars", true)) "$value" else if (value <= rating) "★" else "☆") },
                    modifier = Modifier.semantics { contentDescription = description },
                )
            }
        }
        Button(
            onClick = {
                val key = "${profile.id}:${gamePathKey(exe)}"
                val savedRating = rating
                onAdd(name.trim(), exe.trim()) {
                    if (savedRating > 0) preferences.edit().putInt(key, savedRating).apply()
                    onBack()
                }
            },
            enabled = !busy && name.isNotBlank() && exe.isNotBlank(),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) { Text("Hinzufügen") }
    }
    if (browsing) {
        GameFileDialog(
            profile = profile,
            onDismiss = { browsing = false },
            onSelect = { path ->
                exe = path
                if (name.isBlank()) name = path.substringAfterLast('\\').substringBeforeLast('.')
                browsing = false
            },
        )
    }
}

@Composable
private fun GameFileDialog(profile: Profile, onDismiss: () -> Unit, onSelect: (String) -> Unit) {
    var root by remember { mutableStateOf<String?>(null) }
    var path by remember { mutableStateOf("") }
    var result by remember(root, path) { mutableStateOf<GameBrowseResult?>(null) }
    var failed by remember(root, path) { mutableStateOf(false) }
    LaunchedEffect(profile.id, root, path) {
        val request = JSONObject()
        root?.let { request.put("root", it).put("path", path) }
        try {
            result = withContext(Dispatchers.IO) {
                val response = httpCall(
                    profile.base, "/games/browse", profile.authHeader(), "POST", request.toString(),
                    extraHeaders = mapOf("X-PC-Steuerung" to "1"),
                )
                parseGameBrowse(response)
            }
        } catch (_: IOException) {
            failed = true
        } catch (_: JSONException) {
            failed = true
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Programmdatei auswählen") },
        text = {
            val listing = result
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                if (root != null) {
                    TextButton(onClick = {
                        if (path.isEmpty()) root = null else path = path.substringBeforeLast('\\', "")
                    }) { Text("Übergeordneter Ordner") }
                }
                when {
                    failed -> Text("PC-Ordner sind nicht erreichbar. Du kannst den EXE-Pfad direkt eingeben.")
                    listing == null -> Text("Ordner wird geladen …")
                    root == null && listing.roots.isEmpty() ->
                        Text("Suchordner lassen sich in der Web-Oberfläche unter PC-Apps → Spiel-Optimierung einrichten.")
                    root == null -> listing.roots.forEach { directory ->
                        TextButton(onClick = { root = directory }, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(directory)
                        }
                    }
                    listing.entries.isEmpty() -> Text("Keine Programmdateien oder Unterordner gefunden.")
                    else -> listing.entries.forEach { entry ->
                        TextButton(
                            onClick = {
                                if (entry.directory) path = entry.path else entry.exe?.let(onSelect)
                            },
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) { Text(if (entry.directory) "${entry.name}\\" else entry.name) }
                    }
                }
                if (listing?.truncated == true) Text("Dieser Ordner enthält weitere Einträge.")
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Schließen") } },
    )
}

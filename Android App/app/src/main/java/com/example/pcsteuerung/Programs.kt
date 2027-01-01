package com.example.pcsteuerung

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject

/**
 * Installierte Programme des PCs (dieselbe Liste wie in den Windows-Einstellungen)
 * und ihr Remote-Start.
 *
 * Vertrag (Kurzform), wie ihn `PC Agent Rust/src/installed.rs` liefert:
 *  GET  /installed-apps[?refresh=1]
 *      -> {"scanned_at":"2026-01-01 10:00:00","count":2,
 *          "apps":[{"id":"app-...","name":"...","version":"1.0",
 *                   "publisher":"...","install_location":"C:\\...",
 *                   "exe":"C:\\...\\App.exe","launchable":true}]}
 *  POST /installed-apps/launch  <- {"id":"app-..."}
 *      -> {"ok":true,"name":"...","exe":"..."} oder HTTP-Fehler mit {"detail":"..."}
 *
 * Der Start geht nur ueber die Kennung aus der Liste; der Agent startet nur
 * Programme, die er selbst gefunden hat.
 */

/** Ein installiertes Programm auf dem PC. */
data class PcProgram(
    val id: String = "",
    val name: String = "",
    val version: String = "",
    val publisher: String = "",
    val installLocation: String = "",
    val exe: String = "",
    val launchable: Boolean = false,
) {
    /** Kennung vorhanden und Startdatei bekannt. */
    val canStart: Boolean get() = launchable && id.isNotBlank()
}

/** Antwort von `POST /installed-apps/launch`. */
sealed interface LaunchOutcome {
    data class Started(val name: String) : LaunchOutcome
    data class Failed(val detail: String) : LaunchOutcome
}

private fun JSONObject.programText(key: String): String =
    if (isNull(key)) "" else optString(key).trim()

/** Antwort von `GET /installed-apps` auswerten (tolerant, leere Liste bei Fehler). */
fun parseInstalledApps(body: String): List<PcProgram> {
    if (body.startsWith("HTTP ")) return emptyList()
    return runCatching {
        val text = body.trim()
        val array = if (text.startsWith("[")) JSONArray(text) else JSONObject(text).optJSONArray("apps")
        if (array == null) emptyList() else (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            PcProgram(
                id = item.programText("id"),
                name = item.programText("name"),
                version = item.programText("version"),
                publisher = item.programText("publisher"),
                installLocation = item.programText("install_location"),
                exe = item.programText("exe"),
                launchable = item.optBoolean("launchable", false),
            )
        }.filter { it.id.isNotBlank() && it.name.isNotBlank() }
    }.getOrDefault(emptyList())
}

/** Programme nach Name oder Herausgeber filtern (Gross-/Kleinschreibung egal). */
fun filterPrograms(programs: List<PcProgram>, query: String): List<PcProgram> {
    val needle = query.trim().lowercase()
    if (needle.isEmpty()) return programs
    return programs.filter { program ->
        program.name.lowercase().contains(needle) || program.publisher.lowercase().contains(needle)
    }
}

/** Kurze Zweitzeile: Herausgeber und Version, sonst der Dateiname der EXE. */
fun programSubtitle(program: PcProgram): String {
    val parts = listOf(program.publisher, program.version).filter { it.isNotBlank() }
    if (parts.isNotEmpty()) return parts.joinToString(" · ")
    val exeName = program.exe.replace('\\', '/').substringAfterLast('/')
    return exeName.ifBlank { program.installLocation }
}

/** Antwort von `POST /installed-apps/launch` auswerten. */
fun parseLaunchOutcome(body: String, fallbackName: String): LaunchOutcome {
    val text = body.trim()
    if (text.startsWith("Nicht erreichbar")) return LaunchOutcome.Failed(text)
    if (text.startsWith("HTTP ")) {
        val payload = text.substringAfter(": ", "").trim()
        val detail = runCatching { JSONObject(payload).optString("detail").trim() }.getOrNull().orEmpty()
        return LaunchOutcome.Failed(detail.ifBlank { text })
    }
    return runCatching {
        val json = JSONObject(text)
        if (json.optBoolean("ok", false)) {
            LaunchOutcome.Started(json.optString("name").trim().ifBlank { fallbackName })
        } else {
            LaunchOutcome.Failed(json.optString("detail").trim().ifBlank { text })
        }
    }.getOrElse { LaunchOutcome.Failed(text) }
}

/** Programme-Seite: Suche, Liste und Start per Tipp. */
@Composable
internal fun InstalledAppsPage(
    programs: List<PcProgram>,
    loading: Boolean,
    offline: Boolean,
    busyId: String?,
    onRefresh: () -> Unit,
    onLaunch: (PcProgram) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val filtered = filterPrograms(programs, query)
    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.weight(1f),
                singleLine = true,
                label = { Text(stringResource(R.string.programs_search)) },
                shape = RoundedCornerShape(20.dp),
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = stringResource(R.string.programs_search_clear),
                            )
                        }
                    }
                },
            )
            ExpressiveRefreshButton(
                loading = loading,
                onClick = onRefresh,
                contentDescription = stringResource(R.string.programs_refresh),
                enabled = busyId == null,
            )
        }
        if (offline) {
            OfflineNotice(null, stringResource(R.string.programs_load_failed))
        }
        when {
            programs.isEmpty() && loading -> ExpressiveBox {
                ExpressiveLoading(
                    text = stringResource(R.string.programs_loading),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            programs.isEmpty() && !offline -> ExpressiveBox {
                Text(
                    text = stringResource(R.string.programs_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            filtered.isEmpty() -> ExpressiveBox {
                Text(
                    text = stringResource(R.string.programs_no_match),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            else -> LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item {
                    Text(
                        text = stringResource(R.string.programs_launch_hint),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                    )
                }
                items(filtered, key = { it.id }) { program ->
                    ProgramRow(
                        program = program,
                        busy = busyId == program.id,
                        enabled = busyId == null,
                        onLaunch = { onLaunch(program) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ProgramRow(
    program: PcProgram,
    busy: Boolean,
    enabled: Boolean,
    onLaunch: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val subtitle = programSubtitle(program)
    Surface(
        onClick = onLaunch,
        enabled = enabled && program.canStart,
        shape = RoundedCornerShape(18.dp),
        color = colors.surfaceContainerHigh,
        contentColor = colors.onSurface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(shape = CircleShape, color = colors.secondaryContainer, contentColor = colors.onSecondaryContainer) {
                Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                    Icon(ExpressiveIcons.Monitor, contentDescription = null, modifier = Modifier.size(20.dp))
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = program.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            when {
                busy -> ExpressiveButtonSpinner(modifier = Modifier.size(22.dp), color = colors.primary)
                program.canStart -> Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = stringResource(R.string.programs_start),
                    tint = colors.primary,
                )
                else -> Text(
                    text = stringResource(R.string.programs_no_exe),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.outline,
                )
            }
        }
    }
}

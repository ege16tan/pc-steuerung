package com.example.pcsteuerung

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * PC-Apps-Übersicht: listet nur die auf dem PC installierten Apps aus
 * `GET /plugins` (laufende zuerst). Jede App hat einen An/Aus-Schalter für den
 * aktuellen Lauf und einen Auto-Start-Schalter (nur, wenn der Agent sie
 * erlaubt). Installieren/Aktualisieren/Entfernen gibt es hier bewusst nicht.
 */
@Composable
internal fun PcAppsPage(
    plugins: List<PluginInfo>,
    busy: Boolean,
    busyKey: String?,
    loading: Boolean,
    offline: Boolean,
    cachedAt: Long?,
    onRefresh: () -> Unit,
    onOpen: (PluginInfo) -> Unit,
    onToggleRunning: (PluginInfo) -> Unit,
    onToggleAutoStart: (PluginInfo, Boolean) -> Unit,
) {
    val apps = remember(plugins) {
        plugins.filter { it.installed }
            .sortedWith(compareByDescending<PluginInfo> { it.running }.thenBy { it.name.lowercase() })
    }
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ExpressiveRefreshButton(loading, onRefresh, stringResource(R.string.plugins_refresh), enabled = !busy)
        }
        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(bottom = 28.dp),
        ) {
            item {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = colors.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = stringResource(R.string.pc_apps_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }
            if (offline) item { OfflineNotice(cachedAt, stringResource(R.string.pc_apps_load_failed)) }
            if (apps.isEmpty() && loading) {
                item { ExpressiveLoading(stringResource(R.string.plugins_loading)) }
            } else if (apps.isEmpty() && !offline) {
                item { ExpressiveBox { Text(stringResource(R.string.pc_apps_empty)) } }
            }
            items(apps, key = { it.id }) { app ->
                PcAppCard(
                    app = app,
                    enabled = !busy && !offline,
                    busyKey = busyKey,
                    onOpen = { onOpen(app) },
                    onToggleRunning = { onToggleRunning(app) },
                    onToggleAutoStart = { enabled -> onToggleAutoStart(app, enabled) },
                )
            }
        }
    }
}

@Composable
private fun PcAppCard(
    app: PluginInfo,
    enabled: Boolean,
    busyKey: String?,
    onOpen: () -> Unit,
    onToggleRunning: () -> Unit,
    onToggleAutoStart: (Boolean) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(shape = MaterialTheme.shapes.extraLarge, color = colors.surfaceContainerHigh) {
        Column {
            ExpressiveRow(
                icon = appIcon(app.id),
                title = app.name,
                subtitle = "v${app.version} · ${pluginStateText(app)}",
                onClick = onOpen,
            )
            PcAppSwitchRow(
                label = stringResource(R.string.pc_apps_running_switch),
                subtitle = null,
                checked = app.running,
                enabled = enabled,
                busy = busyKey == "start:${app.id}" || busyKey == "stop:${app.id}",
                onChange = { onToggleRunning() },
            )
            PcAppSwitchRow(
                label = stringResource(R.string.pc_apps_autostart),
                subtitle = if (app.autoStartAllowed) null else stringResource(R.string.pc_apps_autostart_unavailable),
                checked = app.autoStart,
                enabled = enabled && app.autoStartAllowed,
                busy = busyKey == "autostart:${app.id}",
                onChange = onToggleAutoStart,
            )
        }
    }
}

@Composable
private fun PcAppSwitchRow(
    label: String,
    subtitle: String?,
    checked: Boolean,
    enabled: Boolean,
    busy: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.outline,
                )
            }
        }
        if (busy) {
            ExpressiveButtonSpinner()
            Spacer(Modifier.width(8.dp))
        }
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}

private fun appIcon(id: String) = when (id) {
    "game-optimizer" -> ExpressiveIcons.Game
    "system-monitor" -> ExpressiveIcons.Activity
    "steam-millennium" -> ExpressiveIcons.Download
    "millennium-live" -> ExpressiveIcons.Clock
    else -> ExpressiveIcons.Extension
}

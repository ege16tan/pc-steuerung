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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
internal fun PcAppsPage(
    plugins: List<PluginInfo>,
    busy: Boolean,
    loading: Boolean,
    offline: Boolean,
    cachedAt: Long?,
    onRefresh: () -> Unit,
    onOpen: (PluginInfo) -> Unit,
) {
    val apps = remember(plugins) {
        plugins.filter { it.installed }
            .sortedWith(compareByDescending<PluginInfo> { it.running }.thenBy { it.name.lowercase() })
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ExpressiveRefreshButton(loading, onRefresh, stringResource(R.string.plugins_refresh), enabled = !busy)
        }
        LazyVerticalGrid(
            columns = GridCells.Fixed(3),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(bottom = 28.dp),
        ) {
            if (offline) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    OfflineNotice(cachedAt, stringResource(R.string.pc_apps_load_failed))
                }
            }
            if (apps.isEmpty() && loading) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    ExpressiveLoading(stringResource(R.string.plugins_loading))
                }
            } else if (apps.isEmpty() && !offline) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    ExpressiveBox { Text(stringResource(R.string.pc_apps_empty)) }
                }
            }
            items(apps, key = { it.id }) { app ->
                PcAppTile(app, onOpen = { onOpen(app) })
            }
        }
    }
}

@Composable
private fun PcAppTile(app: PluginInfo, onOpen: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onOpen,
        shape = MaterialTheme.shapes.large,
        color = if (app.running) colors.primaryContainer else colors.surfaceContainerHigh,
        contentColor = if (app.running) colors.onPrimaryContainer else colors.onSurface,
        modifier = Modifier.fillMaxWidth().heightIn(min = 112.dp),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = colors.surfaceContainerHighest,
                contentColor = colors.primary,
            ) {
                Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                    Icon(appIcon(app.id), contentDescription = null, modifier = Modifier.size(22.dp))
                }
            }
            Text(
                text = app.name,
                style = MaterialTheme.typography.labelLarge,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = stringResource(if (app.running) R.string.plugins_state_active else R.string.plugins_state_ready),
                style = MaterialTheme.typography.labelSmall,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun appIcon(id: String) = when (id) {
    "game-optimizer" -> ExpressiveIcons.Game
    "system-monitor" -> ExpressiveIcons.Activity
    "steam-millennium" -> ExpressiveIcons.Download
    "millennium-live" -> ExpressiveIcons.Clock
    else -> ExpressiveIcons.Extension
}

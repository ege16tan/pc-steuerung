package com.example.pcsteuerung

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MarketPage(
    plugins: List<PluginInfo>,
    catalog: List<PluginCatalogEntry>,
    myPlugins: Boolean,
    onFilter: (Boolean) -> Unit,
    busy: Boolean,
    busyKey: String?,
    loading: Boolean,
    offline: Boolean,
    cachedAt: Long?,
    onRefresh: () -> Unit,
    onSync: () -> Unit,
    onOpen: (PluginInfo) -> Unit,
    onInstall: (PluginCatalogEntry) -> Unit,
    onUpdate: (PluginCatalogEntry) -> Unit,
) {
    val all = remember(plugins, catalog) { marketItems(plugins, catalog) }
    val library = all.filter { it.state != PluginMarketState.AVAILABLE }
        .sortedByDescending { it.plugin?.running == true }
    val offers = all.filter { it.state == PluginMarketState.AVAILABLE }
    val updates = library.filter { it.state == PluginMarketState.UPDATE }
    var selected by remember { mutableStateOf<MarketItem?>(null) }
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SingleChoiceSegmentedButtonRow(Modifier.weight(1f)) {
                listOf(R.string.market_discover, R.string.market_library).forEachIndexed { index, label ->
                    SegmentedButton(
                        selected = myPlugins == (index == 1),
                        onClick = { onFilter(index == 1) },
                        shape = SegmentedButtonDefaults.itemShape(index, 2),
                        modifier = Modifier.heightIn(min = 48.dp),
                        icon = {},
                    ) { Text(stringResource(label)) }
                }
            }
            ExpressiveRefreshButton(loading, onRefresh, stringResource(R.string.plugins_refresh), enabled = !busy)
        }
        key(myPlugins, offline, updates.map { it.id }) {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(bottom = 28.dp),
            ) {
                if (offline) item { OfflineNotice(cachedAt, stringResource(R.string.market_load_failed)) }
                if (all.isEmpty() && loading) {
                    item { ExpressiveLoading(stringResource(R.string.plugins_loading)) }
                } else if (myPlugins) {
                    if (library.isEmpty() && !offline) item {
                        Text(stringResource(R.string.market_empty), modifier = Modifier.padding(vertical = 16.dp))
                        FilledTonalButton(onClick = { onFilter(false) }) { Text(stringResource(R.string.market_discover)) }
                    }
                    items(library, key = { it.id }) { item ->
                        val plugin = item.plugin
                        Surface(shape = MaterialTheme.shapes.extraLarge, color = colors.surfaceContainerHigh) {
                            Column {
                                ExpressiveRow(
                                    icon = marketIcon(item.id),
                                    title = item.name,
                                    subtitle = if (plugin != null) {
                                        "v${plugin.version} · ${pluginStateText(plugin)}"
                                    } else stringResource(R.string.market_missing),
                                    onClick = plugin?.let { { onOpen(it) } },
                                )
                                if (item.state == PluginMarketState.UPDATE) {
                                    UpdateButton(item, busyKey, !busy && !loading) { selected = item }
                                }
                            }
                        }
                    }
                } else {
                    if (updates.isNotEmpty()) item {
                        ExpressiveHeading(stringResource(R.string.market_updates))
                    }
                    items(updates, key = { it.id }) { item ->
                        Surface(shape = MaterialTheme.shapes.extraLarge, color = colors.surfaceContainerHigh) {
                            Column {
                                ExpressiveRow(marketIcon(item.id), item.name,
                                    item.plugin?.let { pluginStateText(it) })
                                UpdateButton(item, busyKey, !busy && !loading) { selected = item }
                            }
                        }
                    }
                    if (offers.isEmpty() && updates.isEmpty() && !offline) item {
                        ExpressiveBox {
                            Text(stringResource(if (library.isEmpty()) R.string.market_no_packages
                                else R.string.market_all_installed))
                            if (library.isNotEmpty()) {
                                Button(onClick = { onFilter(true) }) { Text(stringResource(R.string.market_library)) }
                            }
                        }
                    }
                    offers.firstOrNull()?.let { offer ->
                        item(key = offer.id) {
                            FeaturedPackage(offer, busyKey == "install:${offer.id}") { selected = offer }
                        }
                    }
                    if (offers.size > 1) item { ExpressiveHeading(stringResource(R.string.market_more)) }
                    items(offers.drop(1), key = { it.id }) { item ->
                        Surface(shape = MaterialTheme.shapes.extraLarge, color = colors.surfaceContainerHigh) {
                            ExpressiveRow(marketIcon(item.id), item.name, packageDescription(item), { selected = item }) {
                                if (busyKey == "install:${item.id}") ExpressiveButtonSpinner()
                            }
                        }
                    }
                    if (!offline && !loading) item {
                        TextButton(onClick = onSync, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                            if (busyKey == "catalog") ExpressiveButtonSpinner()
                            Text(stringResource(R.string.market_sync))
                        }
                    }
                }
            }
        }
    }

    // Bei geänderten Paketen vor der Installation erneut die Rechte zeigen.
    val choice = selected?.takeIf { it in all } ?: return
    val entry = choice.entry ?: return
    val update = choice.state == PluginMarketState.UPDATE
    ModalBottomSheet(
        onDismissRequest = { selected = null },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(marketIcon(choice.id), null, Modifier.size(36.dp), tint = colors.primary)
            ExpressiveHeading(choice.name)
            Text(packageDescription(choice))
            Text(stringResource(R.string.market_plugin_meta, entry.version,
                if (entry.size > 0) pluginSizeText(entry.size) else stringResource(R.string.market_plugin_size_unknown)))
            val source = when (entry.source) {
                "pc-local" -> stringResource(R.string.market_source_pc_store)
                "" -> stringResource(R.string.market_source_pc_agent)
                else -> entry.source
            }
            Text(stringResource(R.string.market_plugin_source, source))
            if (update) {
                Text(stringResource(R.string.market_update_note), color = colors.onSurfaceVariant)
            }
            Text(stringResource(R.string.market_package_rights), style = MaterialTheme.typography.titleMedium)
            if (entry.permissions.isEmpty()) Text(stringResource(R.string.market_plugin_no_permissions))
            entry.permissions.forEach { Text("•  " + permissionLabel(it)) }
            if (offline) Text(stringResource(R.string.market_offline_hint))
            Button(
                onClick = {
                    selected = null
                    if (update) onUpdate(entry) else onInstall(entry)
                },
                enabled = !busy && !offline && !loading,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
            ) {
                Text(stringResource(if (update) R.string.plugin_action_update else R.string.plugins_install))
            }
        }
    }
}

@Composable
private fun permissionLabel(permission: String) = when (permission) {
    "log" -> stringResource(R.string.market_right_log)
    "status" -> stringResource(R.string.market_right_status)
    "metrics" -> stringResource(R.string.market_right_metrics)
    "power" -> stringResource(R.string.market_right_power)
    "process" -> stringResource(R.string.market_right_process)
    "games" -> stringResource(R.string.market_right_games)
    "steam" -> stringResource(R.string.market_right_steam)
    "steam_control" -> stringResource(R.string.market_right_steam_control)
    "settings" -> stringResource(R.string.market_right_settings)
    "data" -> stringResource(R.string.market_right_data)
    "emit" -> stringResource(R.string.market_right_emit)
    else -> permission
}

@Composable
private fun UpdateButton(item: MarketItem, busyKey: String?, enabled: Boolean, onClick: () -> Unit) {
    FilledTonalButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = 10.dp).heightIn(min = 48.dp),
    ) {
        if (busyKey == "update:${item.id}") ExpressiveButtonSpinner()
        Text("${stringResource(R.string.plugin_action_update)} · v${item.entry?.version}")
    }
}

private fun marketIcon(id: String) = when (id) {
    "game-optimizer" -> ExpressiveIcons.Game
    "system-monitor" -> ExpressiveIcons.Activity
    "steam-millennium" -> ExpressiveIcons.Download
    "millennium-live" -> ExpressiveIcons.Clock
    else -> ExpressiveIcons.Extension
}

@Composable
private fun packageDescription(item: MarketItem): String = when (item.id) {
    "game-optimizer" -> stringResource(R.string.market_game)
    "system-monitor" -> stringResource(R.string.market_monitor)
    "steam-millennium" -> stringResource(R.string.market_steam)
    "millennium-live" -> stringResource(R.string.market_live)
    else -> item.entry?.description.orEmpty().ifBlank { stringResource(R.string.market_plugin_no_description) }
}

@Composable
private fun FeaturedPackage(item: MarketItem, installing: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(30.dp),
        color = colors.primaryContainer,
        contentColor = colors.onPrimaryContainer,
    ) {
        Column(Modifier.fillMaxWidth()) {
            Box(Modifier.fillMaxWidth().height(132.dp), contentAlignment = Alignment.Center) {
                Canvas(Modifier.matchParentSize().clipToBounds()) {
                    val radius = size.height * .38f
                    repeat(10) { i ->
                        drawCircle(colors.primary.copy(alpha = .21f), radius + i * 12.dp.toPx(),
                            center + Offset(0f, i * 4.dp.toPx()), style = Stroke(1.5.dp.toPx()))
                    }
                    drawCircle(colors.primary, radius)
                }
                Icon(marketIcon(item.id), null, Modifier.size(52.dp), tint = colors.onPrimary)
            }
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(item.name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text(packageDescription(item), style = MaterialTheme.typography.bodyMedium)
                Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.market_details), style = MaterialTheme.typography.labelLarge)
                    if (installing) ExpressiveButtonSpinner() else Icon(ExpressiveIcons.Next, null)
                }
            }
        }
    }
}

@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class,
    androidx.compose.material3.ExperimentalMaterial3Api::class,
)

package com.example.pcsteuerung

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ---------------------------------------------------------------------------
// Neuer Einstellungsbereich: Uebersicht, Meine PCs, Unterseiten
// ---------------------------------------------------------------------------

private enum class SettingsDest {
    OVERVIEW, PC_LIST, PC_EDIT, CONTROL, NOTIFICATIONS, APPEARANCE, PLUGINS, HISTORY, BACKUP, ABOUT
}

private data class ProfileDraft(
    val id: String,
    val name: String = "",
    val host: String = "",
    val port: String = "47821",
    val user: String = "",
    val pass: String = "",
    val mac: String = "",
    val broadcast: String = "255.255.255.255",
    val defaultDelay: Int = 60,
    val miniPort: String = "8001",
)

private fun Profile.toDraft(): ProfileDraft = ProfileDraft(
    id = id,
    name = name,
    host = host,
    port = port,
    user = user,
    pass = pass,
    mac = mac,
    broadcast = broadcast,
    defaultDelay = defaultDelay,
    miniPort = miniPort,
)

private fun ProfileDraft.toProfile(original: Profile?): Profile {
    val base = original ?: Profile(id = id)
    return base.copy(
        name = name.trim().ifBlank { "PC" },
        host = host.trim(),
        port = port.trim(),
        user = user.trim(),
        pass = pass,
        mac = mac.trim(),
        broadcast = broadcast.trim().ifBlank { "255.255.255.255" },
        defaultDelay = defaultDelay,
        miniPort = miniPort.trim(),
    )
}

private fun ProfileDraft.hostValid(): Boolean = host.isNotBlank()
private fun ProfileDraft.portValid(): Boolean = isValidPort(port)
private fun ProfileDraft.miniPortValid(): Boolean = isValidMiniPort(miniPort)
private fun ProfileDraft.macValid(): Boolean = isValidMac(mac)
private fun ProfileDraft.isValidForSave(): Boolean =
    hostValid() && portValid() && miniPortValid() && macValid()

private fun applyQrToDraft(qr: PcSetupQr, draft: ProfileDraft): ProfileDraft = draft.copy(
    name = qr.name,
    host = qr.host,
    port = qr.port.toString(),
    user = qr.user ?: draft.user,
    pass = qr.password ?: draft.pass,
)

private sealed interface ConnectionState {
    val targetId: String

    data object Idle : ConnectionState {
        override val targetId: String get() = ""
    }

    data class Testing(override val targetId: String) : ConnectionState
    data class Success(override val targetId: String) : ConnectionState
    data class Failed(override val targetId: String, val messageRes: Int) : ConnectionState
}

private suspend fun runConnectionTest(profile: Profile): Pair<Boolean, Int> = withContext(Dispatchers.IO) {
    try {
        val body = httpCall(
            profile.base,
            "/status",
            profile.authHeader(),
            connectTimeoutMs = 4000,
            readTimeoutMs = 4000,
        )
        when {
            body.startsWith("HTTP 401") || body.startsWith("HTTP 403") ->
                false to R.string.set_test_auth_failed
            body.startsWith("HTTP ") -> false to R.string.set_test_unreachable
            else -> true to R.string.set_test_ok_short
        }
    } catch (e: Exception) {
        false to R.string.set_test_unreachable
    }
}

@Composable
internal fun SettingsTab(
    profiles: List<Profile>,
    active: Profile,
    settings: AppSettings,
    installedModules: Set<String>,
    plugins: List<PluginInfo>,
    pluginsLoading: Boolean,
    pluginsOffline: Boolean,
    versionName: String,
    onSettingsChange: (AppSettings) -> Unit,
    onModulesChange: (Set<String>) -> Unit,
    onSwitch: (String) -> Unit,
    onDelete: (String) -> Unit,
    onSave: (Profile) -> Unit,
    onRefreshPlugins: () -> Unit,
    onOpenPlugins: () -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val latestActive by rememberUpdatedState(active)

    var destName by rememberSaveable { mutableStateOf(SettingsDest.OVERVIEW.name) }
    val dest = runCatching { SettingsDest.valueOf(destName) }.getOrDefault(SettingsDest.OVERVIEW)
    var searchActive by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var highlightKey by remember { mutableStateOf<String?>(null) }

    // QR-Scanner
    var showScanner by remember { mutableStateOf(false) }
    var scanFromEditor by remember { mutableStateOf(false) }
    var scanError by remember { mutableStateOf<String?>(null) }
    var pendingQr by remember { mutableStateOf<PcSetupQr?>(null) }

    // PC-Editor (Entwurf absichtlich nicht in rememberSaveable: keine Passwoerter im SavedState)
    var editorDraft by remember { mutableStateOf<ProfileDraft?>(null) }
    var editorInitial by remember { mutableStateOf<ProfileDraft?>(null) }
    var editorOriginal by remember { mutableStateOf<Profile?>(null) }
    var wakeExpanded by remember { mutableStateOf(false) }
    var delayExpanded by remember { mutableStateOf(false) }
    var editorTest by remember { mutableStateOf<ConnectionState>(ConnectionState.Idle) }
    var editorReturnDest by remember { mutableStateOf(SettingsDest.PC_LIST) }
    var showDiscardDialog by remember { mutableStateOf(false) }

    // Uebersicht / Dialoge
    var testState by remember { mutableStateOf<ConnectionState>(ConnectionState.Idle) }
    var pendingDeleteId by remember { mutableStateOf<String?>(null) }
    var pendingReset by remember { mutableStateOf<SettingsArea?>(null) }
    var pendingImport by remember { mutableStateOf<SettingsImportResult.Ok?>(null) }
    var importErrorRes by remember { mutableStateOf<Int?>(null) }
    var backupNotice by remember { mutableStateOf<String?>(null) }
    var listNotice by remember { mutableStateOf<String?>(null) }
    var pendingExport by remember { mutableStateOf("") }

    LaunchedEffect(active.id, active.host, active.port, active.user, active.pass) {
        // Aktiver PC hat gewechselt oder wurde geaendert: alten Teststand verwerfen.
        testState = ConnectionState.Idle
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null) {
            val text = pendingExport
            scope.launch {
                val written = withContext(Dispatchers.IO) {
                    runCatching {
                        val out = context.contentResolver.openOutputStream(uri)
                            ?: return@runCatching false
                        out.use { it.write(text.toByteArray(Charsets.UTF_8)) }
                        true
                    }.getOrDefault(false)
                }
                backupNotice = context.getString(
                    if (written) R.string.set_backup_saved else R.string.set_backup_save_failed,
                )
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val text = withContext(Dispatchers.IO) {
                    runCatching {
                        val input = context.contentResolver.openInputStream(uri)
                            ?: return@runCatching null
                        input.use { stream ->
                            val bytes = stream.readBytes()
                            if (bytes.size > 2_000_000) null else String(bytes, Charsets.UTF_8)
                        }
                    }.getOrNull()
                }
                if (text == null) {
                    importErrorRes = R.string.settings_backup_import_unreadable
                } else {
                    when (val result = withContext(Dispatchers.IO) { parseSettingsImport(text) }) {
                        is SettingsImportResult.Ok -> pendingImport = result
                        is SettingsImportResult.Failed -> {
                            importErrorRes = when (result.error) {
                                SettingsImportError.INVALID_JSON,
                                SettingsImportError.WRONG_FORMAT -> R.string.settings_backup_import_invalid
                                SettingsImportError.WRONG_VERSION -> R.string.settings_backup_import_version
                            }
                        }
                    }
                }
            }
        }
    }

    fun navigate(target: SettingsDest) {
        destName = target.name
        highlightKey = null
        searchActive = false
        query = ""
        scanError = null
        listNotice = null
    }

    fun openEditor(
        profile: Profile?,
        highlight: String? = null,
        returnTo: SettingsDest = SettingsDest.PC_LIST,
    ) {
        val base = profile?.toDraft() ?: ProfileDraft(id = ProfileStore.newId())
        editorDraft = base
        editorInitial = base
        editorOriginal = profile
        editorReturnDest = returnTo
        editorTest = ConnectionState.Idle
        // Bei Fehler oder Suchtreffer oeffnet sich die passende Gruppe automatisch.
        wakeExpanded = highlight == "pc_mac" || highlight == "pc_broadcast" || !base.macValid()
        delayExpanded = highlight == "pc_timer"
        scanError = null
        listNotice = null
        searchActive = false
        query = ""
        highlightKey = highlight
        destName = SettingsDest.PC_EDIT.name
    }

    fun closeEditor() {
        editorDraft = null
        editorInitial = null
        editorOriginal = null
        editorTest = ConnectionState.Idle
        pendingQr = null
        scanError = null
        highlightKey = null
        destName = editorReturnDest.name
    }

    val effectiveDest = if (dest == SettingsDest.PC_EDIT && editorDraft == null) SettingsDest.PC_LIST else dest

    fun requestBack() {
        when {
            searchActive -> if (query.isNotEmpty()) query = "" else searchActive = false
            dest == SettingsDest.PC_EDIT -> {
                if (editorDraft != null && editorDraft != editorInitial) showDiscardDialog = true
                else closeEditor()
            }
            dest != SettingsDest.OVERVIEW -> {
                destName = SettingsDest.OVERVIEW.name
                highlightKey = null
            }
            else -> onBack()
        }
    }

    fun startOverviewTest() {
        if (testState is ConnectionState.Testing) return
        val profile = active
        if (!profile.isComplete) return
        testState = ConnectionState.Testing(profile.id)
        scope.launch {
            val (ok, messageRes) = runConnectionTest(profile)
            // Veraltete Antwort verwerfen, wenn sich der aktive PC inzwischen geaendert hat.
            val now = latestActive
            val stillSame = now.id == profile.id &&
                now.host == profile.host &&
                now.port == profile.port &&
                now.user == profile.user &&
                now.pass == profile.pass
            if (stillSame) {
                testState = if (ok) {
                    ConnectionState.Success(profile.id)
                } else {
                    ConnectionState.Failed(profile.id, messageRes)
                }
            }
        }
    }

    fun startEditorTest() {
        val draft = editorDraft ?: return
        if (!draft.hostValid() || !draft.portValid()) return
        val testedDraft = draft
        val profile = draft.toProfile(editorOriginal)
        val targetId = draft.id
        editorTest = ConnectionState.Testing(targetId)
        scope.launch {
            val (ok, messageRes) = runConnectionTest(profile)
            // Nur uebernehmen, wenn der Entwurf seit dem Start unveraendert ist.
            if (editorDraft == testedDraft) {
                editorTest = if (ok) {
                    ConnectionState.Success(targetId)
                } else {
                    ConnectionState.Failed(targetId, messageRes)
                }
            }
        }
    }

    // Abgeleitete Untertitel fuer Uebersicht und Suche
    val notSetUp = stringResource(R.string.settings_profiles_not_setup)
    val pcSubtitle = if (active.isComplete) {
        "${active.name} · ${active.host}:${active.port}"
    } else {
        "${active.name} · $notSetUp"
    }
    // liveDownloads hat keinen Schalter mehr und bleibt nur fuer Backups im
    // Datenmodell; es darf die Ereignis-Zaehlung nicht verfaelschen.
    val eventCount = listOf(
        settings.liveCountdown,
        settings.liveWarnings,
        settings.liveStarting,
    ).count { it }
    val controlSubtitle = stringResource(
        R.string.set_control_sub,
        stringResource(if (settings.miniAutoStart) R.string.set_auto_start_on else R.string.set_auto_start_off),
        settings.refreshSeconds,
    )
    val notifSubtitle = when {
        settings.onlineCard && eventCount > 0 ->
            pluralStringResource(R.plurals.set_pc_events_count, eventCount, eventCount)
        settings.onlineCard -> stringResource(R.string.set_notif_pc_only)
        eventCount > 0 -> pluralStringResource(R.plurals.set_events_count, eventCount, eventCount)
        else -> stringResource(R.string.set_notif_all_off)
    }
    val appearanceSubtitle = "${themeModeText(settings.themeMode)} · ${paletteModeText(settings.paletteMode)}"

    // Suchindex erst bauen, wenn wirklich gesucht wird (spart Ressourcen-Lookups
    // bei jeder Recomposition der Einstellungen).
    val searchSections = if (searchActive && query.isNotBlank()) listOf(
        SettingsSearchSection(
            title = stringResource(R.string.set_page_pcs),
            entries = listOf(
                SettingsSearchEntry(
                    key = "profiles",
                    title = stringResource(R.string.set_page_pcs),
                    subtitle = pcSubtitle,
                    section = stringResource(R.string.set_page_pcs),
                    aliases = "PC-Profile Profil wechseln",
                ),
                SettingsSearchEntry(
                    key = "test_connection",
                    title = stringResource(R.string.settings_test_connection),
                    subtitle = stringResource(R.string.settings_test_connection_sub),
                    section = stringResource(R.string.set_page_pcs),
                    aliases = "Verbindung prüfen Erreichbarkeit",
                ),
                SettingsSearchEntry(
                    key = "pc_add",
                    title = stringResource(R.string.set_pc_add_button),
                    subtitle = stringResource(R.string.set_pc_qr_hint),
                    section = stringResource(R.string.set_page_pcs),
                    aliases = "Neuer PC einrichten QR",
                ),
                SettingsSearchEntry(
                    key = "pc_edit",
                    title = stringResource(R.string.set_page_pc_edit),
                    subtitle = active.name,
                    section = stringResource(R.string.set_page_pcs),
                    aliases = "PC ändern Profil",
                ),
                SettingsSearchEntry(
                    key = "pc_timer",
                    title = stringResource(R.string.set_pc_timer),
                    subtitle = stringResource(R.string.set_pc_timer_value, active.defaultDelay),
                    section = stringResource(R.string.set_page_pcs),
                    aliases = "Timer Verzögerung Herunterfahren",
                ),
                SettingsSearchEntry(
                    key = "pc_mac",
                    title = stringResource(R.string.set_pc_mac),
                    subtitle = active.mac,
                    section = stringResource(R.string.set_page_pcs),
                    aliases = "WoL Wake-on-LAN",
                ),
                SettingsSearchEntry(
                    key = "pc_broadcast",
                    title = stringResource(R.string.set_pc_broadcast),
                    subtitle = active.broadcast,
                    section = stringResource(R.string.set_page_pcs),
                    aliases = "WoL Broadcast",
                ),
                SettingsSearchEntry(
                    key = "pc_mini_port",
                    title = stringResource(R.string.settings_mini_port),
                    subtitle = active.miniPort,
                    section = stringResource(R.string.set_page_pcs),
                    aliases = "Mini-Agent",
                ),
            ),
        ),
        SettingsSearchSection(
            title = stringResource(R.string.set_page_control),
            entries = listOf(
                SettingsSearchEntry(
                    key = "control_mini_auto_start",
                    title = stringResource(R.string.set_control_service),
                    subtitle = stringResource(R.string.set_control_service_sub),
                    section = stringResource(R.string.set_page_control),
                    aliases = "Service automatisch starten Autostart Mini-Agent",
                ),
                SettingsSearchEntry(
                    key = "control_refresh",
                    title = stringResource(R.string.set_control_refresh),
                    subtitle = stringResource(R.string.settings_refresh_value, settings.refreshSeconds),
                    section = stringResource(R.string.set_page_control),
                    aliases = "Status-Aktualisierung Intervall Aktualisierung",
                ),
            ),
        ),
        SettingsSearchSection(
            title = stringResource(R.string.set_page_notifications),
            entries = listOf(
                SettingsSearchEntry(
                    key = "online_card",
                    title = stringResource(R.string.set_notif_status),
                    subtitle = stringResource(R.string.set_notif_status_sub),
                    section = stringResource(R.string.set_page_notifications),
                    aliases = "Dauerkarte Live-Karte Statusleiste",
                ),
                SettingsSearchEntry(
                    key = "live_countdown",
                    title = stringResource(R.string.set_notif_countdown),
                    subtitle = stringResource(R.string.set_notif_countdown_sub),
                    section = stringResource(R.string.set_page_notifications),
                    aliases = "Live-Karte Countdown Timer",
                ),
                SettingsSearchEntry(
                    key = "live_warnings",
                    title = stringResource(R.string.set_notif_warnings),
                    subtitle = stringResource(R.string.set_notif_warnings_sub),
                    section = stringResource(R.string.set_page_notifications),
                    aliases = "Live-Karte Warnungen",
                ),
                SettingsSearchEntry(
                    key = "live_starting",
                    title = stringResource(R.string.set_notif_starting),
                    subtitle = stringResource(R.string.set_notif_starting_sub),
                    section = stringResource(R.string.set_page_notifications),
                    aliases = "Live-Karte Startphase Start",
                ),
            ),
        ),
        SettingsSearchSection(
            title = stringResource(R.string.set_page_appearance),
            entries = listOf(
                SettingsSearchEntry(
                    key = "theme",
                    title = stringResource(R.string.set_appearance_brightness),
                    subtitle = themeModeText(settings.themeMode),
                    section = stringResource(R.string.set_page_appearance),
                    aliases = "Design-Stil Hell Dunkel System Farbschema",
                ),
                SettingsSearchEntry(
                    key = "palette",
                    title = stringResource(R.string.set_appearance_design),
                    subtitle = paletteModeText(settings.paletteMode),
                    section = stringResource(R.string.set_page_appearance),
                    aliases = "Design-Stil Debug Polygon Material You One UI",
                ),
                SettingsSearchEntry(
                    key = "accent",
                    title = stringResource(
                        R.string.set_appearance_accent_label,
                        accentColorText(settings.accentColor),
                    ),
                    subtitle = accentColorText(settings.accentColor),
                    section = stringResource(R.string.set_page_appearance),
                    aliases = "Farbe Akzent",
                ),
                SettingsSearchEntry(
                    key = "tile_columns",
                    title = stringResource(R.string.set_appearance_columns),
                    subtitle = stringResource(R.string.set_appearance_columns_sub),
                    section = stringResource(R.string.set_page_appearance),
                    aliases = "Kachelanzahl Spalten",
                ),
                SettingsSearchEntry(
                    key = "game_rating",
                    title = stringResource(R.string.games_rating_stars),
                    subtitle = stringResource(R.string.games_rating_stars_hint),
                    section = stringResource(R.string.set_page_appearance),
                ),
            ),
        ),
        SettingsSearchSection(
            title = stringResource(R.string.set_page_plugins),
            entries = listOf(
                SettingsSearchEntry(
                    key = "plugins_manage",
                    title = stringResource(R.string.set_plugins_manage),
                    subtitle = stringResource(R.string.set_plugins_manage_sub),
                    section = stringResource(R.string.set_page_plugins),
                    aliases = "PC-Apps Seite PC-App Übersicht",
                ),
                SettingsSearchEntry(
                    key = "plugin_auto_close",
                    title = stringResource(R.string.set_plugins_autoclose),
                    subtitle = stringResource(R.string.set_plugins_autoclose_sub),
                    section = stringResource(R.string.set_page_plugins),
                    aliases = "Manager offen lassen Auto-Close Details schließen",
                ),
            ),
        ),
        SettingsSearchSection(
            title = stringResource(R.string.set_page_history),
            entries = listOf(
                SettingsSearchEntry(
                    key = "history",
                    title = stringResource(R.string.set_history_heading),
                    subtitle = stringResource(R.string.set_history_sub, settings.historyLines),
                    section = stringResource(R.string.set_page_history),
                    aliases = "Aufbewahrung im Verlauf Logzeilen agent.log",
                ),
            ),
        ),
        SettingsSearchSection(
            title = stringResource(R.string.set_page_backup),
            entries = listOf(
                SettingsSearchEntry(
                    key = "backup_export",
                    title = stringResource(R.string.settings_backup_export),
                    subtitle = stringResource(R.string.set_backup_export_sub),
                    section = stringResource(R.string.set_page_backup),
                    aliases = "Sicherung Export JSON",
                ),
                SettingsSearchEntry(
                    key = "backup_import",
                    title = stringResource(R.string.settings_backup_import),
                    subtitle = stringResource(R.string.set_backup_import_sub),
                    section = stringResource(R.string.set_page_backup),
                    aliases = "Sicherung Import JSON",
                ),
                SettingsSearchEntry(
                    key = "backup_reset",
                    title = stringResource(R.string.set_backup_reset_heading),
                    subtitle = stringResource(R.string.set_backup_reset_note),
                    section = stringResource(R.string.set_page_backup),
                    aliases = "Zurücksetzen Standardwerte Reset",
                ),
            ),
        ),
        SettingsSearchSection(
            title = stringResource(R.string.set_page_about),
            entries = listOf(
                SettingsSearchEntry(
                    key = "about",
                    title = stringResource(R.string.set_about_section),
                    subtitle = stringResource(R.string.set_about_app_sub, versionName),
                    section = stringResource(R.string.set_page_about),
                    aliases = "Über die App App-Info",
                ),
                SettingsSearchEntry(
                    key = "updates",
                    title = stringResource(R.string.set_updates_check),
                    subtitle = "",
                    section = stringResource(R.string.set_page_about),
                    aliases = "App-Update Aktualisierungen GitHub",
                ),
                SettingsSearchEntry(
                    key = "install_method",
                    title = stringResource(R.string.set_updates_install_method),
                    subtitle = stringResource(
                        if (settings.updateInstallMethod == UpdateInstallMethod.SHIZUKU) {
                            R.string.set_updates_method_shizuku
                        } else {
                            R.string.set_updates_method_system
                        },
                    ),
                    section = stringResource(R.string.set_page_about),
                    aliases = "Update Installation Shizuku System",
                ),
                SettingsSearchEntry(
                    key = "github",
                    title = stringResource(R.string.set_about_github_row),
                    subtitle = "https://github.com/ege16tan/pc-steuerung",
                    section = stringResource(R.string.set_page_about),
                    aliases = "Repository GitHub",
                ),
            ),
        ),
    ) else emptyList()

    fun selectSearchEntry(entry: SettingsSearchEntry) {
        val key = entry.key
        val wasPage = when (key) {
            "profiles", "test_connection", "pc_add" -> SettingsDest.PC_LIST
            "pc_edit", "pc_timer", "pc_mac", "pc_broadcast", "pc_mini_port" -> SettingsDest.PC_EDIT
            "control_mini_auto_start", "control_refresh" -> SettingsDest.CONTROL
            "online_card", "live_countdown", "live_warnings", "live_starting" ->
                SettingsDest.NOTIFICATIONS
            "theme", "palette", "accent", "tile_columns", "game_rating" -> SettingsDest.APPEARANCE
            "plugins_manage", "plugin_auto_close" -> SettingsDest.PLUGINS
            "history" -> SettingsDest.HISTORY
            "backup_export", "backup_import", "backup_reset" -> SettingsDest.BACKUP
            else -> SettingsDest.ABOUT
        }
        searchActive = false
        query = ""
        if (wasPage == SettingsDest.PC_EDIT) {
            openEditor(active, key)
        } else {
            highlightKey = key
            destName = wasPage.name
        }
    }

    if (showScanner) {
        QrScannerScreen(
            title = stringResource(R.string.set_pc_qr_scan),
            onResult = { raw ->
                showScanner = false
                val qr = parsePcSetupQr(raw)
                if (qr == null) {
                    scanError = context.getString(R.string.set_pc_qr_invalid)
                } else if (scanFromEditor) {
                    pendingQr = qr
                } else {
                    // Neues Formular vorausgefuellt; angelegt wird erst beim Speichern.
                    val qrDraft = ProfileDraft(
                        id = ProfileStore.newId(),
                        name = qr.name,
                        host = qr.host,
                        port = qr.port.toString(),
                        user = qr.user.orEmpty(),
                        pass = qr.password.orEmpty(),
                    )
                    editorDraft = qrDraft
                    editorInitial = ProfileDraft(id = qrDraft.id)
                    editorOriginal = null
                    editorTest = ConnectionState.Idle
                    wakeExpanded = false
                    delayExpanded = false
                    listNotice = null
                    scanError = null
                    highlightKey = null
                    destName = SettingsDest.PC_EDIT.name
                }
            },
            onClose = { showScanner = false },
        )
        return
    }

    BackHandler { requestBack() }

    Column(modifier = Modifier.fillMaxSize()) {
        SettingsTopBar(
            searchActive = searchActive,
            query = query,
            onQueryChange = { query = it },
            onOpenSearch = {
                searchActive = true
                query = ""
            },
            onCloseSearch = {
                searchActive = false
                query = ""
            },
            onBack = { requestBack() },
        )

        Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
            if (searchActive && query.isNotBlank()) {
                SettingsSearchResults(
                    palette = settings.paletteMode,
                    results = searchSettings(searchSections, query),
                    onClearQuery = { query = "" },
                    onSelect = { entry -> selectSearchEntry(entry) },
                )
            } else {
                when (effectiveDest) {
                    SettingsDest.OVERVIEW -> SettingsOverviewPage(
                        active = active,
                        palette = settings.paletteMode,
                        pcSubtitle = pcSubtitle,
                        controlSubtitle = controlSubtitle,
                        notifSubtitle = notifSubtitle,
                        appearanceSubtitle = appearanceSubtitle,
                        historyLines = settings.historyLines,
                        testState = testState,
                        onTest = { startOverviewTest() },
                        onEditActive = { openEditor(active, returnTo = SettingsDest.OVERVIEW) },
                        onOpenPcs = { navigate(SettingsDest.PC_LIST) },
                        onOpenControl = { navigate(SettingsDest.CONTROL) },
                        onOpenNotifications = { navigate(SettingsDest.NOTIFICATIONS) },
                        onOpenAppearance = { navigate(SettingsDest.APPEARANCE) },
                        onOpenPlugins = { navigate(SettingsDest.PLUGINS) },
                        onOpenHistory = { navigate(SettingsDest.HISTORY) },
                        onOpenBackup = { navigate(SettingsDest.BACKUP) },
                        onOpenAbout = { navigate(SettingsDest.ABOUT) },
                    )

                    SettingsDest.PC_LIST -> PcListPage(
                        profiles = profiles,
                        active = active,
                        palette = settings.paletteMode,
                        highlightKey = highlightKey,
                        scanError = scanError,
                        listNotice = listNotice,
                        onSwitch = { id ->
                            listNotice = null
                            onSwitch(id)
                        },
                        onEdit = { profile -> openEditor(profile) },
                        onAdd = { openEditor(null) },
                        onScan = {
                            scanFromEditor = false
                            scanError = null
                            showScanner = true
                        },
                    )

                    SettingsDest.PC_EDIT -> {
                        val draft = editorDraft
                        val initial = editorInitial
                        if (draft == null || initial == null) {
                            Box(modifier = Modifier.fillMaxSize())
                        } else {
                            PcEditorPage(
                                draft = draft,
                                initial = initial,
                                original = editorOriginal,
                                profilesCount = profiles.size,
                                palette = settings.paletteMode,
                                highlightKey = highlightKey,
                                wakeExpanded = wakeExpanded,
                                delayExpanded = delayExpanded,
                                testState = editorTest.takeIf { it.targetId == draft.id }
                                    ?: ConnectionState.Idle,
                                scanError = scanError,
                                onWakeExpandedChange = { wakeExpanded = it },
                                onDelayExpandedChange = { delayExpanded = it },
                                onUpdate = { updated ->
                                    if (updated != editorDraft) {
                                        editorDraft = updated
                                        editorTest = ConnectionState.Idle
                                    }
                                },
                                onTest = { startEditorTest() },
                                onScan = {
                                    scanFromEditor = true
                                    scanError = null
                                    showScanner = true
                                },
                                onSave = {
                                    onSave(draft.toProfile(editorOriginal))
                                    val savedIsNew = editorOriginal == null
                                    closeEditor()
                                    listNotice = context.getString(R.string.set_pc_saved)
                                    if (savedIsNew) highlightKey = null
                                },
                                onRemoveRequest = {
                                    editorOriginal?.let { pendingDeleteId = it.id }
                                },
                                onBack = { requestBack() },
                            )
                        }
                    }

                    SettingsDest.CONTROL -> ControlPage(
                        settings = settings,
                        active = active,
                        palette = settings.paletteMode,
                        highlightKey = highlightKey,
                        onSettingsChange = onSettingsChange,
                        onEditPc = {
                            openEditor(active, highlight = "pc_mini_port", returnTo = SettingsDest.CONTROL)
                        },
                    )

                    SettingsDest.NOTIFICATIONS -> NotificationsPage(
                        settings = settings,
                        palette = settings.paletteMode,
                        highlightKey = highlightKey,
                        onSettingsChange = onSettingsChange,
                    )

                    SettingsDest.APPEARANCE -> AppearancePage(
                        settings = settings,
                        palette = settings.paletteMode,
                        highlightKey = highlightKey,
                        onSettingsChange = onSettingsChange,
                    )

                    SettingsDest.PLUGINS -> PluginsPage(
                        settings = settings,
                        palette = settings.paletteMode,
                        plugins = plugins,
                        loading = pluginsLoading,
                        offline = pluginsOffline,
                        highlightKey = highlightKey,
                        onSettingsChange = onSettingsChange,
                        onOpenPlugins = onOpenPlugins,
                        onRefreshPlugins = onRefreshPlugins,
                    )

                    SettingsDest.HISTORY -> HistoryPageSettings(
                        settings = settings,
                        palette = settings.paletteMode,
                        highlightKey = highlightKey,
                        onSettingsChange = onSettingsChange,
                    )

                    SettingsDest.BACKUP -> BackupPage(
                        palette = settings.paletteMode,
                        highlightKey = highlightKey,
                        backupNotice = backupNotice,
                        onExport = {
                            pendingExport = settingsExportJson(
                                settings = settings,
                                modules = installedModules,
                                exportedAt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date()),
                            )
                            backupNotice = null
                            importErrorRes = null
                            exportLauncher.launch(settingsExportFileName())
                        },
                        onImport = {
                            backupNotice = null
                            importErrorRes = null
                            importLauncher.launch(arrayOf("*/*"))
                        },
                        onResetRequest = { area -> pendingReset = area },
                    )

                    SettingsDest.ABOUT -> AboutPage(
                        versionName = versionName,
                        settings = settings,
                        palette = settings.paletteMode,
                        highlightKey = highlightKey,
                        onSettingsChange = onSettingsChange,
                    )
                }
            }
        }
    }

    // --- Dialoge ---

    if (showDiscardDialog) {
        AlertDialog(
            onDismissRequest = { showDiscardDialog = false },
            title = { Text(stringResource(R.string.set_discard_title)) },
            text = { Text(stringResource(R.string.set_discard_text)) },
            confirmButton = {
                TextButton(onClick = {
                    showDiscardDialog = false
                    closeEditor()
                }) { Text(stringResource(R.string.set_discard_apply)) }
            },
            dismissButton = {
                TextButton(onClick = { showDiscardDialog = false }) {
                    Text(stringResource(R.string.set_discard_keep))
                }
            },
        )
    }

    pendingQr?.let { qr ->
        AlertDialog(
            onDismissRequest = { pendingQr = null },
            title = { Text(stringResource(R.string.set_pc_qr_replace_title)) },
            text = { Text(stringResource(R.string.set_pc_qr_replace_text)) },
            confirmButton = {
                TextButton(onClick = {
                    editorDraft = editorDraft?.let { applyQrToDraft(qr, it) }
                    editorTest = ConnectionState.Idle
                    wakeExpanded = false
                    pendingQr = null
                }) { Text(stringResource(R.string.set_pc_qr_replace_apply)) }
            },
            dismissButton = {
                TextButton(onClick = { pendingQr = null }) {
                    Text(stringResource(R.string.settings_reset_cancel))
                }
            },
        )
    }

    pendingDeleteId?.let { id ->
        val target = profiles.firstOrNull { it.id == id }
        if (target != null) {
            val deletingActive = id == active.id
            val successor = profiles.firstOrNull { it.id != id }?.name.orEmpty()
            AlertDialog(
                onDismissRequest = { pendingDeleteId = null },
                title = { Text(stringResource(R.string.set_pc_remove_title, target.name)) },
                text = {
                    Text(
                        if (deletingActive) {
                            stringResource(R.string.set_pc_remove_text_active, successor)
                        } else {
                            stringResource(R.string.set_pc_remove_text)
                        },
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        pendingDeleteId = null
                        onDelete(id)
                        if (effectiveDest == SettingsDest.PC_EDIT) closeEditor()
                    }) {
                        Text(
                            text = stringResource(R.string.set_pc_remove_apply),
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                },
                dismissButton = {
                    TextButton(onClick = { pendingDeleteId = null }) {
                        Text(stringResource(R.string.settings_reset_cancel))
                    }
                },
            )
        }
    }

    pendingReset?.let { area ->
        val areaLabel = settingsAreaLabel(area)
        AlertDialog(
            onDismissRequest = { pendingReset = null },
            title = { Text(stringResource(R.string.settings_reset_title, areaLabel)) },
            text = { Text(resetAreaMessage(area)) },
            confirmButton = {
                TextButton(onClick = {
                    onSettingsChange(resetSettingsArea(settings, area))
                    backupNotice = context.getString(R.string.set_reset_done, areaLabel)
                    pendingReset = null
                }) { Text(stringResource(R.string.settings_reset)) }
            },
            dismissButton = {
                TextButton(onClick = { pendingReset = null }) {
                    Text(stringResource(R.string.settings_reset_cancel))
                }
            },
        )
    }

    pendingImport?.let { result ->
        AlertDialog(
            onDismissRequest = { pendingImport = null },
            title = { Text(stringResource(R.string.settings_backup_import_title)) },
            text = { Text(stringResource(R.string.set_backup_import_confirm_text)) },
            confirmButton = {
                TextButton(onClick = {
                    onSettingsChange(result.settings)
                    onModulesChange(result.modules)
                    val base = context.getString(R.string.set_backup_imported)
                    backupNotice = if (result.profilesIgnored) {
                        base + " " + context.getString(R.string.set_backup_profiles_skipped)
                    } else {
                        base
                    }
                    pendingImport = null
                }) { Text(stringResource(R.string.settings_backup_import_apply)) }
            },
            dismissButton = {
                TextButton(onClick = { pendingImport = null }) {
                    Text(stringResource(R.string.settings_reset_cancel))
                }
            },
        )
    }

    importErrorRes?.let { res ->
        AlertDialog(
            onDismissRequest = { importErrorRes = null },
            title = { Text(stringResource(R.string.settings_backup_import)) },
            text = { Text(stringResource(res)) },
            confirmButton = {
                TextButton(onClick = { importErrorRes = null }) {
                    Text(stringResource(android.R.string.ok))
                }
            },
        )
    }
}

// ---------------------------------------------------------------------------
// Grundbausteine (auch von AppUpdater.kt genutzt)
// ---------------------------------------------------------------------------

private fun cardShape(palette: PaletteMode): RoundedCornerShape = when (palette) {
    PaletteMode.MATERIAL_YOU -> RoundedCornerShape(24.dp)
    PaletteMode.ONE_UI -> RoundedCornerShape(20.dp)
    PaletteMode.POLYGON -> RoundedCornerShape(16.dp)
}

@Composable
internal fun SettingsCard(
    palette: PaletteMode,
    modifier: Modifier = Modifier,
    highlighted: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = cardShape(palette)
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .polygonCard(shape)
            .then(
                if (highlighted) {
                    Modifier.border(1.5.dp, MaterialTheme.colorScheme.primary, shape)
                } else {
                    Modifier
                },
            ),
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(content = content)
    }
}

@Composable
internal fun SettingsDivider(startIndent: Dp = 14.dp, endIndent: Dp = 14.dp) {
    HorizontalDivider(
        modifier = Modifier.padding(start = startIndent, end = endIndent),
        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.16f),
    )
}

@Composable
private fun SettingsPageTitle(text: String) {
    Text(
        text = text,
        modifier = Modifier.padding(start = 6.dp, top = 2.dp, bottom = 14.dp),
        fontSize = 32.sp,
        lineHeight = 40.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.5).sp,
        color = MaterialTheme.colorScheme.onBackground,
    )
}

@Composable
private fun SettingsGroupLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        modifier = modifier.padding(start = 12.dp, bottom = 8.dp),
        color = MaterialTheme.colorScheme.primary,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.SemiBold,
    )
}

@Composable
internal fun SettingsNote(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    Text(
        text = text,
        modifier = modifier,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        color = color,
    )
}

@Composable
private fun SettingsIconBadge(icon: ImageVector) {
    Surface(
        modifier = Modifier.size(36.dp),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun SettingsTrailingChevron() {
    Icon(
        imageVector = ExpressiveIcons.Next,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(18.dp),
    )
}

@Composable
internal fun SettingsNavRow(
    title: String,
    subtitle: String = "",
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    trailingText: String? = null,
    trailingHighlight: Boolean = false,
    showChevron: Boolean = true,
    external: Boolean = false,
    loading: Boolean = false,
    highlighted: Boolean = false,
    enabled: Boolean = true,
) {
    val highlightColor by animateColorAsState(
        targetValue = if (highlighted) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)
        } else {
            Color.Transparent
        },
        animationSpec = tween(180),
        label = "settingsRowHighlight",
    )
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = if (subtitle.isEmpty()) 56.dp else 68.dp)
            .background(highlightColor)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            SettingsIconBadge(icon)
            Spacer(modifier = Modifier.width(12.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = 16.sp,
                lineHeight = 22.sp,
                fontWeight = FontWeight.Medium,
                color = if (enabled) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
            if (subtitle.isNotEmpty()) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    fontSize = 14.sp,
                    lineHeight = 19.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (loading) {
            Spacer(modifier = Modifier.width(8.dp))
            LoadingIndicator(modifier = Modifier.size(20.dp))
        } else {
            if (trailingText != null) {
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = trailingText,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (trailingHighlight) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
            if (external) {
                Spacer(modifier = Modifier.width(8.dp))
                Icon(
                    imageVector = ExpressiveIcons.External,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            } else if (showChevron) {
                Spacer(modifier = Modifier.width(8.dp))
                SettingsTrailingChevron()
            }
        }
    }
}

@Composable
internal fun SettingsInfoRow(
    title: String,
    subtitle: String = "",
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = if (subtitle.isEmpty()) 56.dp else 68.dp)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            SettingsIconBadge(icon)
            Spacer(modifier = Modifier.width(12.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = 16.sp,
                lineHeight = 22.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (subtitle.isNotEmpty()) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    fontSize = 14.sp,
                    lineHeight = 19.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
internal fun SettingsActionRow(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    loading: Boolean = false,
    highlighted: Boolean = false,
) {
    val highlightColor by animateColorAsState(
        targetValue = if (highlighted) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)
        } else {
            Color.Transparent
        },
        animationSpec = tween(180),
        label = "settingsActionHighlight",
    )
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .background(highlightColor)
            .clickable(enabled = enabled && !loading, role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (loading) {
            LoadingIndicator(modifier = Modifier.size(20.dp))
            Spacer(modifier = Modifier.width(8.dp))
        } else if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
        }
        Text(
            text = text,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SettingsToggleRow(
    title: String,
    subtitle: String = "",
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    highlighted: Boolean = false,
) {
    val highlightColor by animateColorAsState(
        targetValue = if (highlighted) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)
        } else {
            Color.Transparent
        },
        animationSpec = tween(180),
        label = "settingsToggleHighlight",
    )
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = if (subtitle.isEmpty()) 56.dp else 68.dp)
            .background(highlightColor)
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = onCheckedChange,
            )
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            SettingsIconBadge(icon)
            Spacer(modifier = Modifier.width(12.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = 16.sp,
                lineHeight = 22.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (subtitle.isNotEmpty()) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    fontSize = 14.sp,
                    lineHeight = 19.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(modifier = Modifier.width(8.dp))
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

@Composable
internal fun SettingsRadioRow(
    title: String,
    subtitle: String = "",
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = if (subtitle.isEmpty()) 56.dp else 68.dp)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = 16.sp,
                lineHeight = 22.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (subtitle.isNotEmpty()) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    fontSize = 14.sp,
                    lineHeight = 19.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(modifier = Modifier.width(8.dp))
        RadioButton(selected = selected, onClick = null)
    }
}

@Composable
private fun <T> SettingsSegmented(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        options.forEach { (value, label) ->
            val isSelected = value == selected
            val shape = RoundedCornerShape(24.dp)
            Row(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clip(shape)
                    .background(
                        if (isSelected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                    )
                    .selectable(selected = isSelected, role = Role.RadioButton, onClick = { onSelect(value) })
                    .padding(horizontal = 6.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (isSelected) {
                    Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                }
                Text(
                    text = label,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (isSelected) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun SettingsPillButton(
    text: String,
    icon: ImageVector?,
    primary: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val container = if (primary) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondaryContainer
    val content = if (primary) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSecondaryContainer
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(RoundedCornerShape(32.dp))
            .background(container)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = content,
                modifier = Modifier.size(20.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
        }
        Text(
            text = text,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            color = content,
        )
    }
}

// ---------------------------------------------------------------------------
// Top-Bar mit Suche
// ---------------------------------------------------------------------------

@Composable
private fun SettingsTopBar(
    searchActive: Boolean,
    query: String,
    onQueryChange: (String) -> Unit,
    onOpenSearch: () -> Unit,
    onCloseSearch: () -> Unit,
    onBack: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (searchActive) {
            IconButton(onClick = onCloseSearch) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.action_back),
                )
            }
            Surface(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp)
                    .heightIn(min = 48.dp),
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)),
            ) {
                val focusRequester = remember { FocusRequester() }
                val keyboard = LocalSoftwareKeyboardController.current
                LaunchedEffect(Unit) {
                    runCatching { focusRequester.requestFocus() }
                    keyboard?.show()
                }
                Row(
                    modifier = Modifier.padding(start = 12.dp, end = 0.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (query.isEmpty()) {
                            Text(
                                text = stringResource(R.string.settings_search),
                                fontSize = 15.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        BasicTextField(
                            value = query,
                            onValueChange = onQueryChange,
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(focusRequester),
                            singleLine = true,
                            textStyle = TextStyle(
                                fontSize = 15.sp,
                                color = MaterialTheme.colorScheme.onSurface,
                            ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        )
                    }
                    if (query.isNotEmpty()) {
                        IconButton(
                            onClick = { onQueryChange("") },
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = stringResource(R.string.settings_search_clear),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    } else {
                        Spacer(modifier = Modifier.width(12.dp))
                    }
                }
            }
        } else {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.action_back),
                )
            }
            Spacer(modifier = Modifier.weight(1f))
            IconButton(onClick = onOpenSearch) {
                Icon(
                    imageVector = Icons.Default.Search,
                    contentDescription = stringResource(R.string.settings_search),
                )
            }
        }
    }
}

@Composable
private fun SettingsSearchResults(
    palette: PaletteMode,
    results: List<SettingsSearchSection>,
    onClearQuery: () -> Unit,
    onSelect: (SettingsSearchEntry) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(top = 4.dp, bottom = 32.dp),
    ) {
        if (results.isEmpty()) {
            Column(modifier = Modifier.padding(start = 12.dp, top = 12.dp)) {
                SettingsNote(text = stringResource(R.string.settings_search_empty))
                TextButton(
                    onClick = { onClearQuery() },
                    contentPadding = PaddingValues(horizontal = 0.dp),
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.settings_search_clear))
                }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                results.forEach { section ->
                    Column {
                        SettingsGroupLabel(section.title, modifier = Modifier.padding(top = 4.dp))
                        SettingsCard(palette = palette) {
                            section.entries.forEachIndexed { index, entry ->
                                if (index > 0) SettingsDivider()
                                SettingsNavRow(
                                    title = entry.title,
                                    subtitle = entry.subtitle,
                                    onClick = { onSelect(entry) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Uebersicht
// ---------------------------------------------------------------------------

@Composable
private fun SettingsOverviewPage(
    active: Profile,
    palette: PaletteMode,
    pcSubtitle: String,
    controlSubtitle: String,
    notifSubtitle: String,
    appearanceSubtitle: String,
    historyLines: Int,
    testState: ConnectionState,
    onTest: () -> Unit,
    onEditActive: () -> Unit,
    onOpenPcs: () -> Unit,
    onOpenControl: () -> Unit,
    onOpenNotifications: () -> Unit,
    onOpenAppearance: () -> Unit,
    onOpenPlugins: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenBackup: () -> Unit,
    onOpenAbout: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(bottom = 32.dp),
    ) {
        SettingsPageTitle(stringResource(R.string.settings_title))
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            SettingsCard(palette = palette) {
                SettingsNavRow(
                    title = stringResource(R.string.set_page_pcs),
                    subtitle = pcSubtitle,
                    icon = ExpressiveIcons.Computer,
                    onClick = onOpenPcs,
                )
                SettingsDivider()
                OverviewTestArea(
                    activeId = active.id,
                    testState = testState,
                    onTest = onTest,
                    onEdit = onEditActive,
                )
            }

            SettingsCard(palette = palette) {
                SettingsNavRow(
                    title = stringResource(R.string.set_page_control),
                    subtitle = controlSubtitle,
                    icon = ExpressiveIcons.Tune,
                    onClick = onOpenControl,
                )
                SettingsDivider()
                SettingsNavRow(
                    title = stringResource(R.string.set_page_notifications),
                    subtitle = notifSubtitle,
                    icon = ExpressiveIcons.Bell,
                    onClick = onOpenNotifications,
                )
                SettingsDivider()
                SettingsNavRow(
                    title = stringResource(R.string.set_page_appearance),
                    subtitle = appearanceSubtitle,
                    icon = ExpressiveIcons.Palette,
                    onClick = onOpenAppearance,
                )
                SettingsDivider()
                SettingsNavRow(
                    title = stringResource(R.string.set_page_plugins),
                    subtitle = stringResource(R.string.set_plugins_sub),
                    icon = ExpressiveIcons.Extension,
                    onClick = onOpenPlugins,
                )
                SettingsDivider()
                SettingsNavRow(
                    title = stringResource(R.string.set_page_history),
                    subtitle = stringResource(R.string.set_history_sub, historyLines),
                    icon = ExpressiveIcons.History,
                    onClick = onOpenHistory,
                )
            }

            SettingsCard(palette = palette) {
                SettingsNavRow(
                    title = stringResource(R.string.set_page_backup),
                    subtitle = stringResource(R.string.set_backup_sub),
                    icon = ExpressiveIcons.Backup,
                    onClick = onOpenBackup,
                )
                SettingsDivider()
                SettingsNavRow(
                    title = stringResource(R.string.set_page_about),
                    subtitle = stringResource(R.string.set_about_sub),
                    icon = ExpressiveIcons.Info,
                    onClick = onOpenAbout,
                )
            }
        }
    }
}

@Composable
private fun OverviewTestArea(
    activeId: String,
    testState: ConnectionState,
    onTest: () -> Unit,
    onEdit: () -> Unit,
) {
    val state = if (testState.targetId == activeId) testState else ConnectionState.Idle
    when (state) {
        is ConnectionState.Idle -> SettingsActionRow(
            text = stringResource(R.string.settings_test_connection),
            icon = ExpressiveIcons.Activity,
            onClick = onTest,
        )

        is ConnectionState.Testing -> Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .padding(horizontal = 14.dp, vertical = 10.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LoadingIndicator(modifier = Modifier.size(20.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = stringResource(R.string.set_test_testing),
                fontSize = 14.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        is ConnectionState.Success -> SettingsActionRow(
            text = stringResource(R.string.set_test_success),
            icon = Icons.Default.Check,
            onClick = onTest,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )

        is ConnectionState.Failed -> Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
        ) {
            Text(
                text = stringResource(state.messageRes),
                fontSize = 14.sp,
                lineHeight = 20.sp,
                color = MaterialTheme.colorScheme.error,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(
                    onClick = onTest,
                    contentPadding = PaddingValues(horizontal = 10.dp),
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.set_test_retry))
                }
                TextButton(
                    onClick = onEdit,
                    contentPadding = PaddingValues(horizontal = 10.dp),
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.set_test_edit_pc))
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Meine PCs
// ---------------------------------------------------------------------------

@Composable
private fun PcListPage(
    profiles: List<Profile>,
    active: Profile,
    palette: PaletteMode,
    highlightKey: String?,
    scanError: String?,
    listNotice: String?,
    onSwitch: (String) -> Unit,
    onEdit: (Profile) -> Unit,
    onAdd: () -> Unit,
    onScan: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(bottom = 32.dp),
    ) {
        SettingsPageTitle(stringResource(R.string.set_page_pcs))
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (listNotice != null) {
                SettingsNote(
                    text = listNotice,
                    modifier = Modifier.padding(horizontal = 6.dp),
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            if (scanError != null) {
                SettingsNote(
                    text = scanError,
                    modifier = Modifier.padding(horizontal = 6.dp),
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Column {
                SettingsGroupLabel(stringResource(R.string.set_pc_list_heading))
                SettingsCard(palette = palette) {
                    profiles.forEachIndexed { index, profile ->
                        if (index > 0) SettingsDivider()
                        PcListRow(
                            profile = profile,
                            isActive = profile.id == active.id,
                            highlighted = highlightKey == "profiles" && profile.id == active.id,
                            onSwitch = { onSwitch(profile.id) },
                            onEdit = { onEdit(profile) },
                        )
                    }
                }
            }
            SettingsNote(
                text = stringResource(R.string.set_pc_list_note),
                modifier = Modifier.padding(horizontal = 6.dp),
            )
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SettingsPillButton(
                    text = stringResource(R.string.set_pc_qr_scan),
                    icon = ExpressiveIcons.Qr,
                    primary = true,
                    onClick = onScan,
                )
                SettingsPillButton(
                    text = stringResource(R.string.set_pc_add_button),
                    icon = ExpressiveIcons.Plus,
                    primary = false,
                    onClick = onAdd,
                )
            }
            SettingsNote(
                text = stringResource(R.string.set_pc_qr_hint),
                modifier = Modifier.padding(horizontal = 6.dp),
            )
        }
    }
}

@Composable
private fun PcListRow(
    profile: Profile,
    isActive: Boolean,
    highlighted: Boolean,
    onSwitch: () -> Unit,
    onEdit: () -> Unit,
) {
    val highlightColor by animateColorAsState(
        targetValue = if (highlighted) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)
        } else {
            Color.Transparent
        },
        animationSpec = tween(180),
        label = "pcListRowHighlight",
    )
    val line = if (profile.isComplete) {
        "${profile.host}:${profile.port}"
    } else {
        stringResource(R.string.settings_profiles_not_setup)
    }
    val subtitle = if (isActive) {
        stringResource(R.string.set_pc_active_prefix, line)
    } else {
        line
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 68.dp)
            .background(highlightColor)
            .padding(start = 4.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 68.dp)
                .selectable(selected = isActive, role = Role.RadioButton, onClick = onSwitch)
                .padding(start = 8.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(selected = isActive, onClick = null)
            Spacer(modifier = Modifier.width(6.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = profile.name,
                    fontSize = 16.sp,
                    lineHeight = 22.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    fontSize = 14.sp,
                    lineHeight = 19.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        IconButton(
            onClick = onEdit,
            modifier = Modifier.size(48.dp),
        ) {
            Icon(
                imageVector = ExpressiveIcons.Edit,
                contentDescription = stringResource(R.string.set_pc_row_edit, profile.name),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

// ---------------------------------------------------------------------------
// PC bearbeiten / hinzufuegen
// ---------------------------------------------------------------------------

@Composable
private fun PcEditorPage(
    draft: ProfileDraft,
    initial: ProfileDraft,
    original: Profile?,
    profilesCount: Int,
    palette: PaletteMode,
    highlightKey: String?,
    wakeExpanded: Boolean,
    delayExpanded: Boolean,
    testState: ConnectionState,
    scanError: String?,
    onWakeExpandedChange: (Boolean) -> Unit,
    onDelayExpandedChange: (Boolean) -> Unit,
    onUpdate: (ProfileDraft) -> Unit,
    onTest: () -> Unit,
    onScan: () -> Unit,
    onSave: () -> Unit,
    onRemoveRequest: () -> Unit,
    onBack: () -> Unit,
) {
    var touched by remember(draft.id) { mutableStateOf(setOf<String>()) }
    fun mark(field: String) {
        touched = touched + field
    }

    val dirty = draft != initial
    val valid = draft.isValidForSave()
    val hostError = draft.host.isBlank() && "host" in touched
    val portError = !isValidPort(draft.port) && ("port" in touched || draft.port.isNotEmpty())
    val miniPortError = !isValidMiniPort(draft.miniPort) &&
        ("miniPort" in touched || draft.miniPort.isNotEmpty())
    val macError = !isValidMac(draft.mac) && ("mac" in touched || draft.mac.isNotEmpty())

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(bottom = 32.dp),
    ) {
        SettingsPageTitle(
            stringResource(
                if (original == null) R.string.set_page_pc_add else R.string.set_page_pc_edit,
            ),
        )
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (scanError != null) {
                SettingsNote(
                    text = scanError,
                    modifier = Modifier.padding(horizontal = 6.dp),
                    color = MaterialTheme.colorScheme.error,
                )
            }
            SettingsPillButton(
                text = stringResource(R.string.set_pc_qr_scan),
                icon = ExpressiveIcons.Qr,
                primary = false,
                onClick = onScan,
            )
            SettingsNote(
                text = stringResource(R.string.set_pc_qr_editor_hint),
                modifier = Modifier.padding(horizontal = 6.dp),
            )

            Column {
                SettingsGroupLabel(stringResource(R.string.set_pc_sec_connection))
                SettingsCard(palette = palette) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        SettingsTextField(
                            value = draft.name,
                            onValueChange = {
                                mark("name")
                                onUpdate(draft.copy(name = it))
                            },
                            label = stringResource(R.string.set_pc_name),
                            placeholder = stringResource(R.string.set_pc_name_placeholder),
                        )
                        SettingsTextField(
                            value = draft.host,
                            onValueChange = {
                                mark("host")
                                onUpdate(draft.copy(host = it))
                            },
                            label = stringResource(R.string.set_pc_host),
                            placeholder = stringResource(R.string.set_pc_host_placeholder),
                            error = if (hostError) stringResource(R.string.set_pc_err_host) else null,
                            keyboardType = KeyboardType.Uri,
                        )
                        SettingsTextField(
                            value = draft.port,
                            onValueChange = { value ->
                                mark("port")
                                onUpdate(draft.copy(port = value.filter { it.isDigit() }.take(5)))
                            },
                            label = stringResource(R.string.set_pc_port),
                            hint = stringResource(R.string.set_pc_port_hint),
                            error = if (portError) stringResource(R.string.set_pc_err_port) else null,
                            keyboardType = KeyboardType.Number,
                        )
                        SettingsTextField(
                            value = draft.miniPort,
                            onValueChange = { value ->
                                mark("miniPort")
                                onUpdate(draft.copy(miniPort = value.filter { it.isDigit() }.take(5)))
                            },
                            label = stringResource(R.string.settings_mini_port),
                            hint = stringResource(R.string.set_pc_mini_port_hint),
                            error = if (miniPortError) {
                                stringResource(R.string.set_pc_err_mini_port)
                            } else {
                                null
                            },
                            keyboardType = KeyboardType.Number,
                        )
                    }
                }
            }

            Column {
                SettingsGroupLabel(stringResource(R.string.set_pc_sec_login))
                SettingsCard(palette = palette) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        SettingsTextField(
                            value = draft.user,
                            onValueChange = {
                                mark("user")
                                onUpdate(draft.copy(user = it))
                            },
                            label = stringResource(R.string.set_pc_user),
                            hint = stringResource(R.string.set_pc_user_hint),
                        )
                        SettingsPasswordField(
                            value = draft.pass,
                            onValueChange = {
                                mark("pass")
                                onUpdate(draft.copy(pass = it))
                            },
                            label = stringResource(R.string.set_pc_password),
                        )
                        Text(
                            text = stringResource(R.string.set_pc_credentials_hint),
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            SettingsCard(palette = palette) {
                SettingsCollapsibleHeader(
                    title = stringResource(R.string.set_pc_sec_wake),
                    summary = draft.mac,
                    expanded = wakeExpanded,
                    highlighted = highlightKey == "pc_mac" || highlightKey == "pc_broadcast",
                    onClick = { onWakeExpandedChange(!wakeExpanded) },
                )
                if (wakeExpanded) {
                    SettingsDivider()
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        SettingsTextField(
                            value = draft.mac,
                            onValueChange = {
                                mark("mac")
                                onUpdate(draft.copy(mac = it))
                            },
                            label = stringResource(R.string.set_pc_mac),
                            hint = stringResource(R.string.set_pc_mac_hint),
                            error = if (macError) stringResource(R.string.set_pc_err_mac) else null,
                        )
                        SettingsTextField(
                            value = draft.broadcast,
                            onValueChange = {
                                mark("broadcast")
                                onUpdate(draft.copy(broadcast = it))
                            },
                            label = stringResource(R.string.set_pc_broadcast),
                            hint = stringResource(R.string.set_pc_broadcast_hint),
                        )
                    }
                }
            }

            SettingsCard(palette = palette) {
                val delaySummary = if (draft.defaultDelay == 0) {
                    stringResource(R.string.set_pc_timer_off)
                } else {
                    "${draft.defaultDelay} s"
                }
                SettingsCollapsibleHeader(
                    title = stringResource(R.string.set_pc_sec_shutdown),
                    summary = delaySummary,
                    expanded = delayExpanded,
                    highlighted = highlightKey == "pc_timer",
                    onClick = { onDelayExpandedChange(!delayExpanded) },
                )
                if (delayExpanded) {
                    SettingsDivider()
                    Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                        Text(
                            text = stringResource(R.string.set_pc_timer),
                            fontSize = 14.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        DelayChips(
                            selected = draft.defaultDelay,
                            onSelect = { value ->
                                mark("delay")
                                onUpdate(draft.copy(defaultDelay = value))
                            },
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = if (draft.defaultDelay == 0) {
                                stringResource(R.string.set_pc_timer_off)
                            } else {
                                stringResource(R.string.set_pc_timer_value, draft.defaultDelay)
                            },
                            fontSize = 14.sp,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = onTest,
                    enabled = draft.host.isNotBlank() && isValidPort(draft.port) &&
                        testState !is ConnectionState.Testing,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 50.dp),
                    shape = RoundedCornerShape(24.dp),
                ) {
                    if (testState is ConnectionState.Testing) {
                        LoadingIndicator(modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    Text(
                        if (testState is ConnectionState.Testing) {
                            stringResource(R.string.set_test_testing)
                        } else {
                            stringResource(R.string.settings_test_connection)
                        },
                    )
                }
                when (testState) {
                    is ConnectionState.Success -> Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .padding(horizontal = 6.dp)
                            .semantics { liveRegion = LiveRegionMode.Polite },
                    ) {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.set_test_ok_short),
                            fontSize = 14.sp,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }

                    is ConnectionState.Failed -> Text(
                        text = stringResource(testState.messageRes),
                        modifier = Modifier
                            .padding(horizontal = 6.dp)
                            .semantics { liveRegion = LiveRegionMode.Polite },
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        color = MaterialTheme.colorScheme.error,
                    )

                    else -> Unit
                }
                SettingsNote(
                    text = stringResource(R.string.set_pc_test_hint),
                    modifier = Modifier.padding(horizontal = 6.dp),
                )
                if (original != null) {
                    if (profilesCount > 1) {
                        TextButton(
                            onClick = onRemoveRequest,
                            modifier = Modifier.heightIn(min = 48.dp),
                            colors = ButtonDefaults.textButtonColors(
                                contentColor = MaterialTheme.colorScheme.error,
                            ),
                        ) {
                            Text(stringResource(R.string.set_pc_remove))
                        }
                    } else {
                        SettingsNote(
                            text = stringResource(R.string.set_pc_last_cannot_remove),
                            modifier = Modifier.padding(horizontal = 6.dp),
                        )
                    }
                }
                Button(
                    onClick = onSave,
                    enabled = dirty && valid,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 54.dp),
                    shape = RoundedCornerShape(32.dp),
                ) {
                    Text(
                        text = stringResource(R.string.set_pc_save),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    hint: String? = null,
    error: String? = null,
    keyboardType: KeyboardType = KeyboardType.Text,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    trailingIcon: (@Composable () -> Unit)? = null,
) {
    val supporting = error ?: hint
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.fillMaxWidth(),
        label = { Text(label) },
        placeholder = if (placeholder != null) {
            { Text(placeholder) }
        } else {
            null
        },
        supportingText = if (supporting != null) {
            { Text(supporting) }
        } else {
            null
        },
        isError = error != null,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        visualTransformation = visualTransformation,
        trailingIcon = trailingIcon,
        shape = RoundedCornerShape(14.dp),
    )
}

@Composable
private fun SettingsPasswordField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
) {
    var visible by remember { mutableStateOf(false) }
    SettingsTextField(
        value = value,
        onValueChange = onValueChange,
        label = label,
        keyboardType = KeyboardType.Password,
        visualTransformation = if (visible) {
            VisualTransformation.None
        } else {
            PasswordVisualTransformation()
        },
        trailingIcon = {
            TextButton(
                onClick = { visible = !visible },
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                modifier = Modifier.heightIn(min = 40.dp),
            ) {
                Text(
                    text = stringResource(
                        if (visible) R.string.set_pc_hide_password else R.string.set_pc_show_password,
                    ),
                    fontSize = 13.sp,
                )
            }
        },
    )
}

@Composable
private fun SettingsCollapsibleHeader(
    title: String,
    summary: String,
    expanded: Boolean,
    highlighted: Boolean,
    onClick: () -> Unit,
) {
    val highlightColor by animateColorAsState(
        targetValue = if (highlighted) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)
        } else {
            Color.Transparent
        },
        animationSpec = tween(180),
        label = "collapsibleHeaderHighlight",
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .background(highlightColor)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = 16.sp,
                lineHeight = 22.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (summary.isNotBlank()) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = summary,
                    fontSize = 14.sp,
                    lineHeight = 19.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Icon(
            imageVector = Icons.Default.KeyboardArrowDown,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .size(24.dp)
                .rotate(if (expanded) 180f else 0f),
        )
    }
}

// ---------------------------------------------------------------------------
// Steuerung
// ---------------------------------------------------------------------------

@Composable
private fun ControlPage(
    settings: AppSettings,
    active: Profile,
    palette: PaletteMode,
    highlightKey: String?,
    onSettingsChange: (AppSettings) -> Unit,
    onEditPc: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(bottom = 32.dp),
    ) {
        SettingsPageTitle(stringResource(R.string.set_page_control))
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            SettingsCard(palette = palette) {
                SettingsToggleRow(
                    title = stringResource(R.string.set_control_service),
                    subtitle = stringResource(R.string.set_control_service_sub),
                    checked = settings.miniAutoStart,
                    onCheckedChange = { onSettingsChange(settings.copy(miniAutoStart = it)) },
                    highlighted = highlightKey == "control_mini_auto_start",
                )
                if (active.miniPort.isBlank()) {
                    SettingsDivider()
                    Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                        SettingsNote(text = stringResource(R.string.set_control_no_mini_port))
                        TextButton(
                            onClick = onEditPc,
                            contentPadding = PaddingValues(horizontal = 0.dp),
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text(stringResource(R.string.set_test_edit_pc))
                        }
                    }
                }
            }
            SettingsCard(
                palette = palette,
                highlighted = highlightKey == "control_refresh",
            ) {
                Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                    Text(
                        text = stringResource(R.string.set_control_refresh),
                        fontSize = 16.sp,
                        lineHeight = 22.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = stringResource(R.string.set_control_refresh_sub),
                        fontSize = 14.sp,
                        lineHeight = 19.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    SettingsSegmented(
                        options = listOf(2, 5, 10, 30).map { it to "$it s" },
                        selected = settings.refreshSeconds,
                        onSelect = { onSettingsChange(settings.copy(refreshSeconds = it)) },
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Benachrichtigungen
// ---------------------------------------------------------------------------

@Composable
private fun NotificationsPage(
    settings: AppSettings,
    palette: PaletteMode,
    highlightKey: String?,
    onSettingsChange: (AppSettings) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var notificationsEnabled by remember {
        mutableStateOf(NotificationManagerCompat.from(context).areNotificationsEnabled())
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                notificationsEnabled = NotificationManagerCompat.from(context).areNotificationsEnabled()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(bottom = 32.dp),
    ) {
        SettingsPageTitle(stringResource(R.string.set_page_notifications))
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (!notificationsEnabled) {
                SettingsCard(palette = palette, highlighted = true) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text(
                            text = stringResource(R.string.set_notif_blocked),
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        SettingsActionRow(
                            text = stringResource(R.string.set_notif_open_android),
                            onClick = { openNotificationSettings(context) },
                            modifier = Modifier.padding(horizontal = 0.dp),
                        )
                    }
                }
            }
            SettingsCard(
                palette = palette,
                highlighted = highlightKey == "online_card",
            ) {
                SettingsToggleRow(
                    title = stringResource(R.string.set_notif_status),
                    subtitle = stringResource(R.string.set_notif_status_sub),
                    checked = settings.onlineCard,
                    onCheckedChange = { onSettingsChange(settings.copy(onlineCard = it)) },
                    highlighted = highlightKey == "online_card",
                )
            }
            Column {
                SettingsGroupLabel(stringResource(R.string.set_notif_events))
                SettingsCard(
                    palette = palette,
                    highlighted = highlightKey in listOf(
                        "live_countdown", "live_warnings", "live_starting",
                    ),
                ) {
                    SettingsToggleRow(
                        title = stringResource(R.string.set_notif_countdown),
                        subtitle = stringResource(R.string.set_notif_countdown_sub),
                        checked = settings.liveCountdown,
                        onCheckedChange = { onSettingsChange(settings.copy(liveCountdown = it)) },
                        highlighted = highlightKey == "live_countdown",
                    )
                    SettingsDivider()
                    SettingsToggleRow(
                        title = stringResource(R.string.set_notif_warnings),
                        subtitle = stringResource(R.string.set_notif_warnings_sub),
                        checked = settings.liveWarnings,
                        onCheckedChange = { onSettingsChange(settings.copy(liveWarnings = it)) },
                        highlighted = highlightKey == "live_warnings",
                    )
                    if (!settings.onlineCard && settings.liveWarnings) {
                        SettingsDivider()
                        SettingsNote(
                            text = stringResource(R.string.set_notif_warning_note),
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        )
                    }
                    SettingsDivider()
                    SettingsToggleRow(
                        title = stringResource(R.string.set_notif_starting),
                        subtitle = stringResource(R.string.set_notif_starting_sub),
                        checked = settings.liveStarting,
                        onCheckedChange = { onSettingsChange(settings.copy(liveStarting = it)) },
                        highlighted = highlightKey == "live_starting",
                    )
                }
            }
        }
    }
}

private fun openNotificationSettings(context: Context) {
    runCatching {
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}

// ---------------------------------------------------------------------------
// Darstellung
// ---------------------------------------------------------------------------

@Composable
private fun AppearancePage(
    settings: AppSettings,
    palette: PaletteMode,
    highlightKey: String?,
    onSettingsChange: (AppSettings) -> Unit,
) {
    val context = LocalContext.current
    val ratings = remember(context) { context.getSharedPreferences("game_ratings", 0) }
    var showStars by remember(ratings) { mutableStateOf(ratings.getBoolean("show_stars", true)) }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(bottom = 32.dp),
    ) {
        SettingsPageTitle(stringResource(R.string.set_page_appearance))
        TilePreview(settings = settings, palette = palette)
        Spacer(modifier = Modifier.height(16.dp))
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            SettingsCard(palette = palette, highlighted = highlightKey == "game_rating") {
                SettingsToggleRow(
                    title = stringResource(R.string.games_rating_stars),
                    subtitle = stringResource(R.string.games_rating_stars_hint),
                    checked = showStars,
                    onCheckedChange = {
                        showStars = it
                        ratings.edit().putBoolean("show_stars", it).apply()
                    },
                )
            }
            Column {
                SettingsGroupLabel(stringResource(R.string.set_appearance_brightness))
                SettingsCard(
                    palette = palette,
                    highlighted = highlightKey == "theme",
                ) {
                    SettingsSegmented(
                        options = listOf(
                            ThemeMode.SYSTEM to themeModeText(ThemeMode.SYSTEM),
                            ThemeMode.LIGHT to themeModeText(ThemeMode.LIGHT),
                            ThemeMode.DARK to themeModeText(ThemeMode.DARK),
                        ),
                        selected = settings.themeMode,
                        onSelect = { onSettingsChange(settings.copy(themeMode = it)) },
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    )
                }
            }
            Column {
                SettingsGroupLabel(stringResource(R.string.set_appearance_design))
                SettingsCard(
                    palette = palette,
                    highlighted = highlightKey == "palette",
                ) {
                    listOf(PaletteMode.MATERIAL_YOU, PaletteMode.ONE_UI, PaletteMode.POLYGON)
                        .forEachIndexed { index, mode ->
                        if (index > 0) SettingsDivider()
                        SettingsRadioRow(
                            title = paletteModeText(mode),
                            selected = settings.paletteMode == mode,
                            onClick = { onSettingsChange(settings.copy(paletteMode = mode)) },
                        )
                    }
                }
            }
            Column {
                SettingsGroupLabel(
                    stringResource(
                        R.string.set_appearance_accent_label,
                        accentColorText(settings.accentColor),
                    ),
                )
                SettingsCard(
                    palette = palette,
                    highlighted = highlightKey == "accent",
                ) {
                    AccentSwatches(
                        selected = settings.accentColor,
                        onSelect = { onSettingsChange(settings.copy(accentColor = it)) },
                    )
                }
            }
            if (settings.paletteMode != PaletteMode.MATERIAL_YOU) {
                Column {
                    SettingsGroupLabel(stringResource(R.string.set_appearance_columns))
                    SettingsCard(
                        palette = palette,
                        highlighted = highlightKey == "tile_columns",
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                            SettingsSegmented(
                                options = listOf(
                                    2 to stringResource(R.string.settings_tile_columns_2),
                                    3 to stringResource(R.string.settings_tile_columns_3),
                                ),
                                selected = settings.tileColumns,
                                onSelect = { onSettingsChange(settings.copy(tileColumns = it)) },
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = stringResource(R.string.set_appearance_columns_sub),
                                fontSize = 14.sp,
                                lineHeight = 19.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TilePreview(settings: AppSettings, palette: PaletteMode) {
    val columns = if (palette == PaletteMode.MATERIAL_YOU) 2 else settings.tileColumns.coerceIn(2, 3)
    val tiles = listOf(
        ExpressiveIcons.Power to stringResource(R.string.set_tile_control),
        ExpressiveIcons.Activity to stringResource(R.string.set_tile_sensors),
        ExpressiveIcons.Extension to stringResource(R.string.set_tile_plugins),
    ).take(columns)
    val shape = cardShape(palette)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        tiles.forEach { (icon, label) ->
            Surface(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 78.dp)
                    .polygonCard(shape),
                shape = shape,
                color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        modifier = Modifier.size(24.dp),
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = label,
                        fontSize = 13.sp,
                        lineHeight = 17.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun AccentSwatches(
    selected: AccentColor,
    onSelect: (AccentColor) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val entries = listOf(
        AccentColor.PRIMARY to scheme.primary,
        AccentColor.SECONDARY to scheme.secondary,
        AccentColor.TERTIARY to scheme.tertiary,
        AccentColor.ERROR to scheme.error,
        AccentColor.SURFACE to scheme.surfaceContainerHighest,
    )
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        entries.forEach { (color, swatch) ->
            val isSelected = color == selected
            val label = accentColorText(color)
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .selectable(
                        selected = isSelected,
                        role = Role.RadioButton,
                        onClick = { onSelect(color) },
                    )
                    .semantics { contentDescription = label },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .then(
                            if (isSelected) {
                                Modifier.border(2.dp, MaterialTheme.colorScheme.primary, CircleShape)
                            } else {
                                Modifier
                            },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(if (isSelected) 30.dp else 32.dp)
                            .clip(CircleShape)
                            .background(swatch)
                            .then(
                                if (color == AccentColor.SURFACE) {
                                    Modifier.border(
                                        1.dp,
                                        MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
                                        CircleShape,
                                    )
                                } else {
                                    Modifier
                                },
                            ),
                    )
                    if (isSelected) {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = null,
                            tint = if (swatch.luminance() > 0.5f) Color.Black else Color.White,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Plugins
// ---------------------------------------------------------------------------

@Composable
private fun PluginsPage(
    settings: AppSettings,
    palette: PaletteMode,
    plugins: List<PluginInfo>,
    loading: Boolean,
    offline: Boolean,
    highlightKey: String?,
    onSettingsChange: (AppSettings) -> Unit,
    onOpenPlugins: () -> Unit,
    onRefreshPlugins: () -> Unit,
) {
    LaunchedEffect(Unit) { onRefreshPlugins() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(bottom = 32.dp),
    ) {
        SettingsPageTitle(stringResource(R.string.set_page_plugins))
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            SettingsCard(
                palette = palette,
                highlighted = highlightKey == "plugins_manage",
            ) {
                SettingsNavRow(
                    title = stringResource(R.string.set_plugins_manage),
                    subtitle = stringResource(R.string.set_plugins_manage_sub),
                    onClick = onOpenPlugins,
                    highlighted = highlightKey == "plugins_manage",
                )
            }
            Column {
                SettingsGroupLabel(stringResource(R.string.set_plugins_autoclose))
                SettingsCard(
                    palette = palette,
                    highlighted = highlightKey == "plugin_auto_close",
                ) {
                    SettingsNote(
                        text = stringResource(R.string.set_plugins_autoclose_sub),
                        modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 4.dp),
                    )
                    when {
                        loading && plugins.isEmpty() -> Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 56.dp)
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            LoadingIndicator(modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.plugins_loading),
                                fontSize = 14.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }

                        offline && plugins.isEmpty() -> Column(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.set_plugins_error),
                                fontSize = 14.sp,
                                lineHeight = 20.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            TextButton(
                                onClick = onRefreshPlugins,
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                Text(stringResource(R.string.set_retry))
                            }
                        }

                        plugins.isEmpty() -> SettingsNote(
                            text = stringResource(R.string.set_plugins_empty),
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        )

                        else -> plugins.forEachIndexed { index, plugin ->
                            if (index > 0) SettingsDivider()
                            val checked = settings.pluginAutoClose[plugin.id]
                                ?: settings.pluginAutoClose["*"]
                                ?: false
                            SettingsToggleRow(
                                title = plugin.name,
                                checked = checked,
                                onCheckedChange = { value ->
                                    onSettingsChange(
                                        settings.copy(
                                            pluginAutoClose = settings.pluginAutoClose + (plugin.id to value),
                                        ),
                                    )
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Verlauf
// ---------------------------------------------------------------------------

@Composable
private fun HistoryPageSettings(
    settings: AppSettings,
    palette: PaletteMode,
    highlightKey: String?,
    onSettingsChange: (AppSettings) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(bottom = 32.dp),
    ) {
        SettingsPageTitle(stringResource(R.string.set_page_history))
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Column {
                SettingsGroupLabel(stringResource(R.string.set_history_heading))
                SettingsCard(
                    palette = palette,
                    highlighted = highlightKey == "history",
                ) {
                    Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                        SettingsSegmented(
                            options = listOf(200, 500, 1000).map { it to it.toString() },
                            selected = settings.historyLines,
                            onSelect = { onSettingsChange(settings.copy(historyLines = it)) },
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = stringResource(R.string.set_history_slow),
                            fontSize = 14.sp,
                            lineHeight = 19.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            SettingsNote(
                text = stringResource(R.string.set_history_rotate),
                modifier = Modifier.padding(horizontal = 6.dp),
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Sichern & zuruecksetzen
// ---------------------------------------------------------------------------

@Composable
private fun BackupPage(
    palette: PaletteMode,
    highlightKey: String?,
    backupNotice: String?,
    onExport: () -> Unit,
    onImport: () -> Unit,
    onResetRequest: (SettingsArea) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(bottom = 32.dp),
    ) {
        SettingsPageTitle(stringResource(R.string.set_page_backup))
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            SettingsCard(palette = palette) {
                SettingsNavRow(
                    title = stringResource(R.string.settings_backup_export),
                    subtitle = stringResource(R.string.set_backup_export_sub),
                    onClick = onExport,
                    showChevron = false,
                    highlighted = highlightKey == "backup_export",
                )
                SettingsDivider()
                SettingsNavRow(
                    title = stringResource(R.string.settings_backup_import),
                    subtitle = stringResource(R.string.set_backup_import_sub),
                    onClick = onImport,
                    showChevron = false,
                    highlighted = highlightKey == "backup_import",
                )
            }
            SettingsNote(
                text = stringResource(R.string.set_backup_note),
                modifier = Modifier.padding(horizontal = 6.dp),
            )
            if (backupNotice != null) {
                SettingsNote(
                    text = backupNotice,
                    modifier = Modifier.padding(horizontal = 6.dp),
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Column {
                SettingsGroupLabel(stringResource(R.string.set_backup_reset_heading))
                SettingsCard(
                    palette = palette,
                    highlighted = highlightKey == "backup_reset",
                ) {
                    val areas = listOf(
                        SettingsArea.APPEARANCE,
                        SettingsArea.CONTROL,
                        SettingsArea.LIVE_CARD,
                        SettingsArea.HISTORY,
                        SettingsArea.PLUGINS,
                        SettingsArea.UPDATES,
                    )
                    areas.forEachIndexed { index, area ->
                        if (index > 0) SettingsDivider()
                        SettingsNavRow(
                            title = settingsAreaLabel(area),
                            onClick = { onResetRequest(area) },
                            trailingText = stringResource(R.string.settings_reset),
                            trailingHighlight = true,
                            showChevron = false,
                            highlighted = highlightKey == "backup_reset",
                        )
                    }
                }
                SettingsNote(
                    text = stringResource(R.string.set_backup_reset_note),
                    modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun settingsAreaLabel(area: SettingsArea): String = when (area) {
    SettingsArea.APPEARANCE -> stringResource(R.string.settings_area_appearance)
    SettingsArea.CONTROL -> stringResource(R.string.settings_area_control)
    SettingsArea.HISTORY -> stringResource(R.string.settings_area_history)
    SettingsArea.PLUGINS -> stringResource(R.string.settings_area_plugins)
    SettingsArea.LIVE_CARD -> stringResource(R.string.settings_area_live_card)
    SettingsArea.UPDATES -> stringResource(R.string.set_area_updates)
}

@Composable
private fun resetAreaMessage(area: SettingsArea): String = stringResource(
    when (area) {
        SettingsArea.APPEARANCE -> R.string.set_reset_appearance_text
        SettingsArea.CONTROL -> R.string.set_reset_control_text
        SettingsArea.HISTORY -> R.string.set_reset_history_text
        SettingsArea.PLUGINS -> R.string.set_reset_plugins_text
        SettingsArea.LIVE_CARD -> R.string.set_reset_notifications_text
        SettingsArea.UPDATES -> R.string.set_reset_updates_text
    },
)

// ---------------------------------------------------------------------------
// Info & Updates
// ---------------------------------------------------------------------------

private enum class AboutDialog { LIBRARIES, LICENSE, PERMISSIONS }

@Composable
private fun AboutPage(
    versionName: String,
    settings: AppSettings,
    palette: PaletteMode,
    highlightKey: String?,
    onSettingsChange: (AppSettings) -> Unit,
) {
    val context = LocalContext.current
    var aboutDialog by remember { mutableStateOf<AboutDialog?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(bottom = 32.dp),
    ) {
        SettingsPageTitle(stringResource(R.string.set_page_about))
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            AppUpdaterPanel(
                versionName = versionName,
                settings = settings,
                onSettingsChange = onSettingsChange,
                highlightKey = highlightKey,
            )
            Column {
                SettingsGroupLabel(stringResource(R.string.set_about_section))
                SettingsCard(palette = palette) {
                    SettingsNavRow(
                        title = stringResource(R.string.set_about_libraries),
                        onClick = { aboutDialog = AboutDialog.LIBRARIES },
                        highlighted = highlightKey == "about",
                    )
                    SettingsDivider()
                    SettingsNavRow(
                        title = stringResource(R.string.set_about_license_row),
                        onClick = { aboutDialog = AboutDialog.LICENSE },
                    )
                    SettingsDivider()
                    SettingsNavRow(
                        title = stringResource(R.string.set_about_permissions_row),
                        onClick = { aboutDialog = AboutDialog.PERMISSIONS },
                    )
                    SettingsDivider()
                    SettingsNavRow(
                        title = stringResource(R.string.set_about_github_row),
                        onClick = {
                            runCatching {
                                context.startActivity(
                                    Intent(
                                        Intent.ACTION_VIEW,
                                        Uri.parse("https://github.com/ege16tan/pc-steuerung"),
                                    ),
                                )
                            }
                        },
                        external = true,
                        highlighted = highlightKey == "github",
                    )
                }
            }
        }
    }

    aboutDialog?.let { dialog ->
        val title = stringResource(
            when (dialog) {
                AboutDialog.LIBRARIES -> R.string.settings_about_credits_title
                AboutDialog.LICENSE -> R.string.settings_about_license_title
                AboutDialog.PERMISSIONS -> R.string.settings_about_permissions_title
            },
        )
        val body = stringResource(
            when (dialog) {
                AboutDialog.LIBRARIES -> R.string.settings_about_credits
                AboutDialog.LICENSE -> R.string.settings_about_license
                AboutDialog.PERMISSIONS -> R.string.settings_about_permissions
            },
        )
        AlertDialog(
            onDismissRequest = { aboutDialog = null },
            title = { Text(title) },
            text = { Text(body) },
            confirmButton = {
                TextButton(onClick = { aboutDialog = null }) {
                    Text(stringResource(R.string.set_about_close))
                }
            },
        )
    }
}

// ---------------------------------------------------------------------------
// Beschriftungen
// ---------------------------------------------------------------------------

private fun themeModeText(mode: ThemeMode): String = when (mode) {
    ThemeMode.SYSTEM -> "System"
    ThemeMode.LIGHT -> "Hell"
    ThemeMode.DARK -> "Dunkel"
}

@Composable
private fun paletteModeText(palette: PaletteMode): String = stringResource(
    when (palette) {
        PaletteMode.MATERIAL_YOU -> R.string.settings_palette_material_you
        PaletteMode.ONE_UI -> R.string.settings_palette_oneui
        PaletteMode.POLYGON -> R.string.settings_palette_polygon
    },
)

@Composable
private fun accentColorText(color: AccentColor): String = stringResource(
    when (color) {
        AccentColor.PRIMARY -> R.string.settings_accent_primary
        AccentColor.SECONDARY -> R.string.settings_accent_secondary
        AccentColor.TERTIARY -> R.string.settings_accent_tertiary
        AccentColor.ERROR -> R.string.settings_accent_error
        AccentColor.SURFACE -> R.string.settings_accent_surface
    },
)

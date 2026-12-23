@file:OptIn(androidx.camera.core.ExperimentalGetImage::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.example.pcsteuerung

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONArray
import org.json.JSONObject

const val EXTRA_CONFIRM_SHUTDOWN = "confirm_shutdown"
const val ACTION_SHORTCUT_SHUTDOWN = "com.example.pcsteuerung.action.SHORTCUT_SHUTDOWN"
const val ACTION_SHORTCUT_WAKE = "com.example.pcsteuerung.action.SHORTCUT_WAKE"

class MainActivity : ComponentActivity() {
    private val confirmShutdownRequest = mutableStateOf(false)
    private val wakeRequest = mutableStateOf(false)

    // Live-Benachrichtigung (Now Bar): ab Android 13 muss die Berechtigung
    // erfragt werden, sonst zeigt der Dienst nichts an.
    private val liveNotificationPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    private fun ensureLiveNotificationPermission() {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU) return
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) return
        runCatching { liveNotificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Live-Benachrichtigung einmal anstossen; der Dienst beendet sich
        // selbst, wenn es nichts anzuzeigen gibt (Download/Countdown/Start).
        ensureLiveNotificationPermission()
        if (ProfileStore.active(this)?.isComplete == true) LiveStatusService.startSync(this)
        // Bei einer Neuerstellung (z. B. Drehung) den alten Shortcut-Intent
        // nicht erneut ausloesen - sonst wuerde der PC erneut geweckt.
        if (savedInstanceState == null) {
            handleIntent(intent)
        }
        enableEdgeToEdge()
        setContent {
            val context = LocalContext.current
            var settings by remember { mutableStateOf(AppSettingsStore.load(context)) }
            val systemDark = isSystemInDarkTheme()
            val darkTheme = when (settings.themeMode) {
                ThemeMode.SYSTEM -> systemDark
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            SideEffect {
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !darkTheme
                    isAppearanceLightNavigationBars = !darkTheme
                }
            }
            val targetScheme = themeColorScheme(settings.paletteMode, darkTheme)
            // Sanfter Theme-Wechsel: die Farben des Schemas werden einzeln animiert
            // (echter Crossfade) statt den Inhalt abzublenden oder hart umzuschalten.
            val colorScheme = animatedColorScheme(targetScheme)
            val polygonUi = settings.paletteMode == PaletteMode.POLYGON

            MaterialTheme(
                colorScheme = colorScheme,
                typography = themeTypography(settings.paletteMode),
                shapes = themeShapes(settings.paletteMode),
            ) {
                CompositionLocalProvider(LocalPolygonUi provides polygonUi) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        // Polygon: das Low-Poly-Netz liegt hinter dem gesamten Inhalt;
                        // die Surface darueber bleibt dafuer durchsichtig.
                        if (polygonUi) {
                            PolygonBackground(
                                modifier = Modifier.matchParentSize(),
                                dark = darkTheme,
                            )
                        }
                        Surface(
                            modifier = Modifier.fillMaxSize(),
                            color = if (polygonUi) Color.Transparent else MaterialTheme.colorScheme.background,
                            // Bei Transparent wuerde Surface sonst auf den Default
                            // (schwarz) zurueckfallen; onBackground entspricht dem
                            // bisherigen contentColorFor(background).
                            contentColor = MaterialTheme.colorScheme.onBackground,
                        ) {
                            AppRoot(
                                settings = settings,
                                onSettingsChange = { updated ->
                                    val cardChanged = updated.onlineCard != settings.onlineCard
                                    AppSettingsStore.save(context, updated)
                                    settings = updated
                                    // Dauerkarte sofort an/aus: an -> Dienst starten,
                                    // aus -> Dienst liest die Einstellung neu und
                                    // beendet sich, wenn nichts anderes laeuft.
                                    if (cardChanged) {
                                        val ready = ProfileStore.active(context)?.isComplete == true
                                        if (updated.onlineCard && ready) {
                                            LiveStatusService.startSync(context)
                                        } else {
                                            LiveStatusService.refreshSettings(context)
                                        }
                                    }
                                },
                                confirmShutdown = confirmShutdownRequest.value,
                                onConfirmConsumed = { confirmShutdownRequest.value = false },
                                startWithWake = wakeRequest.value,
                                onWakeConsumed = { wakeRequest.value = false },
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent == null) return
        when (intent.action) {
            ACTION_SHORTCUT_SHUTDOWN -> confirmShutdownRequest.value = true
            ACTION_SHORTCUT_WAKE -> wakeRequest.value = true
        }
        if (intent.getBooleanExtra(EXTRA_CONFIRM_SHUTDOWN, false)) {
            confirmShutdownRequest.value = true
        }
        // Einmal ausgewertet: Bei einer spaeteren Neuerstellung nicht erneut
        // ausloesen (sonst wuerde z. B. der PC noch einmal geweckt).
        intent.removeExtra(EXTRA_CONFIRM_SHUTDOWN)
        intent.action = null
    }
}

private const val TAG = "PCSteuerung"

/**
 * Blockierender HTTP-Aufruf, immer aus Dispatchers.IO heraus verwenden.
 * [body] wird als JSON mitgeschickt (nur fuer POST/PUT noetig, z. B. Routinen).
 */
fun httpCall(
    base: String,
    path: String,
    auth: AuthHeader?,
    method: String = "GET",
    body: String? = null,
    extraHeaders: Map<String, String> = emptyMap(),
    connectTimeoutMs: Int = 5000,
    readTimeoutMs: Int = 5000,
): String {
    Log.d(TAG, "HTTP $method ${base + path}")
    val conn = URL(base + path).openConnection() as HttpURLConnection
    try {
        conn.requestMethod = method
        conn.connectTimeout = connectTimeoutMs
        conn.readTimeout = readTimeoutMs
        if (auth != null) conn.setRequestProperty(auth.name, auth.value)
        // Zusatz-Kopfzeilen, z. B. X-Allow-Insecure-Autologon (ADR-002).
        extraHeaders.forEach { (name, value) -> conn.setRequestProperty(name, value) }
        if (body != null) {
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val answer = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        Log.d(TAG, "HTTP $method ${base + path} -> $code")
        return if (code in 200..299) answer else "HTTP $code: $answer"
    } finally {
        conn.disconnect()
    }
}

private fun statusColor(status: PcStatus): Color = when (status) {
    PcStatus.ONLINE -> Color(0xFF4CAF50)
    PcStatus.ERROR -> Color(0xFFFFC107)
    // PC aus: rot statt grau, damit "aus" auf einen Blick erkennbar ist.
    PcStatus.OFFLINE -> Color(0xFFE53935)
    PcStatus.UNKNOWN -> Color(0xFF9E9E9E)
}

// ---------------------------------------------------------------------------
// Daten der Kacheln: Steam, Routinen und Ereignisse werden absichtlich
// tolerant gelesen (optJSON*). Ein Agent ohne die neue Route /steam antwortet
// mit 404 - die Kachel zeigt dann "nicht verfuegbar" statt abzustuerzen.
// ---------------------------------------------------------------------------

/** Ein Download aus `GET /steam` bzw. `GET /downloads`. */
data class SteamDownload(
    val appId: String = "",
    val name: String = "",
)

/**
 * Antwort von `GET /steam` (Vertrag: docs/architecture/steam-plugin-und-kacheln.md).
 * Alles optional, damit auch ein halbfertiger Agent die App nicht stoert.
 */
data class SteamStatus(
    val detected: Boolean = false,
    val millennium: Boolean = false,
    val running: Boolean = false,
    val downloading: Boolean = false,
    val appName: String = "",
    val downloads: List<SteamDownload> = emptyList(),
)

private fun JSONObject.optText(name: String, fallback: String = ""): String {
    val value = optString(name, fallback).trim()
    return value.ifBlank { fallback }
}

private fun parseDownloadArray(array: JSONArray?): List<SteamDownload> {
    if (array == null) return emptyList()
    val out = ArrayList<SteamDownload>(array.length())
    for (index in 0 until array.length()) {
        val item = array.optJSONObject(index) ?: continue
        val name = item.optText("name").ifBlank { item.optText("app_name") }
        if (name.isBlank()) continue
        out.add(
            SteamDownload(
                appId = item.optString("app_id"),
                name = name,
            )
        )
    }
    return out
}

/** `GET /steam` auswerten; null, wenn die Route fehlt oder die Antwort unlesbar ist. */
fun parseSteam(body: String): SteamStatus? {
    if (body.startsWith("HTTP ")) return null
    return runCatching {
        val json = JSONObject(body)
        val downloads = parseDownloadArray(json.optJSONArray("downloads"))
        SteamStatus(
            detected = json.optBoolean("detected", false),
            millennium = json.optBoolean("millennium", false),
            running = json.optBoolean("running", false),
            downloading = json.optBoolean("downloading", downloads.isNotEmpty()),
            appName = json.optText("app_name").ifBlank { downloads.firstOrNull()?.name.orEmpty() },
            downloads = downloads,
        )
    }.getOrNull()
}

/** `GET /downloads` auswerten: Liste oder `{"downloads": [...]}`. */
fun parseDownloads(body: String): List<SteamDownload> {
    val text = body.trim()
    if (text.isEmpty() || text.startsWith("HTTP ")) return emptyList()
    return runCatching {
        if (text.startsWith("[")) {
            parseDownloadArray(JSONArray(text))
        } else {
            parseDownloadArray(JSONObject(text).optJSONArray("downloads"))
        }
    }.getOrDefault(emptyList())
}

// Routinen-Modell, Parser und Kurztexte liegen in `Routines.kt` (Phase E).

// Ereignis-Modell (`AgentEvent`), Parser (`parseEvents`), Filter, Suche,
// Zeitgruppen und Export-Text liegen in `History.kt` (Phase F).

/**
 * Animiert einen Theme-Wechsel: jede Farbe des Zielschemas blendet einzeln ueber
 * [durationMs] ueber. Dadurch geht Hell/Dunkel weich ineinander ueber, ohne dass
 * der Bildschirminhalt abgeblendet wird oder der UI-Zustand verloren geht.
 * Reine Compose-Loesung, keine zusaetzliche Bibliothek.
 */
@Composable
private fun animatedColorScheme(
    target: ColorScheme,
    durationMs: Int = 480,
): ColorScheme {
    @Composable
    fun fade(color: Color): Color {
        val animated by animateColorAsState(
            targetValue = color,
            animationSpec = tween(durationMs, easing = FastOutSlowInEasing),
            label = "schemeColor"
        )
        return animated
    }
    return target.copy(
        primary = fade(target.primary),
        onPrimary = fade(target.onPrimary),
        primaryContainer = fade(target.primaryContainer),
        onPrimaryContainer = fade(target.onPrimaryContainer),
        inversePrimary = fade(target.inversePrimary),
        secondary = fade(target.secondary),
        onSecondary = fade(target.onSecondary),
        secondaryContainer = fade(target.secondaryContainer),
        onSecondaryContainer = fade(target.onSecondaryContainer),
        tertiary = fade(target.tertiary),
        onTertiary = fade(target.onTertiary),
        tertiaryContainer = fade(target.tertiaryContainer),
        onTertiaryContainer = fade(target.onTertiaryContainer),
        background = fade(target.background),
        onBackground = fade(target.onBackground),
        surface = fade(target.surface),
        onSurface = fade(target.onSurface),
        surfaceVariant = fade(target.surfaceVariant),
        onSurfaceVariant = fade(target.onSurfaceVariant),
        surfaceTint = fade(target.surfaceTint),
        inverseSurface = fade(target.inverseSurface),
        inverseOnSurface = fade(target.inverseOnSurface),
        error = fade(target.error),
        onError = fade(target.onError),
        errorContainer = fade(target.errorContainer),
        onErrorContainer = fade(target.onErrorContainer),
        outline = fade(target.outline),
        outlineVariant = fade(target.outlineVariant),
        scrim = fade(target.scrim),
        surfaceBright = fade(target.surfaceBright),
        surfaceDim = fade(target.surfaceDim),
        surfaceContainer = fade(target.surfaceContainer),
        surfaceContainerHigh = fade(target.surfaceContainerHigh),
        surfaceContainerHighest = fade(target.surfaceContainerHighest),
        surfaceContainerLow = fade(target.surfaceContainerLow),
        surfaceContainerLowest = fade(target.surfaceContainerLowest),
    )
}

private fun statusLabel(status: PcStatus): String = when (status) {
    PcStatus.ONLINE -> "Online"
    PcStatus.ERROR -> "Fehler"
    PcStatus.OFFLINE -> "Offline"
    PcStatus.UNKNOWN -> "Unbekannt"
}

/**
 * Statuspunkt. In der Animation sitzt hinter dem Punkt ein sanft
 * pulsierender Schein, der "lebt" von selbst - typisch für den Online-Zustand.
 */
@Composable
private fun StatusDot(color: Color, pulsing: Boolean) {
    val halo by rememberInfiniteTransition(label = "statusHalo").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1400, easing = LinearOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "statusHaloAlpha"
    )
    Box(modifier = Modifier.size(20.dp), contentAlignment = Alignment.Center) {
        if (pulsing) {
            Box(
                modifier = Modifier
                    .size(20.dp)
                    .clip(RoundedCornerShape(50))
                    .background(color.copy(alpha = 0.26f * halo))
            )
        }
        Box(
            modifier = Modifier
                .size(12.dp)
                .clip(RoundedCornerShape(50))
                .background(color)
        )
    }
}

/**
 * Lässt Inhalte gestaffelt (Kaskade) einfliegen. Index bestimmt die
 * Verzoegerung in Millisekunden.
 */
@Composable
private fun Appearing(index: Int, content: @Composable () -> Unit) {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { visible = true }
    val delay = (index * 70).coerceAtMost(350)
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(300, delayMillis = delay, easing = FastOutSlowInEasing)) +
            expandVertically(tween(340, delayMillis = delay, easing = FastOutSlowInEasing))
    ) {
        content()
    }
}

@Composable
private fun DelayChips(selected: Int, onSelect: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(0 to "Sofort", 10 to "10 s", 30 to "30 s", 60 to "60 s").forEach { (value, label) ->
            FilterChip(
                selected = selected == value,
                onClick = { onSelect(value) },
                label = { Text(label) }
            )
        }
    }
}

@Composable
fun AppRoot(
    settings: AppSettings = AppSettings(),
    onSettingsChange: (AppSettings) -> Unit = {},
    confirmShutdown: Boolean = false,
    onConfirmConsumed: () -> Unit = {},
    startWithWake: Boolean = false,
    onWakeConsumed: () -> Unit = {},
) {
    val context = LocalContext.current
    var profiles by remember { mutableStateOf(ProfileStore.load(context)) }
    var activeId by remember { mutableStateOf(ProfileStore.activeId(context)) }

    fun persist(newProfiles: List<Profile>, newActiveId: String?) {
        ProfileStore.save(context, newProfiles, newActiveId)
        profiles = newProfiles
        activeId = newActiveId
    }

    val active = profiles.firstOrNull { it.id == activeId } ?: profiles.firstOrNull()

    // Einrichtung verlassen: bevorzugt zu einem fertigen Profil zurueckwechseln
    // und ein gerade neu angelegtes, leeres Profil dabei verwerfen.
    fun cancelSetup() {
        val fallback = profiles.firstOrNull { it.id != active?.id && it.isComplete } ?: return
        val remaining = if (active != null && !active.isComplete) {
            profiles.filter { it.id != active.id }
        } else {
            profiles
        }
        persist(remaining, fallback.id)
    }

    if (active == null || !active.isComplete) {
        SetupScreen(
            profile = active ?: Profile(id = ProfileStore.newId(), name = "PC"),
            onSave = { saved ->
                val others = profiles.filter { it.id != saved.id }
                persist(others + saved, saved.id)
            },
            onCancel = if (profiles.size > 1) ::cancelSetup else null,
        )
    } else {
        MainApp(
            profiles = profiles,
            activeId = active.id,
            onProfilesChange = ::persist,
            settings = settings,
            onSettingsChange = onSettingsChange,
            startWithShutdownConfirm = confirmShutdown,
            onConfirmConsumed = onConfirmConsumed,
            startWithWake = startWithWake,
            onWakeConsumed = onWakeConsumed,
        )
    }
}

/**
 * Vollbild-QR-Scanner mit CameraX und ML Kit.
 *
 * Die fruehere zxing-CaptureActivity nutzt die Camera1-API, die auf Android 17
 * nicht mehr zuverlaessig funktioniert. CameraX nutzt Camera2; das ML-Kit-Modell
 * ist eingebettet und braucht weder Play Services noch Internet.
 */
@Composable
private fun QrScannerScreen(
    title: String,
    onResult: (String) -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    fun hasCameraPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED

    fun canAskAgain(): Boolean =
        context.findActivity()
            ?.shouldShowRequestPermissionRationale(Manifest.permission.CAMERA) == true

    var granted by remember { mutableStateOf(hasCameraPermission()) }
    var permissionAsked by rememberSaveable { mutableStateOf(false) }
    var permanentlyDenied by rememberSaveable { mutableStateOf(false) }
    var autoRequested by rememberSaveable { mutableStateOf(false) }
    var cameraError by remember { mutableStateOf<String?>(null) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { result ->
        granted = result
        permissionAsked = true
        if (result) {
            permanentlyDenied = false
            cameraError = null
        } else {
            // Ohne Rationale-Dialog kann Android weitere Anfragen still
            // ablehnen. Dann fuehrt nur der Weg ueber die App-Einstellungen weiter.
            permanentlyDenied = !canAskAgain()
        }
    }

    LaunchedEffect(Unit) {
        granted = hasCameraPermission()
        if (granted) {
            permissionAsked = true
            permanentlyDenied = false
        } else if (!autoRequested) {
            // Nur einmal automatisch fragen; danach loest der Button die Anfrage aus.
            autoRequested = true
            permissionAsked = true
            if (!permanentlyDenied) {
                permissionLauncher.launch(Manifest.permission.CAMERA)
            }
        }
    }

    // Nach der Rueckkehr aus den Systemeinstellungen den echten Berechtigungsstand
    // uebernehmen, statt auf dem alten Zustand stehen zu bleiben.
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val nowGranted = hasCameraPermission()
                granted = nowGranted
                if (nowGranted) {
                    permissionAsked = true
                    permanentlyDenied = false
                    cameraError = null
                } else if (permissionAsked && !canAskAgain()) {
                    permanentlyDenied = true
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    BackHandler { onClose() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        if (granted) {
            CameraQrPreview(
                onResult = onResult,
                onError = { message -> cameraError = message },
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                )
                Spacer(modifier = Modifier.weight(1f))
                TextButton(onClick = onClose) {
                    Text("Schließen", color = Color.White)
                }
            }

            Spacer(modifier = Modifier.weight(1f))

            if (granted) {
                Text(
                    text = cameraError ?: "QR-Code in den Rahmen halten",
                    fontSize = 14.sp,
                    color = if (cameraError != null) Color(0xFFFFB4AB) else Color.White.copy(alpha = 0.85f),
                )
            } else {
                Text(
                    text = when {
                        permanentlyDenied -> stringResource(R.string.camera_permission_permanently_denied)
                        permissionAsked -> "Kamera-Zugriff wurde nicht erlaubt."
                        else -> "Für den Scanner wird die Kamera benötigt."
                    },
                    fontSize = 15.sp,
                    color = Color.White,
                )
                Spacer(modifier = Modifier.height(12.dp))
                if (permanentlyDenied) {
                    Button(onClick = {
                        val intent = Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", context.packageName, null),
                        )
                        runCatching { context.startActivity(intent) }
                            .onFailure { Log.w(TAG, "App-Einstellungen konnten nicht geoeffnet werden", it) }
                    }) {
                        Text(stringResource(R.string.camera_open_settings))
                    }
                } else {
                    Button(onClick = {
                        permissionAsked = true
                        permissionLauncher.launch(Manifest.permission.CAMERA)
                    }) {
                        Text(stringResource(R.string.camera_permission))
                    }
                }
                TextButton(onClick = onClose) {
                    Text(stringResource(android.R.string.cancel), color = Color.White)
                }
            }

            Spacer(modifier = Modifier.weight(1f))
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
private fun CameraQrPreview(onResult: (String) -> Unit, onError: (String) -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }
    val resultDelivered = remember { AtomicBoolean(false) }
    val scanner = remember {
        BarcodeScanning.getClient(
            BarcodeScannerOptions.Builder()
                .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
                .build()
        )
    }
    val executor = remember(context) { ContextCompat.getMainExecutor(context) }
    var cameraProvider by remember { mutableStateOf<ProcessCameraProvider?>(null) }

    DisposableEffect(lifecycleOwner) {
        onDispose {
            runCatching { scanner.close() }
            runCatching { cameraProvider?.unbindAll() }
        }
    }

    LaunchedEffect(lifecycleOwner) {
        val provider = awaitCameraProvider(context, executor)
        if (provider == null) {
            onError(context.getString(R.string.camera_start_failed))
            return@LaunchedEffect
        }
        cameraProvider = provider
        try {
            val preview = Preview.Builder().build().also {
                it.setSurfaceProvider(previewView.surfaceProvider)
            }
            val analysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()

            analysis.setAnalyzer(executor) { imageProxy: ImageProxy ->
                @Suppress("UnsafeOptInUsageError")
                val mediaImage = imageProxy.image
                if (mediaImage == null || resultDelivered.get()) {
                    imageProxy.close()
                    return@setAnalyzer
                }
                val image = InputImage.fromMediaImage(mediaImage, imageProxy.imageInfo.rotationDegrees)
                scanner.process(image)
                    .addOnSuccessListener { barcodes ->
                        val raw = barcodes.firstOrNull()?.rawValue
                        if (raw != null && resultDelivered.compareAndSet(false, true)) {
                            onResult(raw)
                        }
                    }
                    .addOnFailureListener { e ->
                        Log.w(TAG, "QR-Erkennung fehlgeschlagen", e)
                    }
                    .addOnCompleteListener { imageProxy.close() }
            }

            provider.unbindAll()
            provider.bindToLifecycle(
                lifecycleOwner,
                CameraSelector.DEFAULT_BACK_CAMERA,
                preview,
                analysis,
            )
        } catch (e: Exception) {
            Log.w(TAG, "Kamera konnte nicht gestartet werden", e)
            runCatching { provider.unbindAll() }
            val reason = e.message?.trim().orEmpty()
            onError(
                if (reason.isEmpty()) context.getString(R.string.camera_start_failed)
                else context.getString(R.string.camera_start_failed_reason, reason)
            )
        }
    }

    AndroidView(
        factory = { previewView },
        modifier = Modifier.fillMaxSize(),
    )
}

/** Wartet nicht blockierend auf den CameraX-Provider; null bei Initialisierungsfehler. */
private suspend fun awaitCameraProvider(
    context: Context,
    executor: Executor,
): ProcessCameraProvider? = suspendCancellableCoroutine { continuation ->
    val future = runCatching { ProcessCameraProvider.getInstance(context) }.getOrNull()
    if (future == null) {
        if (continuation.isActive) continuation.resume(null)
        return@suspendCancellableCoroutine
    }
    future.addListener({
        val provider = runCatching { future.get() }.getOrNull()
        if (continuation.isActive) continuation.resume(provider)
    }, executor)
}

@Composable
fun SetupScreen(profile: Profile, onSave: (Profile) -> Unit, onCancel: (() -> Unit)?) {
    var step by remember { mutableIntStateOf(1) }
    var name by remember { mutableStateOf(profile.name) }
    var host by remember { mutableStateOf(profile.host) }
    var port by remember { mutableStateOf(profile.port) }
    var user by remember { mutableStateOf(profile.user) }
    var pass by remember { mutableStateOf(profile.pass) }
    var pass2 by remember { mutableStateOf(profile.pass) }
    var mac by remember { mutableStateOf(profile.mac) }
    var wolEnabled by remember { mutableStateOf(profile.mac.isNotBlank()) }
    var broadcast by remember { mutableStateOf(profile.broadcast) }
    var showPass by remember { mutableStateOf(false) }
    var formError by remember { mutableStateOf<String?>(null) }
    var scanMessage by remember { mutableStateOf<String?>(null) }
    var showScanner by remember { mutableStateOf(false) }
    var macMessage by remember { mutableStateOf<String?>(null) }
    var lookingUpMac by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    val connectionReady = host.isNotBlank() && isValidPort(port)

    // Auto-Entdeckung: PC-Steuerung-Agenten im lokalen WLAN-Subnetz finden
    var discoveryResults by remember { mutableStateOf<List<DiscoveredPc>>(emptyList()) }
    var discovering by remember { mutableStateOf(false) }
    var discoveryError by remember { mutableStateOf<String?>(null) }

    if (showScanner) {
        QrScannerScreen(
            title = "QR-Code vom PC scannen",
            onResult = { raw ->
                showScanner = false
                val pairing = parsePcSetupQr(raw)
                if (pairing == null) {
                    scanMessage = ctx.getString(R.string.qr_scan_invalid)
                } else {
                    name = pairing.name
                    host = pairing.host
                    port = pairing.port.toString()
                    if (pairing.mac != null) {
                        mac = pairing.mac
                        wolEnabled = true
                    }
                    pairing.user?.let { user = it }
                    pairing.password?.let {
                        pass = it
                        pass2 = it
                    }
                    val hasCredentials = pairing.user != null || pairing.password != null
                    scanMessage = when {
                        hasCredentials && pairing.mac != null ->
                            ctx.getString(R.string.qr_setup_imported_credentials, pairing.name)
                        hasCredentials ->
                            ctx.getString(R.string.qr_setup_imported_credentials_mac_missing, pairing.name)
                        pairing.mac != null ->
                            ctx.getString(R.string.qr_setup_imported, pairing.name)
                        else ->
                            ctx.getString(R.string.qr_setup_imported_mac_missing, pairing.name)
                    }
                    formError = null
                }
            },
            onClose = { showScanner = false },
        )
        return
    }

    fun testConnection() {
        if (!connectionReady) {
            testResult = "Erst IP und Port eintragen."
            return
        }
        scope.launch {
            testing = true
            testResult = null
            val result = withContext(Dispatchers.IO) {
                try {
                    val body = httpCall("http://${host.trim()}:${port.trim()}", "/setup-status", null)
                    if (body.startsWith("HTTP ")) body else "Erreichbar: der PC antwortet."
                } catch (e: Exception) {
                    "Nicht erreichbar: ${e.message ?: "Fehler"}"
                }
            }
            testResult = result
            testing = false
        }
    }

    fun lookupMac() {
        if (!connectionReady) {
            macMessage = "Erst IP und Port eintragen."
            return
        }
        scope.launch {
            lookingUpMac = true
            macMessage = null
            val body = withContext(Dispatchers.IO) {
                runCatching {
                    httpCall("http://${host.trim()}:${port.trim()}", "/pairing-info", null)
                }.getOrNull()
            }
            lookingUpMac = false
            val found = body?.let { parsePairingMac(it) }
            if (found != null) {
                mac = found
                macMessage = "MAC vom PC übernommen: $found"
            } else {
                macMessage = "Am PC ist Wake-on-LAN noch nicht eingerichtet. MAC manuell eingeben oder im Web-Setup aktivieren."
            }
        }
    }

    fun save() {
        when {
            pass.isNotEmpty() && pass != pass2 -> formError = ctx.getString(R.string.passwords_mismatch)
            wolEnabled && (mac.isBlank() || !isValidMac(mac)) -> formError = "MAC-Format: AA:BB:CC:DD:EE:FF"
            else -> {
                formError = null
                onSave(
                    profile.copy(
                        name = name.trim().ifBlank { "PC" },
                        host = host.trim(),
                        port = port.trim(),
                        user = user.trim(),
                        pass = pass,
                        mac = if (wolEnabled) mac.trim() else "",
                        broadcast = broadcast.trim().ifBlank { "255.255.255.255" },
                        defaultDelay = profile.defaultDelay,
                    )
                )
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                text = "Einrichten",
                fontSize = 34.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground
            )
            Text(
                text = "Einmal einrichten, danach startet die App direkt.",
                fontSize = 16.sp,
                color = MaterialTheme.colorScheme.outline
            )

            // Schritt 0 (Auswahl "QR oder manuell") ist entfernt: Der Assistent startet
            // direkt bei Schritt 1, links/rechts gilt derselbe Ablauf. QR-Scan ist ein
            // optionaler Abkuerzungs-Button, der die Felder automatisch fuellt.
            Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    repeat(4) { i ->
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(4.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(
                                    if (i < step) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.surfaceVariant
                                )
                        )
                    }
                }
                Text(
                    text = when (step) {
                        1 -> "Schritt 1 · Verbindung"
                        2 -> "Schritt 2 · Wake-on-LAN (optional)"
                        3 -> "Schritt 3 · Anmeldung"
                        else -> "Schritt 4 · Fertig"
                    },
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.outline
                )

                ElevatedCard(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(28.dp),
                    colors = CardDefaults.elevatedCardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                    )
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        when (step) {
                            1 -> {
                                OutlinedButton(
                                    onClick = { showScanner = true },
                                    modifier = Modifier.fillMaxWidth().height(56.dp),
                                    shape = RoundedCornerShape(16.dp)
                                ) {
                                    Text("QR-Code vom PC scannen (schnellster Weg)")
                                }
                                                scanMessage?.let {
                                                    Text(text = it, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                                                }
                                                val noneText = stringResource(R.string.setup_discover_none)
                                                OutlinedButton(
                                                    onClick = {
                                                        discovering = true
                                                        discoveryError = null
                                                        discoveryResults = emptyList()
                                                        scope.launch {
                                                            val found = withContext(Dispatchers.IO) { discoverPcs(ctx) }
                                                            discovering = false
                                                            discoveryResults = found
                                                            if (found.isEmpty()) {
                                                                discoveryError = noneText
                                                            }
                                                        }
                                                    },
                                                    enabled = !discovering,
                                                    modifier = Modifier.fillMaxWidth().height(56.dp),
                                                    shape = RoundedCornerShape(16.dp)
                                                ) {
                                                    if (discovering) {
                                                        Row(
                                                            modifier = Modifier.fillMaxWidth(),
                                                            horizontalArrangement = Arrangement.Center,
                                                            verticalAlignment = Alignment.CenterVertically
                                                        ) {
                                                            LoadingIndicator(
                                                                modifier = Modifier.size(24.dp),
                                                                                                                                color = MaterialTheme.colorScheme.onPrimary
                                                            )
                                                            Spacer(modifier = Modifier.width(8.dp))
                                                            Text(stringResource(R.string.setup_discover_searching))
                                                        }
                                                    } else {
                                                        Text(stringResource(R.string.setup_discover))
                                                    }
                                                }
                                                discoveryError?.let {
                                                    Text(text = it, fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                                                }
                                                discoveryResults.forEach { pc ->
                                                    Row(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        Column(modifier = Modifier.weight(1f)) {
                                                            Text(
                                                                text = pc.name,
                                                                fontWeight = FontWeight.SemiBold
                                                            )
                                                            Text(
                                                                text = "${pc.host}:${pc.port}",
                                                                fontSize = 12.sp,
                                                                color = MaterialTheme.colorScheme.outline
                                                            )
                                                            if (pc.wolEnabled) {
                                                                Text(
                                                                    text = "WoL-MAC: ${pc.mac ?: "–"}",
                                                                    fontSize = 12.sp,
                                                                    color = MaterialTheme.colorScheme.outline
                                                                )
                                                            }
                                                        }
                                                        Button(
                                                            onClick = {
                                                                name = pc.name
                                                                host = pc.host
                                                                port = pc.port.toString()
                                                                mac = pc.mac ?: ""
                                                                wolEnabled = pc.mac != null
                                                                discoveryResults = emptyList()
                                                                discoveryError = null
                                                            },
                                                            modifier = Modifier.padding(horizontal = 8.dp),
                                                            shape = RoundedCornerShape(16.dp)
                                                        ) {
                                                            Text(stringResource(R.string.setup_discover_adopt))
                                                        }
                                                    }
                                                }
                                                Text(
                                                    text = "Oder die Felder darunter selbst ausfüllen.",
                                                    fontSize = 12.sp,
                                                    color = MaterialTheme.colorScheme.outline
                                                )
                                OutlinedTextField(
                                    value = name,
                                    onValueChange = { name = it },
                                    label = { Text("Name (z. B. Wohnzimmer-PC)") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                OutlinedTextField(
                                    value = host,
                                    onValueChange = { host = it; testResult = null },
                                    label = { Text("IP des PCs") },
                                    placeholder = { Text("192.168.1.100") },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                                    modifier = Modifier.fillMaxWidth()
                                )
                                OutlinedTextField(
                                    value = port,
                                    onValueChange = { port = it; testResult = null },
                                    label = { Text("Port") },
                                    singleLine = true,
                                    isError = port.isNotBlank() && !isValidPort(port),
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Button(
                                    onClick = ::testConnection,
                                    enabled = connectionReady && !testing,
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(16.dp)
                                ) {
                                    if (testing) {
                                        LoadingIndicator(
                                            modifier = Modifier.size(24.dp),
                                                                                        color = MaterialTheme.colorScheme.onPrimary
                                        )
                                    } else {
                                        Text(stringResource(R.string.test_connection))
                                    }
                                }
                                testResult?.let {
                                    Text(
                                        text = it,
                                        fontSize = 12.sp,
                                        color = if (it.startsWith("Erreichbar")) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.error
                                        }
                                    )
                                }
                            }
                            2 -> {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "Wake-on-LAN aktivieren",
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Text(
                                            text = "Optional. Nur zuverlässig mit Ethernet-Kabel.",
                                            fontSize = 12.sp,
                                            color = MaterialTheme.colorScheme.outline
                                        )
                                    }
                                    Switch(
                                        checked = wolEnabled,
                                        onCheckedChange = {
                                            wolEnabled = it
                                            formError = null
                                            macMessage = null
                                        }
                                    )
                                }
                                if (wolEnabled) {
                                    OutlinedTextField(
                                        value = mac,
                                        onValueChange = { mac = it; formError = null; macMessage = null },
                                        label = { Text("MAC-Adresse (für WoL)") },
                                        placeholder = { Text("AA:BB:CC:DD:EE:FF") },
                                        singleLine = true,
                                        isError = !isValidMac(mac),
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    OutlinedButton(
                                        onClick = ::lookupMac,
                                        enabled = connectionReady && !lookingUpMac,
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(16.dp)
                                    ) {
                                        if (lookingUpMac) {
                                            LoadingIndicator(
                                                modifier = Modifier.size(24.dp),
                                                                                            )
                                            Spacer(modifier = Modifier.width(8.dp))
                                        }
                                        Text("MAC automatisch vom PC holen")
                                    }
                                    macMessage?.let {
                                        Text(
                                            text = it,
                                            fontSize = 12.sp,
                                            color = if (it.startsWith("MAC vom PC")) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.outline
                                            }
                                        )
                                    }
                                    OutlinedTextField(
                                        value = broadcast,
                                        onValueChange = { broadcast = it },
                                        label = { Text("Broadcast-Adresse (WoL)") },
                                        placeholder = { Text("255.255.255.255") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            }
                            3 -> {
                                OutlinedTextField(
                                    value = user,
                                    onValueChange = { user = it },
                                    label = { Text(stringResource(R.string.username_label)) },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                OutlinedTextField(
                                    value = pass,
                                    onValueChange = { pass = it; formError = null },
                                    label = { Text(stringResource(R.string.password_label)) },
                                    singleLine = true,
                                    visualTransformation = if (showPass) {
                                        VisualTransformation.None
                                    } else {
                                        PasswordVisualTransformation()
                                    },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                    trailingIcon = {
                                        TextButton(onClick = { showPass = !showPass }) {
                                            Text(if (showPass) stringResource(R.string.password_hide) else stringResource(R.string.password_show), fontSize = 12.sp)
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                OutlinedTextField(
                                    value = pass2,
                                    onValueChange = { pass2 = it; formError = null },
                                    label = { Text(stringResource(R.string.repeat_password_label)) },
                                    singleLine = true,
                                    isError = pass2.isNotEmpty() && pass != pass2,
                                    visualTransformation = if (showPass) {
                                        VisualTransformation.None
                                    } else {
                                        PasswordVisualTransformation()
                                    },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Text(
                                    text = "Zugangsdaten einmalig in der Web-Oberfläche am PC anlegen: http://localhost:8000/",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.outline
                                )
                            }
                            else -> {
                                Text(
                                    text = "Alles bereit. Gespeichert wird:",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "Name: ${name.trim().ifBlank { "PC" }}\n" +
                                        "Verbindung: ${host.trim()}:${port.trim()}\n" +
                                        "WoL: " + (if (wolEnabled) mac.trim() else "aus") + "\n" +
                                        "Anmeldung: ${user.trim().ifBlank { "ohne (nur lokal)" }}",
                                    fontSize = 13.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    lineHeight = 20.sp
                                )
                            }
                        }
                        formError?.let {
                            Text(text = it, fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (step > 1) {
                        OutlinedButton(
                            onClick = { step--; formError = null },
                            modifier = Modifier.weight(1f).height(52.dp),
                            shape = RoundedCornerShape(16.dp)
                        ) {
                            Text("Zurück")
                        }
                    }
                    Button(
                        onClick = {
                            when {
                                step == 1 && !connectionReady -> {
                                    formError = "Bitte gültige IP und Port angeben"
                                }
                                step == 2 && wolEnabled && (mac.isBlank() || !isValidMac(mac)) -> {
                                    formError = "MAC-Format: AA:BB:CC:DD:EE:FF"
                                }
step == 3 && pass.isNotEmpty() && pass != pass2 -> {
                                    formError = ctx.getString(R.string.passwords_mismatch)
                                }
                                step < 4 -> { formError = null; step++ }
                                else -> save()
                            }
                        },
                        enabled = step != 1 || connectionReady,
                        modifier = Modifier.weight(1f).height(52.dp),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Text(if (step == 4) "Speichern" else "Weiter", fontSize = 16.sp)
                    }
                }
                if (onCancel != null) {
                    OutlinedButton(
                        onClick = onCancel,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(stringResource(R.string.setup_cancel))
                    }
                }
        }
    }
}

@Composable
fun MainApp(
    profiles: List<Profile>,
    activeId: String,
    onProfilesChange: (List<Profile>, String?) -> Unit,
    settings: AppSettings = AppSettings(),
    onSettingsChange: (AppSettings) -> Unit = {},
    startWithShutdownConfirm: Boolean = false,
    onConfirmConsumed: () -> Unit = {},
    startWithWake: Boolean = false,
    onWakeConsumed: () -> Unit = {},
) {
    val active = profiles.firstOrNull { it.id == activeId } ?: profiles.first()

    // Eigener, kleiner Navigations-State (keine Bibliothek): die Startseite ist
    // das Kachel-Raster, jede Kachel oeffnet genau eine Aktionsseite.
    var route by remember { mutableStateOf<Route>(Route.Home) }
    var state by remember { mutableStateOf(AgentState()) }
    var message by remember { mutableStateOf<String?>(null) }
    // Zuletzt gemeldete Bind-Adresse des Agenten + anstehender Hinweis bei Wechsel.
    var lastBind by remember { mutableStateOf<String?>(null) }
    var bindNotice by remember { mutableStateOf<String?>(null) }
    var refresh by remember { mutableStateOf(0) }
    var showShutdownConfirm by remember { mutableStateOf(false) }
    var showHibernateConfirm by remember { mutableStateOf(false) }
    var showLog by remember { mutableStateOf(false) }
    var logText by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }
    var lastUpdatedAt by remember { mutableLongStateOf(0L) }
    var nowTick by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var wakePendingUntil by remember { mutableLongStateOf(0L) }
    var pendingLeft by remember { mutableIntStateOf(0) }
    // Mini-Agent (`pc-mini-agent.exe`): letzte Antwort von GET /mini/ping.
    // Wird nur abgefragt, solange die App sichtbar ist - keine Dauerverbindung.
    var mini by remember { mutableStateOf<MiniStatus?>(null) }
    // Nach bewusstem "Service schliessen" startet nichts automatisch neu, bis
    // die App verlassen/neu geoeffnet oder "Service starten" gedrueckt wird.
    var serviceStoppedByUser by remember { mutableStateOf(false) }
    var serviceAutoStartTried by remember { mutableStateOf(false) }
    var showServiceStopConfirm by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    val snackbarHostState = remember { SnackbarHostState() }
    val versionName = remember {
        runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull() ?: "?"
    }

    // Marktplatz-Zustand: installierte Module sind persistent, der Katalog
    // startet lokal und wird beim ersten Start vom GitHub-Repo aufgefrischt.
    var installedModules by remember { mutableStateOf(ModuleStore.load(context)) }
    // Installationsversionen (Phase F5): JSON `{"<id>": <version>}`. Ohne
    // Eintrag (Altdaten) gilt Version 1, damit ein Katalog-Update auffaellt.
    var moduleVersionsRaw by remember { mutableStateOf(ModuleStore.loadVersionsRaw(context)) }
    val moduleVersions = remember(moduleVersionsRaw) { installedVersions(moduleVersionsRaw) }
    var catalogModules by remember { mutableStateOf(defaultCatalog()) }
    var catalogSource by remember { mutableStateOf("Lokal (Fallback)") }
    var catalogRefresh by remember { mutableStateOf(0) }
    // Modulkatalog (GitHub/Cache) wird im Hintergrund geholt; der Knopf zeigt
    // waehrenddessen einen unbestimmten Indikator.
    var catalogLoading by remember { mutableStateOf(true) }

    // Plugins des PC-Agenten: Liste und Katalog kommen vom laufenden Agenten,
    // nicht aus der App selbst. Nachgeladen, sobald die Startseite oder die
    // Plugins-Seite sichtbar wird.
    var plugins by remember { mutableStateOf<List<PluginInfo>>(emptyList()) }
    var pluginCatalog by remember { mutableStateOf<List<PluginCatalogEntry>>(emptyList()) }
    var pluginRefresh by remember { mutableIntStateOf(0) }
    // Kurze Wartezeit beim Laden/Abrufen der Plugin-Liste und des Katalogs.
    var pluginsLoading by remember { mutableStateOf(true) }
    // Welche Plugin-Aktion laeuft gerade ("install:<id>", "update:<id>",
    // "start:<id>", "stop:<id>", "settings:<id>", "optimize")? Nur die
    // betroffene Zeile/seite zeigt den Indikator, nicht die ganze Liste.
    var pluginBusyKey by remember { mutableStateOf<String?>(null) }
    // Detailseite: Ausgabe/Einstellungen/Ereignisse/Daten werden beim Oeffnen
    // und bei "Aktualisieren" neu geholt.
    var pluginDetailLoading by remember { mutableStateOf(false) }
    var pluginDetailId by remember { mutableStateOf("") }

    // Offline-Cache (P2): Zeitpunkt des angezeigten Stands je Bereich. "Offline"
    // nur bei Verbindungsfehler; "Fresh" = seit dem Profilwechsel vom PC geladen
    // (dann ueberschreibt der Cache die Anzeige nicht mehr).
    var pluginsCachedAt by remember { mutableStateOf<Long?>(null) }
    var pluginsOffline by remember { mutableStateOf(false) }
    var pluginsFresh by remember { mutableStateOf(false) }
    var routinesCachedAt by remember { mutableStateOf<Long?>(null) }
    var routinesOffline by remember { mutableStateOf(false) }
    var routinesFresh by remember { mutableStateOf(false) }
    var templatesFresh by remember { mutableStateOf(false) }

    // Kachel-Kurzstatus: Steam, Routinen und Ereignisse. Alles tolerant, weil
    // /steam und /downloads erst mit einem neuen Agenten kommen (404 -> null).
    var steam by remember { mutableStateOf<SteamStatus?>(null) }
    var steamLoading by remember { mutableStateOf(true) }
    var routines by remember { mutableStateOf<List<RoutineInfo>>(emptyList()) }
    var routinesLoading by remember { mutableStateOf(true) }
    // Vorlagen (`GET /routine-templates`): bleibt leer, wenn der Agent die
    // Route nicht kennt - die Seite blendet den Abschnitt dann aus.
    var routineTemplates by remember { mutableStateOf<List<RoutineTemplate>>(emptyList()) }
    var events by remember { mutableStateOf<List<AgentEvent>>(emptyList()) }
    // Verlauf-Seite: Ereignisse und Logdatei werden zusammen geladen.
    var historyLoading by remember { mutableStateOf(false) }

    // Systemwerte (`GET /sensors`): null = noch nie geladen. Die Seite fragt nur
    // ab, solange sie offen ist (siehe LaunchedEffect weiter unten), die
    // Startseite nutzt denselben Wert nur fuer den Kurzstatus der Kachel.
    var sensors by remember { mutableStateOf<SensorsStatus?>(null) }
    var sensorsRefreshing by remember { mutableStateOf(false) }
    var sensorsRefresh by remember { mutableIntStateOf(0) }

    // Warnungen (`GET /warnings`): Regeln, aktive Warnungen, Verlauf. Wie bei
    // Systemwerten wird nur geladen, solange die Seite offen ist.
    var warnings by remember { mutableStateOf<WarningsStatus?>(null) }
    var warningsError by remember { mutableStateOf<String?>(null) }
    var warningsRefreshing by remember { mutableStateOf(false) }
    var warningsRefresh by remember { mutableIntStateOf(0) }

    // Wake & Login (ADR-002): Status aus `GET /auto-logon`. Benutzer und die
    // Klartext-Freigabe stehen im Profil; das Windows-Kennwort liegt nur
    // verschluesselt im AutoLogonStore (oder gar nicht).
    var autoLogonStatus by remember { mutableStateOf<AutoLogonStatus?>(null) }
    var autoLogonLoading by remember { mutableStateOf(false) }
    var autoLogonUser by remember { mutableStateOf(active.autoLogonUser) }
    var autoLogonPass by remember { mutableStateOf("") }
    var autoLogonRemember by remember { mutableStateOf(false) }
    var autoLogonAllow by remember { mutableStateOf(active.autoLogonAllowInsecure) }

    // Plugin-Detailseite: Ausgabe der letzten Zeilen (`GET /plugins/{id}/output`).
    var pluginOutput by remember { mutableStateOf("") }

    // Plugin-Detailseite (Phase G4): Schema und Werte aus
    // `GET /plugins/{id}/settings`. Ohne Schema bleibt der Abschnitt aus.
    var pluginSettings by remember { mutableStateOf<PluginSettingsSchema?>(null) }
    var pluginSettingsValues by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var pluginSettingsNotice by remember { mutableStateOf<String?>(null) }
    var pluginSettingsError by remember { mutableStateOf<String?>(null) }

    // Plugin-Detailseite (Phase M4): Ereignisse und freie Daten.
    var pluginEvents by remember { mutableStateOf<List<PluginEvent>>(emptyList()) }
    var pluginData by remember { mutableStateOf<PluginData?>(null) }
    var pluginUpdateAvailable by remember { mutableStateOf(false) }
    var pluginInstalledVersion by remember { mutableStateOf("") }
    var pluginCatalogVersion by remember { mutableStateOf("") }

    // Spiele-Optimierung (`GET /games` + `GET /game-config`). `gameConfig` bleibt
    // null, wenn der Agent /game-config nicht kennt - dann ist nur Lesen moeglich.
    var games by remember { mutableStateOf<List<GameEntry>>(emptyList()) }
    var gameConfig by remember { mutableStateOf<GameConfig?>(null) }
    var gamesLoading by remember { mutableStateOf(true) }
    var gamesRefresh by remember { mutableIntStateOf(0) }
    // `POST /games/scan` durchsucht Steam, Epic, GOG und eigene Ordner; das
    // dauert laenger und laeuft ohne bekannten Fortschritt (unbestimmt).
    var gamesScanning by remember { mutableStateOf(false) }

    fun installModule(module: CatalogModule) {
        val next = installedModules + module.id
        // Beim Installieren wird die Katalogversion festgeschrieben.
        val nextVersions = withInstalledVersion(moduleVersionsRaw, module.id, module.version)
        ModuleStore.save(context, next)
        ModuleStore.saveVersions(context, nextVersions)
        installedModules = next
        moduleVersionsRaw = nextVersions
        message = "${module.name} installiert"
    }

    fun uninstallModule(module: CatalogModule) {
        val next = installedModules - module.id
        // Mit der Installation verschwindet auch der Versions-Eintrag.
        val nextVersions = withoutInstalledVersion(moduleVersionsRaw, module.id)
        ModuleStore.save(context, next)
        ModuleStore.saveVersions(context, nextVersions)
        installedModules = next
        moduleVersionsRaw = nextVersions
        message = "${module.name} deinstalliert"
    }

    /**
     * Update eines installierten Moduls: die Version wandert auf den
     * Katalogstand, das Modul bleibt installiert. Kein Downgrade - der Aufruf
     * kommt nur, wenn [moduleUpdateAvailable] wahr ist.
     */
    fun updateModule(module: CatalogModule) {
        val nextVersions = withInstalledVersion(moduleVersionsRaw, module.id, module.version)
        ModuleStore.saveVersions(context, nextVersions)
        moduleVersionsRaw = nextVersions
        message = "${module.name} aktualisiert"
    }

    // ---------------- Plugins des Agenten ----------------

    fun pluginAction(
        path: String,
        method: String,
        success: String,
        busyKey: String? = null,
        afterSuccess: () -> Unit = {},
    ) {
        if (busy) return
        if (pluginsOffline) {
            message = context.getString(R.string.cache_action_offline)
            return
        }
        scope.launch {
            busy = true
            pluginBusyKey = busyKey
            try {
                val result = withContext(Dispatchers.IO) {
                    try {
                        httpCall(active.base, path, active.authHeader(), method)
                    } catch (e: Exception) {
                        Log.e(TAG, "Plugin-Aktion fehlgeschlagen: $path", e)
                        "Nicht erreichbar: ${e.message ?: "Fehler"}"
                    }
                }
                val failed = result.startsWith("HTTP ") || result.startsWith("Nicht")
                message = if (failed) result else success
                if (!failed) afterSuccess()
                pluginRefresh++
            } finally {
                pluginBusyKey = null
                busy = false
            }
        }
    }

    /**
     * Start eines Plugins: je nach Einstellung bleibt die Detailseite offen
     * ("Manager offen lassen", Default) oder es geht zurueck zur Uebersicht.
     */
    fun startPlugin(plugin: PluginInfo) = {
        val pluginAutoClose = settings.pluginAutoClose[plugin.id] ?: settings.pluginAutoClose["*"] ?: false
        pluginAction("/plugins/${plugin.id}/start", "POST", "${plugin.name} gestartet", "start:${plugin.id}") {
            if (pluginAutoClose) route = Route.Plugins
        }
    }()

    fun stopPlugin(plugin: PluginInfo) =
        pluginAction("/plugins/${plugin.id}/stop", "POST", "${plugin.name} beendet", "stop:${plugin.id}")

    /**
     * "Optimieren" auf der Spiel-Detailseite: startet `game-optimizer` fuer
     * genau dieses Spiel (EXE-Pfad als `game`-Parameter). Laeuft der Optimierer
     * schon (anderes Spiel), wird er zuerst beendet und neu gestartet.
     */
    fun optimizeGame(game: GameEntry) {
        if (busy) return
        scope.launch {
            busy = true
            pluginBusyKey = "optimize"
            try {
                val target = game.exe.ifBlank { game.name }
                val encoded = Uri.encode(target)
                val result = withContext(Dispatchers.IO) {
                    try {
                        val startPath = "/plugins/game-optimizer/start?game=$encoded"
                        var answer = httpCall(active.base, startPath, active.authHeader(), "POST")
                        if (answer.startsWith("HTTP ") && answer.contains("laeuft bereits")) {
                            httpCall(active.base, "/plugins/game-optimizer/stop", active.authHeader(), "POST")
                            answer = httpCall(active.base, startPath, active.authHeader(), "POST")
                        }
                        answer
                    } catch (e: Exception) {
                        Log.e(TAG, "Spiel-Optimierung fehlgeschlagen", e)
                        "Nicht erreichbar: ${e.message ?: "Fehler"}"
                    }
                }
                val failed = result.startsWith("HTTP ") || result.startsWith("Nicht")
                message = if (failed) {
                    result
                } else {
                    context.getString(R.string.games_optimize_started_message, game.name)
                }
                pluginRefresh++
            } finally {
                pluginBusyKey = null
                busy = false
            }
        }
    }

    fun stopOptimizer() =
        pluginAction("/plugins/game-optimizer/stop", "POST", context.getString(R.string.games_optimize_stopped), "optimize")

    // Nach dem Entfernen existiert die Detailseite nicht mehr - zurueck zur Liste.
    fun removePlugin(plugin: PluginInfo) =
        pluginAction("/plugins/${plugin.id}", "DELETE", "${plugin.name} entfernt", "remove:${plugin.id}") {
            route = Route.Plugins
        }

    fun installPlugin(entry: PluginCatalogEntry) =
        pluginAction("/plugins/${entry.id}/install", "POST", "${entry.name} installiert", "install:${entry.id}")

    fun updatePlugin(entry: PluginCatalogEntry) =
        pluginAction("/plugins/${entry.id}/update", "POST", "${entry.name} aktualisiert", "update:${entry.id}")

    // Modulkatalog: GitHub, bei Erfolg persistiert. Offline zuerst der letzte
    // gespeicherte Stand, erst dann der eingebaute Fallback.
    LaunchedEffect(catalogRefresh) {
        catalogLoading = true
        try {
            val cache = pluginCacheOf(context)
            val (modules, source) = withContext(Dispatchers.IO) {
                val body = runCatching { fetchRemoteCatalogBody() }
                    .onFailure { Log.e(TAG, "Katalog nicht erreichbar", it) }
                    .getOrNull()
                val remote = body?.let { runCatching { parseCatalog(it) }.getOrNull() }.orEmpty()
                if (body != null && remote.isNotEmpty()) {
                    cache.writeModules(body)
                    return@withContext mergeCatalog(defaultCatalog(), remote) to "GitHub (remote)"
                }
                val cached = cache.readModules()
                val cachedList = cached?.let { runCatching { parseCatalog(it.data) }.getOrNull() }.orEmpty()
                when {
                    cachedList.isNotEmpty() -> mergeCatalog(defaultCatalog(), cachedList) to
                        context.getString(R.string.market_source_cached, formatCacheTime(cached!!.fetchedAt))
                    body == null -> defaultCatalog() to "Lokal (offline)"
                    else -> defaultCatalog() to "Lokal"
                }
            }
            catalogModules = modules
            catalogSource = source
        } finally {
            catalogLoading = false
        }
    }

    LaunchedEffect(message) {
        message?.let {
            snackbarHostState.showSnackbar(it)
            message = null
        }
    }

    // Hinweis bei Wechsel der Bind-Adresse (nur wenn der Agent erreichbar ist):
    // "Schliessen" ueber das X (withDismissAction), "Aendern" fuehrt zu den
    // Einstellungen/Profilen.
    LaunchedEffect(bindNotice) {
        val bind = bindNotice ?: return@LaunchedEffect
        val result = snackbarHostState.showSnackbar(
            message = context.getString(R.string.bind_changed, bind),
            actionLabel = context.getString(R.string.bind_action_change),
            withDismissAction = true,
        )
        if (result == SnackbarResult.ActionPerformed) {
            route = Route.Settings
        }
        bindNotice = null
    }

    // Plugins immer frisch laden, wenn die Startseite oder die Plugins-Seite
    // sichtbar ist (Kachel-Kurzstatus bzw. volle Liste).
    /**
     * Cache-first (P2): zeigt den letzten gespeicherten Stand dieses Profils,
     * bevor der PC antwortet. Ein Bereich, den der PC schon frisch geliefert hat,
     * wird nicht mehr ueberschrieben.
     */
    suspend fun showCachedAgentData() {
        val profileId = active.id
        val cache = pluginCacheOf(context)
        val cachedPlugins = withContext(Dispatchers.IO) { cache.readList(profileId, CACHE_PLUGINS, ::parsePlugins) }
        val cachedCatalog = withContext(Dispatchers.IO) { cache.readList(profileId, CACHE_PLUGIN_CATALOG, ::parsePluginCatalog) }
        val cachedRoutines = withContext(Dispatchers.IO) { cache.readList(profileId, CACHE_ROUTINES, ::parseRoutines) }
        val cachedTemplates = withContext(Dispatchers.IO) { cache.readList(profileId, CACHE_ROUTINE_TEMPLATES, ::parseRoutineTemplates) }
        if (!pluginsFresh) {
            cachedPlugins?.let { plugins = it.value; pluginsCachedAt = it.fetchedAt }
            cachedCatalog?.let { pluginCatalog = it.value }
        }
        if (!routinesFresh) {
            cachedRoutines?.let {
                routines = it.value
                routinesCachedAt = it.fetchedAt
            }
        }
        if (!templatesFresh) cachedTemplates?.let { routineTemplates = it.value }
    }

    /** Plugins des PC-Agenten (`/plugins`, `/plugin-catalog`); Ausfall = Cache bleibt sichtbar. */
    suspend fun loadPlugins() {
        pluginsLoading = true
        try {
            showCachedAgentData()
            val profileId = active.id
            val base = active.base
            val auth = active.authHeader()
            val cache = pluginCacheOf(context)
            val answer = withContext(Dispatchers.IO) {
                try {
                    val list = httpCall(base, "/plugins", auth)
                    val catalog = httpCall(base, "/plugin-catalog", auth)
                    if (!list.startsWith("HTTP ")) cache.write(profileId, CACHE_PLUGINS, list)
                    if (!catalog.startsWith("HTTP ")) {
                        cache.write(profileId, CACHE_PLUGIN_CATALOG, catalog)
                        // Pakete nur, wenn der Katalog einen Hash nennt und noch nichts gespeichert ist.
                        parsePluginCatalog(catalog)
                            .filter { it.sha256.isNotEmpty() && !cache.hasBundle(profileId, it.id, it.version) }
                            .forEach { downloadPluginBundle(cache, profileId, base, auth, it.id, it.version, it.sha256) }
                    }
                    list to catalog
                } catch (e: Exception) {
                    Log.e(TAG, "Plugins konnten nicht geladen werden", e)
                    null
                }
            }
            if (answer == null) {
                pluginsOffline = true
                return
            }
            pluginsOffline = false
            val (list, catalog) = answer
            if (!list.startsWith("HTTP ")) {
                plugins = parsePlugins(list)
                pluginsFresh = true
                pluginsCachedAt = System.currentTimeMillis()
            }
            if (!catalog.startsWith("HTTP")) pluginCatalog = parsePluginCatalog(catalog)
        } finally {
            pluginsLoading = false
        }
    }

    // Profilwechsel: Stand des vorigen Profils verwerfen, dann den Cache des neuen zeigen.
    LaunchedEffect(active.id) {
        plugins = emptyList()
        pluginCatalog = emptyList()
        pluginsLoading = true
        pluginBusyKey = null
        pluginDetailLoading = false
        pluginDetailId = ""
        pluginsCachedAt = null
        pluginsOffline = false
        pluginsFresh = false
        routines = emptyList()
        routineTemplates = emptyList()
        routinesLoading = true
        routinesCachedAt = null
        routinesOffline = false
        routinesFresh = false
        templatesFresh = false
        gamesLoading = true
        gamesScanning = false
        historyLoading = false
        showCachedAgentData()
    }

    /**
     * Spiele-Liste (`GET /games`) und Konfiguration (`GET /game-config`) laden.
     * Der Agent fuehrt `custom` schon in die Liste ein; damit auch ein aelterer
     * Agent ohne dieses Verhalten vollstaendig aussieht, werden die manuellen
     * Spiele hier zusaetzlich zusammengefuehrt.
     */
    suspend fun loadGames() {
        gamesLoading = true
        try {
            val result = withContext(Dispatchers.IO) {
                try {
                    val list = parseGames(httpCall(active.base, "/games", active.authHeader()))
                    val config = parseGameConfig(httpCall(active.base, "/game-config", active.authHeader()))
                    list to config
                } catch (e: Exception) {
                    Log.e(TAG, "Spiele konnten nicht geladen werden", e)
                    emptyList<GameEntry>() to null
                }
            }
            val config = result.second
            games = if (config == null) result.first else mergeCustomGames(result.first, config.custom)
            gameConfig = config
        } finally {
            gamesLoading = false
        }
    }

    /** Letzte Ausgabezeilen eines Plugins (`GET /plugins/{id}/output?lines=100`). */
    suspend fun loadPluginOutput(id: String) {
        pluginOutput = withContext(Dispatchers.IO) {
            try {
                parsePluginOutput(
                    httpCall(active.base, "/plugins/$id/output?lines=100", active.authHeader())
                )
            } catch (e: Exception) {
                Log.e(TAG, "Plugin-Ausgabe nicht erreichbar", e)
                "Nicht erreichbar: ${e.message ?: "Fehler"}"
            }
        }
    }

    /**
     * Einstellungen eines Plugins (`GET /plugins/{id}/settings`). Fehlt die
     * Route (404, alter Agent) oder ist das Schema leer, bleibt [pluginSettings]
     * null und die Detailseite zeigt keinen Einstellungs-Abschnitt.
     */
    suspend fun loadPluginSettings(id: String) {
        // Neue Seite, neue Rueckmeldung: ein alter Hinweis darf nicht mitwandern.
        pluginSettingsNotice = null
        pluginSettingsError = null
        val parsed = withContext(Dispatchers.IO) {
            try {
                parsePluginSettings(
                    httpCall(active.base, "/plugins/$id/settings", active.authHeader())
                )
            } catch (e: Exception) {
                Log.e(TAG, "Plugin-Einstellungen nicht erreichbar", e)
                null
            }
        }
        pluginSettings = parsed
        pluginSettingsValues = if (parsed == null) emptyMap() else pluginSettingValues(parsed)
    }

    /**
     * Ereignisse eines Plugins (`GET /plugins/{id}/events`). Fehlt die Route
     * (alter Agent), bleibt die Liste leer.
     */
    suspend fun loadPluginEvents(id: String) {
        pluginEvents = withContext(Dispatchers.IO) {
            try {
                parsePluginEvents(
                    httpCall(active.base, "/plugins/$id/events", active.authHeader())
                )
            } catch (e: Exception) {
                Log.e(TAG, "Plugin-Ereignisse nicht erreichbar", e)
                emptyList()
            }
        }
    }

    /**
     * Freie Daten eines Plugins (`GET /plugins/{id}/data`). Fehlt die Route
     * (alter Agent), bleibt [pluginData] null.
     */
    suspend fun loadPluginData(id: String) {
        pluginData = withContext(Dispatchers.IO) {
            try {
                parsePluginData(
                    httpCall(active.base, "/plugins/$id/data", active.authHeader())
                )
            } catch (e: Exception) {
                Log.e(TAG, "Plugin-Daten nicht erreichbar", e)
                null
            }
        }
    }

    /**
     * Prueft, ob ein Katalog-Update fuer das Plugin verfuegbar ist. Vergleicht
     * die installierte Version (aus `GET /plugins`) mit der Katalogversion
     * (aus `GET /plugin-catalog`).
     */
    suspend fun loadPluginUpdateAvailable(id: String) {
        pluginUpdateAvailable = withContext(Dispatchers.IO) {
            try {
                val catalogEntry = pluginCatalog.firstOrNull { it.id == id }
                val installed = plugins.firstOrNull { it.id == id }
                if (catalogEntry == null || installed == null) {
                    return@withContext false
                } else {
                    val catNum = catalogEntry.version.toIntOrNull()
                    val insNum = installed.version.toIntOrNull()
                    when {
                        catNum != null && insNum != null -> catNum > insNum
                        else -> catalogEntry.version > installed.version
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Plugin-Update-Pruefung fehlgeschlagen", e)
                false
            }
        }
        pluginInstalledVersion = plugins.firstOrNull { it.id == id }?.version ?: ""
        pluginCatalogVersion = pluginCatalog.firstOrNull { it.id == id }?.version ?: ""
    }

    /**
     * Einstellungen speichern (`POST /plugins/{id}/settings`). Zahlenfelder
     * werden vorher gegen min/max geprueft, damit ungueltige Eingaben erst gar
     * nicht zum Agenten gehen. Schlaegt der Aufruf fehl (400/404/422), bleiben
     * die Eingaben stehen und der Grund wird deutsch angezeigt.
     */
    fun savePluginSettings(id: String) {
        val schema = pluginSettings ?: return
        if (busy) return
        val invalidNumber = schema.fields.any { field ->
            field.type == PluginSettingType.NUMBER &&
                checkPluginNumber(field, pluginSettingsValues[field.key].orEmpty()) != null
        }
        if (invalidNumber) {
            pluginSettingsNotice = null
            pluginSettingsError = context.getString(R.string.plugins_settings_invalid)
            return
        }
        scope.launch {
            busy = true
            pluginBusyKey = "settings:$id"
            try {
                val body = pluginSettingsBody(schema, pluginSettingsValues)
                val answer = withContext(Dispatchers.IO) {
                    try {
                        httpCall(active.base, "/plugins/$id/settings", active.authHeader(), "POST", body)
                    } catch (e: Exception) {
                        Log.e(TAG, "Plugin-Einstellungen nicht speicherbar", e)
                        "Nicht erreichbar: ${e.message ?: "Fehler"}"
                    }
                }
                when (val result = parsePluginSettingsSave(answer)) {
                    is PluginSettingsSave.Saved -> {
                        // Antwort uebernehmen: sie enthaelt den vollstaendigen Satz.
                        pluginSettingsValues = schema.fields.associate { field ->
                            field.key to (result.values[field.key]
                                ?: pluginSettingsValues[field.key]
                                ?: field.defaultValue)
                        }
                        pluginSettingsError = null
                        pluginSettingsNotice = context.getString(R.string.plugins_settings_saved)
                    }

                    is PluginSettingsSave.Rejected -> {
                        pluginSettingsNotice = null
                        pluginSettingsError = when {
                            // Kein HTTP-Fehler, sondern gar keine Verbindung.
                            answer.startsWith("Nicht erreichbar") -> answer
                            result.detail.isNotBlank() -> result.detail
                            result.code != null -> context.getString(
                                R.string.plugins_settings_rejected,
                                result.code,
                            )

                            else -> context.getString(R.string.plugins_settings_rejected_plain)
                        }
                    }
                }
            } finally {
                pluginBusyKey = null
                busy = false
            }
        }
    }


    /** Schreibende Spiele-Aktion (z. B. `POST /games/scan`), danach neu laden. */
    fun gameAction(path: String, method: String, body: String?, success: String) {
        if (busy) return
        val scanning = path == "/games/scan"
        scope.launch {
            busy = true
            if (scanning) gamesScanning = true
            try {
                val result = withContext(Dispatchers.IO) {
                    try {
                        httpCall(active.base, path, active.authHeader(), method, body)
                    } catch (e: Exception) {
                        Log.e(TAG, "Spiele-Aktion fehlgeschlagen: $path", e)
                        "Nicht erreichbar: ${e.message ?: "Fehler"}"
                    }
                }
                message = if (result.startsWith("HTTP ") || result.startsWith("Nicht")) {
                    result
                } else {
                    success
                }
                gamesRefresh++
            } finally {
                if (scanning) gamesScanning = false
                busy = false
            }
        }
    }
    

    /**
     * Aenderung an der Spiel-Konfiguration speichern. Der Vertrag ist immer der
     * komplette Zustand (GET -> Feld aendern -> POST); der neue Zustand wird
     * sofort angezeigt, die Antwort des Agenten korrigiert ihn danach.
     */
    fun saveGameConfig(next: GameConfig, success: String) {
        if (busy) return
        gameConfig = next
        gameAction("/game-config", "POST", gameConfigJson(next), success)
    }

    /**
     * "RAM bereinigen" mit ehrlicher Rueckmeldung: Der Agent liefert vorher/
     * nachher; die Meldung nennt den tatsaechlich freigegebenen Speicher.
     */
    fun cleanMemoryNow() {
        if (busy) return
        scope.launch {
            busy = true
            try {
                val result = withContext(Dispatchers.IO) {
                    try {
                        httpCall(active.base, "/clean-memory", active.authHeader(), "POST")
                    } catch (e: Exception) {
                        Log.e(TAG, "RAM-Bereinigung fehlgeschlagen", e)
                        "Nicht erreichbar: ${e.message ?: "Fehler"}"
                    }
                }
                val failed = result.startsWith("HTTP ") || result.startsWith("Nicht")
                message = if (failed) {
                    result
                } else {
                    val cleaned = parseMemoryCleanResult(result)
                    if (cleaned != null) {
                        context.getString(
                            R.string.memory_cleaned_result,
                            formatMemoryMb(cleaned.freedMb),
                            formatMemoryMb(cleaned.beforeUsedMb),
                            formatMemoryMb(cleaned.afterUsedMb),
                        )
                    } else {
                        context.getString(R.string.memory_cleaned)
                    }
                }
                gamesRefresh++
            } finally {
                busy = false
            }
        }
    }

    /**
     * Steam-Status: zuerst `GET /steam`, sonst die reine Download-Liste von
     * `GET /downloads`. Fehlt beides (alter Agent, 404), bleibt [steam] null -
     * Kachel und Seite zeigen dann "nicht verfuegbar".
     */
    suspend fun loadSteam() {
        steamLoading = true
        val result = withContext(Dispatchers.IO) {
            try {
                val primary = parseSteam(httpCall(active.base, "/steam", active.authHeader()))
                if (primary != null) {
                    primary
                } else {
                    val raw = httpCall(active.base, "/downloads", active.authHeader())
                    if (raw.startsWith("HTTP ")) {
                        null
                    } else {
                        val list = parseDownloads(raw)
                        SteamStatus(
                            detected = true,
                            millennium = false,
                            running = list.isNotEmpty(),
                            downloading = list.isNotEmpty(),
                            appName = list.firstOrNull()?.name.orEmpty(),
                            downloads = list,
                        )
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Steam-Status nicht verfuegbar", e)
                null
            }
        }
        steam = result
        steamLoading = false
    }

    /** Routinen des Agenten (`GET /routines`). */
    suspend fun loadRoutines() {
        routinesLoading = true
        try {
            showCachedAgentData()
            val profileId = active.id
            val cache = pluginCacheOf(context)
            val body = withContext(Dispatchers.IO) {
                try {
                    httpCall(active.base, "/routines", active.authHeader()).also {
                        if (!it.startsWith("HTTP ")) cache.write(profileId, CACHE_ROUTINES, it)
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Routinen nicht erreichbar", e)
                    null
                }
            }
            if (body == null) {
                routinesOffline = true
                return
            }
            routinesOffline = false
            // HTTP-Fehler (z. B. 401) lassen den bisherigen Stand stehen statt ihn zu leeren.
            if (!body.startsWith("HTTP ")) {
                routines = parseRoutines(body)
                routinesFresh = true
                routinesCachedAt = System.currentTimeMillis()
            }
        } finally {
            routinesLoading = false
        }
    }

    /**
     * Vorlagen des Agenten (`GET /routine-templates`, Phase E). Ein alter
     * Agent antwortet mit 404 - dann bleibt die Liste leer und die Seite zeigt
     * den Abschnitt "Vorlagen" nicht.
     */
    suspend fun loadRoutineTemplates() {
        val profileId = active.id
        val cache = pluginCacheOf(context)
        val body = withContext(Dispatchers.IO) {
            try {
                httpCall(active.base, "/routine-templates", active.authHeader()).also {
                    if (!it.startsWith("HTTP ")) cache.write(profileId, CACHE_ROUTINE_TEMPLATES, it)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Routinen-Vorlagen nicht erreichbar", e)
                null
            }
        }
        if (body != null && !body.startsWith("HTTP ")) {
            routineTemplates = parseRoutineTemplates(body)
            templatesFresh = true
        }
    }

    /**
     * Systemwerte des Agenten (`GET /sensors`). Fehlt die Route (404, alter
     * Agent), liefert [parseSensors] einen leeren Status - Kachel und Seite
     * zeigen dann "Nicht verfügbar" statt Fantasiewerten.
     */
    suspend fun loadSensors() {
        val result = withContext(Dispatchers.IO) {
            try {
                parseSensors(httpCall(active.base, "/sensors", active.authHeader()))
            } catch (e: Exception) {
                Log.e(TAG, "Systemwerte nicht erreichbar", e)
                SensorsStatus()
            }
        }
        sensors = result
        sensorsRefreshing = false
    }

    /** Warnungen des Agenten (`GET /warnings`). */
    suspend fun loadWarnings() {
        val result = withContext(Dispatchers.IO) {
            try {
                val body = httpCall(active.base, "/warnings", active.authHeader())
                warningsLoadError(body) to parseWarnings(body)
            } catch (e: Exception) {
                Log.e(TAG, "Warnungen nicht erreichbar", e)
                (e.message ?: "Verbindung fehlgeschlagen") to null
            }
        }
        warningsError = result.first
        if (result.first == null) warnings = result.second
        warningsRefreshing = false
    }

    /** Ereignisse des Agenten (`GET /events`, neueste zuerst). */
    suspend fun loadEvents() {
        val list = withContext(Dispatchers.IO) {
            try {
                parseEvents(httpCall(active.base, "/events", active.authHeader()))
            } catch (e: Exception) {
                Log.e(TAG, "Ereignisse nicht erreichbar", e)
                emptyList()
            }
        }
        events = list
    }

    /** Log-Text des Agenten laden (`GET /log`, blockierend -> immer im IO-Kontext). */
    suspend fun fetchLogText(): String = withContext(Dispatchers.IO) {
        try {
            // Aufbewahrung aus den Einstellungen (200/500/1000 Zeilen, Default 200).
            httpCall(active.base, "/log?lines=${settings.historyLines}", active.authHeader())
        } catch (e: Exception) {
            "Nicht erreichbar: ${e.message ?: "Fehler"}"
        }
    }

    /** Routinen-Aktion (Jetzt/An-Aus/Loeschen) inklusive Neuladen der Liste. */
    fun routineAction(path: String, method: String, success: String, body: String? = null) {
        if (busy) return
        if (routinesOffline) {
            message = context.getString(R.string.cache_action_offline)
            return
        }
        scope.launch {
            busy = true
            try {
                val result = withContext(Dispatchers.IO) {
                    try {
                        httpCall(active.base, path, active.authHeader(), method, body)
                    } catch (e: Exception) {
                        Log.e(TAG, "Routine-Aktion fehlgeschlagen: $path", e)
                        "Nicht erreichbar: ${e.message ?: "Fehler"}"
                    }
                }
                message = if (result.startsWith("HTTP ") || result.startsWith("Nicht")) {
                    result
                } else {
                    success
                }
                loadRoutines()
                refresh++
            } finally {
                busy = false
            }
        }
    }

    /**
     * Routine aus dem Formular speichern (`POST /routines`). Geprueft wird
     * schon im Dialog; hier wird nur noch umgewandelt und geschickt. Eine neue
     * Routine bekommt eine freie Kennung, damit nichts ueberschrieben wird.
     */
    fun saveRoutine(draft: RoutineDraft) {
        val routine = routineFromDraft(draft)
        val target = if (draft.id.isBlank()) {
            routine.copy(id = uniqueRoutineId(routine.id, routines.map { it.id }))
        } else {
            routine
        }
        routineAction(
            path = "/routines",
            method = "POST",
            success = if (draft.id.isBlank()) "Routine angelegt" else "Routine gespeichert",
            body = routineJson(target),
        )
    }

    /** Vorlage aus `GET /routine-templates` als eigene Routine anlegen. */
    fun createRoutineFromTemplate(template: RoutineTemplate) {
        val routine = routineFromTemplate(template)
        routineAction(
            path = "/routines",
            method = "POST",
            success = "${template.name} angelegt",
            body = routineJson(
                routine.copy(id = uniqueRoutineId(routine.id, routines.map { it.id }))
            ),
        )
    }

    /** Warnregeln speichern (kompletter Regelsatz, `POST /warnings`). */
    fun saveWarningsRules(rules: List<WarningRule>) {
        val body = JSONObject().put("rules", JSONArray(rules.map { rule ->
            JSONObject()
                .put("id", rule.id)
                .put("label", rule.label)
                .put("metric", rule.metric)
                .put("op", rule.op)
                .put("threshold", rule.threshold)
                .put("duration_s", rule.durationS)
                .put("enabled", rule.enabled)
        })).toString()
        if (busy) return
        scope.launch {
            busy = true
            try {
                val result = withContext(Dispatchers.IO) {
                    try {
                        httpCall(active.base, "/warnings", active.authHeader(), "POST", body)
                    } catch (e: Exception) {
                        Log.e(TAG, "Warnregeln speichern fehlgeschlagen", e)
                        "Nicht erreichbar: ${e.message ?: "Fehler"}"
                    }
                }
                val failed = result.startsWith("HTTP ") || result.startsWith("Nicht")
                message = if (failed) result else "Warnregeln gespeichert"
                if (!failed) {
                    loadWarnings()
                }
                refresh++
            } finally {
                busy = false
            }
        }
    }

    /**
     * `GET /auto-logon`: Registry-Status ohne Kennwort. null = Agent kennt die
     * Route nicht oder ist nicht erreichbar.
     */
    fun loadAutoLogon() {
        scope.launch {
            autoLogonLoading = true
            try {
                val raw = withContext(Dispatchers.IO) {
                    try {
                        httpCall(active.base, "/auto-logon", active.authHeader())
                    } catch (e: Exception) {
                        Log.e(TAG, "Auto-Login-Status fehlgeschlagen", e)
                        null
                    }
                }
                if (raw != null) autoLogonStatus = parseAutoLogon(raw)
            } finally {
                autoLogonLoading = false
            }
        }
    }

    /**
     * ARM: One-Shot-Auto-Login fuer den naechsten Start setzen. Geht nur am
     * laufenden PC, weil der Agent die `.reg` sofort importieren muss; nach
     * einem kalten WoL-Start ist er erst nach der Windows-Anmeldung erreichbar.
     */
    fun armAutoLogon() {
        if (busy) return
        val user = autoLogonUser.trim()
        val password = autoLogonPass
        if (user.isBlank() || password.isBlank()) {
            message = context.getString(R.string.autologon_need_user)
            return
        }
        if (!autoLogonAllow) {
            message = context.getString(R.string.autologon_need_allow)
            return
        }
        if (state.status != PcStatus.ONLINE) {
            message = context.getString(R.string.autologon_need_pc)
            return
        }
        scope.launch {
            busy = true
            try {
                val body = autoLogonBody(true, user, password)
                val raw = withContext(Dispatchers.IO) {
                    try {
                        httpCall(
                            active.base, "/auto-logon", active.authHeader(), "POST", body,
                            mapOf(AUTOLOGON_ALLOW_HEADER to "1"),
                        )
                    } catch (e: Exception) {
                        Log.e(TAG, "Auto-Login vormerken fehlgeschlagen", e)
                        "Nicht erreichbar: ${e.message ?: "Fehler"}"
                    }
                }
                if (raw.startsWith("HTTP ") || raw.startsWith("Nicht")) {
                    message = raw
                } else {
                    val parsed = parseAutoLogon(raw)
                    autoLogonStatus = parsed
                    // Benutzer und Freigabe gehoeren ins Profil, das Kennwort
                    // nur auf Wunsch (verschluesselt) auf das Geraet.
                    onProfilesChange(
                        profiles.map {
                            if (it.id == active.id) {
                                it.copy(autoLogonUser = user, autoLogonAllowInsecure = true)
                            } else {
                                it
                            }
                        },
                        active.id,
                    )
                    if (autoLogonRemember) {
                        AutoLogonStore.remember(context, active.id, password)
                    } else {
                        AutoLogonStore.forget(context, active.id)
                    }
                    autoLogonPass = ""
                    message = context.getString(
                        if (parsed?.enabled == true) {
                            R.string.autologon_ok_armed
                        } else {
                            R.string.autologon_not_confirmed
                        },
                    )
                }
            } finally {
                busy = false
            }
        }
    }

    /**
     * DISARM: Auto-Login aus und das Klartext-Kennwort aus der Registry
     * loeschen. Der AutoLogonStore wird dabei ebenfalls geleert.
     */
    fun disarmAutoLogon() {
        if (busy) return
        scope.launch {
            busy = true
            try {
                val raw = withContext(Dispatchers.IO) {
                    try {
                        httpCall(
                            active.base, "/auto-logon", active.authHeader(), "POST",
                            autoLogonBody(false, "", ""),
                            mapOf(AUTOLOGON_ALLOW_HEADER to "1"),
                        )
                    } catch (e: Exception) {
                        Log.e(TAG, "Auto-Login aufheben fehlgeschlagen", e)
                        "Nicht erreichbar: ${e.message ?: "Fehler"}"
                    }
                }
                if (raw.startsWith("HTTP ") || raw.startsWith("Nicht")) {
                    message = raw
                } else {
                    autoLogonStatus = parseAutoLogon(raw)
                    AutoLogonStore.forget(context, active.id)
                    autoLogonPass = ""
                    message = context.getString(R.string.autologon_ok_disarmed)
                }
            } finally {
                busy = false
            }
        }
    }

    // Nachladen abhaengig von der sichtbaren Seite. Die Startseite braucht die
    // Kurzstatus, die Aktionsseiten ihre vollen Listen.
    LaunchedEffect(active, route, pluginRefresh, refresh, gamesRefresh) {
        // `val current` statt `route`: der Zustand ist delegiert, ein Smart-Cast
        // auf `route` ist in Kotlin deshalb nicht erlaubt.
        when (val current = route) {
            Route.Home, Route.More -> {
                loadPlugins()
                loadRoutines()
                loadSteam()
                loadSensors()
                loadWarnings()
                loadAutoLogon()
            }

            Route.Plugins -> {
                loadPlugins()
                loadSteam()
                loadGames()
            }

            // Marktplatz zeigt PC-Plugins; "Aktualisieren" dort laedt sie neu.
            Route.Market -> loadPlugins()

            is Route.PluginDetail -> {
                // Neue Detailseite: alte Ausgabe/Einstellungen des vorigen Plugins
                // duerfen nicht als dessen Stand durchscheinen.
                if (pluginDetailId != current.id) {
                    pluginDetailId = current.id
                    pluginOutput = ""
                    pluginSettings = null
                    pluginSettingsValues = emptyMap()
                    pluginSettingsNotice = null
                    pluginSettingsError = null
                    pluginEvents = emptyList()
                    pluginData = null
                    pluginUpdateAvailable = false
                    pluginInstalledVersion = ""
                    pluginCatalogVersion = ""
                }
                pluginDetailLoading = true
                try {
                    loadPlugins()
                    loadPluginOutput(current.id)
                    loadPluginSettings(current.id)
                    loadPluginEvents(current.id)
                    loadPluginData(current.id)
                    loadPluginUpdateAvailable(current.id)
                } finally {
                    pluginDetailLoading = false
                }
            }

            Route.GameOptimization -> {
                loadGames()
                loadPlugins()
            }
            Route.Steam -> loadSteam()
            Route.Warnings -> loadWarnings()
            Route.Routines -> {
                loadRoutines()
                loadRoutineTemplates()
                // Plugins fuellen die Bedingung "Plugin muss laufen".
                loadPlugins()
            }
            Route.History -> {
                historyLoading = true
                try {
                    loadEvents()
                    logText = fetchLogText().trim().ifBlank { "Noch keine Einträge." }
                } finally {
                    historyLoading = false
                }
            }

            // Status einmal lesen; kein Takt, weil jeder Aufruf `reg query`
            // als Prozess startet (das ist nichts fuer den Hintergrund).
            Route.WakeLogin -> loadAutoLogon()

            else -> Unit
        }
    }

    // Systemwerte-Seite: nur solange die Seite offen ist, alle 2 Sekunden
    // nachfragen (Pflichtregel D1 - keine Dauerabfrage im Hintergrund). Das
    // Verlassen der Seite beendet den Effekt, STARTED pausiert ihn zusaetzlich.
    LaunchedEffect(active, route, sensorsRefresh) {
        if (route != Route.Sensors) return@LaunchedEffect
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                loadSensors()
                delay(2000L)
            }
        }
    }

    // Kacheln der Startseite regelmaessig auffrischen (Plugins, Steam, Routinen,
    // Systemwerte), aber nur solange die Seite sichtbar ist - kein Funkverkehr
    // im Hintergrund.
    LaunchedEffect(active, route, refresh, pluginRefresh) {
        if (route != Route.Home && route != Route.More) return@LaunchedEffect
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                delay(15_000)
                loadPlugins()
                loadRoutines()
                loadSteam()
                loadSensors()
            }
        }
    }

    // Warnungen-Seite: alle 30 s nachfragen, nur solange die Seite offen ist.
    LaunchedEffect(active, route, warningsRefresh) {
        if (route != Route.Warnings) return@LaunchedEffect
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                loadWarnings()
                delay(30_000L)
            }
        }
    }

    // Wake & Login: Werte gehoeren zum Profil. Beim Profilwechsel Benutzer und
    // Freigabe uebernehmen; ein gemerktes Kennwort wird entschluesselt (das
    // passiert auf Dispatchers.IO), sonst startet die Seite mit leerem Feld.
    LaunchedEffect(active.id) {
        autoLogonUser = active.autoLogonUser
        autoLogonAllow = active.autoLogonAllowInsecure
        autoLogonRemember = AutoLogonStore.remembered(context, active.id)
        autoLogonPass = withContext(Dispatchers.IO) {
            AutoLogonStore.password(context, active.id)
        }.orEmpty()
        autoLogonStatus = null
    }

    LaunchedEffect(startWithShutdownConfirm) {
        if (startWithShutdownConfirm) {
            route = Route.Control
            showShutdownConfirm = true
            onConfirmConsumed()
        }
    }

    fun runAction(path: String, success: String) {
        if (busy) return
        scope.launch {
            busy = true
            try {
                message = "Sende ..."
                val result = withContext(Dispatchers.IO) {
                    try {
                        httpCall(active.base, path, active.authHeader(), "POST")
                    } catch (e: Exception) {
                        Log.e(TAG, "Aktion fehlgeschlagen: $path", e)
                        "Nicht erreichbar: ${e.message ?: "Fehler"}"
                    }
                }
                val shown = if (result.startsWith("HTTP ") || result.startsWith("Nicht")) result else success
                message = shown
                refresh++
            } finally {
                busy = false
            }
        }
    }

    /**
     * Aktion an den Mini-Agenten (nur Service starten/schliessen). Die Web-UI
     * wird hier nie umgeschaltet - sie hat ihren eigenen Schalter.
     */
    fun miniAction(path: String, success: String, afterStart: Boolean = false) {
        val miniBaseUrl = miniBase(active)
        if (miniBaseUrl == null) {
            message = context.getString(R.string.service_hint_mini_missing)
            return
        }
        if (busy) return
        scope.launch {
            busy = true
            try {
                if (afterStart) wakePendingUntil = System.currentTimeMillis() + 25_000
                val result = withContext(Dispatchers.IO) {
                    try {
                        httpCall(
                            miniBaseUrl,
                            path,
                            active.authHeader(),
                            method = "POST",
                            extraHeaders = mapOf("X-PC-Steuerung" to "1"),
                            connectTimeoutMs = 2500,
                            readTimeoutMs = 4000,
                        )
                    } catch (e: Exception) {
                        Log.e(TAG, "Mini-Agent-Aktion fehlgeschlagen: $path", e)
                        "Nicht erreichbar: ${e.message ?: "Fehler"}"
                    }
                }
                message = miniErrorMessage(result) ?: success
                refresh++
            } finally {
                busy = false
            }
        }
    }

    fun startServiceViaMini() {
        serviceStoppedByUser = false
        serviceAutoStartTried = true
        miniAction(
            "/mini/start-main",
            context.getString(R.string.service_started),
            afterStart = true,
        )
    }

    fun stopServiceViaMini() {
        serviceStoppedByUser = true
        miniAction("/mini/stop-main", context.getString(R.string.service_stopped))
    }

    /** Web-UI-Schalter (getrennt vom Service): nur `/webui?enabled=0|1`. */
    fun toggleWebUi(enabled: Boolean) {
        val label = context.getString(
            if (enabled) R.string.webui_enabled_msg else R.string.webui_disabled_msg
        )
        state = state.copy(webUiEnabled = enabled)
        runAction("/webui?enabled=${if (enabled) 1 else 0}", label)
    }

    fun doWake() {
        if (busy) return
        if (active.mac.isBlank()) {
            message = "MAC-Adresse fehlt - bitte in den Einstellungen eintragen"
            return
        }
        scope.launch {
            busy = true
            try {
                message = "Sende Wake ..."
                val ok = withContext(Dispatchers.IO) {
                    sendMagicPacket(context, active.mac, active.broadcast)
                }
                Log.d(TAG, "WoL an ${active.mac} via ${active.broadcast} -> $ok")
                message = if (ok) "Wake gesendet (direkt)" else "Wake fehlgeschlagen"
                if (ok) {
                    // 60 s lang alle 2 s pruefen, ob der PC hochkommt.
                    wakePendingUntil = System.currentTimeMillis() + 60_000
                }
            } finally {
                busy = false
            }
        }
    }

    /**
     * Log des Agenten laden. Mit [showDialog] = true erscheint wie bisher der
     * Dialog (Steuerungs-Seite), sonst nur der Text auf der Verlauf-Seite.
     */
    fun loadLog(showDialog: Boolean = true) {
        if (busy) return
        scope.launch {
            busy = true
            try {
                logText = fetchLogText().trim().ifBlank { "Noch keine Einträge." }
                if (showDialog) showLog = true
            } finally {
                busy = false
            }
        }
    }

    /** Zwischenablage: Log kopieren (wie im Verlauf-Dialog). */
    fun copyLog() {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText("PC-Agent-Verlauf", logText))
        message = context.getString(R.string.history_copied)
    }

    fun testConnection() {
        if (busy) return
        scope.launch {
            busy = true
            try {
                val result = withContext(Dispatchers.IO) {
                    try {
                        val body = httpCall(active.base, "/status", active.authHeader())
                        if (body.startsWith("HTTP ")) body else "Verbindung OK"
                    } catch (e: Exception) {
                        "Nicht erreichbar: ${e.message ?: "Fehler"}"
                    }
                }
                message = result
            } finally {
                busy = false
            }
        }
    }

    fun switchProfile(id: String) {
        if (id == active.id) return
        onProfilesChange(profiles, id)
    }

    fun addProfile() {
        val p = Profile(id = ProfileStore.newId(), name = "Neuer PC")
        onProfilesChange(profiles + p, p.id)
    }

    fun deleteProfile(id: String) {
        val newList = profiles.filter { it.id != id }
        if (newList.isEmpty()) return
        val newActive = if (active.id == id) newList.first().id else active.id
        onProfilesChange(newList, newActive)
    }

    fun saveProfile(updated: Profile) {
        val newList = profiles.map { if (it.id == updated.id) updated else it }
        onProfilesChange(newList, updated.id)
    }

    fun openWebInterface() {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(active.base)))
        } catch (e: Exception) {
            Log.e(TAG, "Browser konnte nicht geoeffnet werden", e)
            message = "Kein Browser gefunden"
        }
    }

    // Zurueck-Taste: von jeder Aktionsseite zur Kachel-Startseite statt die App
    // zu schliessen (typisches Android-Verhalten). Detailseiten fuehren zu ihrer
    // Uebersicht zurueck (siehe backTarget).
    BackHandler(enabled = route != Route.Home) { route = backTarget(route) }

    // Sekundentakt fuer Countdown und "zuletzt geprueft"-Anzeige. Nur im
    // Vordergrund aktiv, damit im Hintergrund keine Recomposition laeuft.
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                delay(1000)
                nowTick = System.currentTimeMillis()
            }
        }
    }

    // Countdown lokal weiterzaehlen; die Server-Antwort synchronisiert ihn
    // alle paar Sekunden. Bei 0 einmal frisch nachfragen.
    LaunchedEffect(state.pending, state.status) {
        pendingLeft = state.pending
        while (pendingLeft > 0) {
            delay(1000)
            pendingLeft -= 1
        }
        if (state.pending > 0) refresh++
    }

    val lastUpdatedText = when {
        lastUpdatedAt == 0L -> "gerade eben"
        else -> {
            val age = ((nowTick - lastUpdatedAt) / 1000).coerceAtLeast(0)
            if (age < 2) "gerade eben" else "vor $age s"
        }
    }
    val wakePending = wakePendingUntil > nowTick

    LaunchedEffect(startWithWake) {
        if (startWithWake) {
            route = Route.Control
            doWake()
            onWakeConsumed()
        }
    }

    // Vordergrund-Session: beim Verlassen der App (STOPPED) endet der Kontakt
    // zum Mini-Agenten. Ein bewusstes "Service schliessen" und der Auto-Start-
    // Versuch gelten nur fuer die sichtbare App - neu oeffnen = neue Chance.
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            try {
                awaitCancellation()
            } finally {
                serviceStoppedByUser = false
                serviceAutoStartTried = false
                mini = null
            }
        }
    }

    LaunchedEffect(active, refresh, settings.refreshSeconds, settings.miniAutoStart) {
        // Status und Mini-Agent nur abfragen, solange die App sichtbar (STARTED)
        // ist: Im Hintergrund pausiert die Schleife, bei Rueckkehr startet sie
        // frisch - die Anzeige ist sofort aktuell und Akku/Datenvolumen werden
        // gespart. Zum Mini-Agenten gibt es keine Dauerverbindung.
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                val miniBaseUrl = miniBase(active)
                val snapshot = withContext(Dispatchers.IO) {
                    val next = try {
                        parseStatus(httpCall(active.base, "/status", active.authHeader()))
                    } catch (e: Exception) {
                        Log.e(TAG, "Status-Abfrage fehlgeschlagen", e)
                        AgentState("Nicht erreichbar: ${e.message ?: "Fehler"}", PcStatus.OFFLINE, "?", 0)
                    }
                    val ping = if (miniBaseUrl == null) null else try {
                        parseMiniPing(
                            httpCall(
                                miniBaseUrl,
                                "/mini/ping",
                                active.authHeader(),
                                connectTimeoutMs = 1500,
                                readTimeoutMs = 1500,
                            )
                        )
                    } catch (e: Exception) {
                        Log.d(TAG, "Mini-Agent nicht erreichbar", e)
                        null
                    }
                    next to ping
                }
                val next = snapshot.first
                val ping = snapshot.second
                state = next
                mini = ping
                lastUpdatedAt = System.currentTimeMillis()
                refreshing = false
                if (next.status == PcStatus.ONLINE) wakePendingUntil = 0L

                // Auto-Start: App ist offen, Service aus, Mini-Agent bereit ->
                // einmal pro Vordergrund-Session den Service anfordern (ohne
                // webui-Parameter; die Web-UI bleibt, wie sie ist).
                if (ping != null && !ping.mainRunning && next.status != PcStatus.ONLINE &&
                    settings.miniAutoStart && !serviceStoppedByUser && !serviceAutoStartTried &&
                    miniBaseUrl != null
                ) {
                    serviceAutoStartTried = true
                    val body = withContext(Dispatchers.IO) {
                        try {
                            httpCall(
                                miniBaseUrl,
                                "/mini/start-main",
                                active.authHeader(),
                                method = "POST",
                                extraHeaders = mapOf("X-PC-Steuerung" to "1"),
                                connectTimeoutMs = 2500,
                                readTimeoutMs = 4000,
                            )
                        } catch (e: Exception) {
                            Log.e(TAG, "Service-Start ueber Mini-Agent fehlgeschlagen", e)
                            "Nicht erreichbar: ${e.message ?: "Fehler"}"
                        }
                    }
                    if (parseMiniOk(body)) {
                        wakePendingUntil = System.currentTimeMillis() + 25_000
                    } else {
                        message = miniErrorMessage(body) ?: "Service konnte nicht gestartet werden"
                    }
                }

                // Bind-Adresse: nur melden, wenn der Agent erreichbar ist und sich
                // die Adresse gegenueber dem letzten Stand geaendert hat. Bei einem
                // Wechsel auf 127.0.0.1 ist der Agent fuer Android nicht mehr
                // erreichbar -> dann kommt bewusst kein Hinweis.
                val bind = next.bindAddress
                if (next.status == PcStatus.ONLINE && bind != null) {
                    val previous = lastBind
                    if (previous != null && previous != bind) {
                        bindNotice = bind
                    }
                    lastBind = bind
                }
                // Nach dem Wecken/Service-Start schneller nachsehen.
                val fastPoll = wakePendingUntil > System.currentTimeMillis()
                delay(if (fastPoll) 2000L else settings.refreshSeconds * 1000L)
            }
        }
    }

    val polygonUi = LocalPolygonUi.current
    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                val destinations = listOf(
                    Triple(Route.Home, Icons.Default.Home, R.string.nav_home),
                    Triple(Route.Control, ExpressiveIcons.Power, R.string.nav_control),
                    Triple(Route.Sensors, ExpressiveIcons.Activity, R.string.nav_system),
                    Triple(Route.More, ExpressiveIcons.Grid, R.string.nav_more),
                )
                destinations.forEach { (destination, icon, label) ->
                    val selected = route == destination || (destination == Route.More &&
                        route !in listOf(Route.Home, Route.Control, Route.Sensors))
                    NavigationBarItem(
                        selected = selected,
                        onClick = { route = destination },
                        icon = { Icon(icon, contentDescription = null) },
                        label = { Text(stringResource(label)) },
                    )
                }
            }
        },
        // Polygon: das Hintergrundmuster scheint durch; sonst opake Flaeche wie bisher.
        containerColor = if (polygonUi) Color.Transparent else MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground,
        contentWindowInsets = WindowInsets.safeDrawing,
    ) { padding ->
        // Die Aktionsseiten bringen ihr eigenes Scaffold mit; die Insets sind hier
        // bereits verbraucht, damit Status-/Navigationsleiste nicht doppelt polstern.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .consumeWindowInsets(padding)
        ) {
            AnimatedContent(
                targetState = route,
                modifier = Modifier.fillMaxSize(),
                transitionSpec = {
                    (fadeIn(tween(220, easing = FastOutSlowInEasing)) +
                        slideInVertically(tween(220, easing = FastOutSlowInEasing)) { it / 40 }) togetherWith
                        fadeOut(tween(150))
                },
                label = "routeContent"
            ) { screen ->
                when (screen) {
                    Route.Home, Route.More -> HomeScreen(
                        more = screen == Route.More,
                        expressive = settings.paletteMode == PaletteMode.MATERIAL_YOU,
                        onWake = ::doWake,
                        onHibernate = { showHibernateConfirm = true },
                        active = active,
                        state = state,
                        busy = busy,
                        pendingLeft = pendingLeft,
                        lastUpdated = lastUpdatedText,
                        refreshSeconds = settings.refreshSeconds,
                        refreshing = refreshing,
                        plugins = plugins,
                        installedModules = installedModules,
                        moduleCount = catalogModules.size,
                        routines = routines,
                        events = events,
                        warnings = warnings,
                        autoLogon = autoLogonStatus,
                        steam = steam,
                        steamLoading = steamLoading,
                        sensors = sensors,
                        games = games,
                        mini = mini,
                        tileColumns = settings.tileColumns,
                        onRefresh = {
                            refreshing = true
                            refresh++
                        },
                        onShutdown = { showShutdownConfirm = true },
                        onAbort = { runAction("/abort", context.getString(R.string.abort_triggered)) },
                        onOpen = { route = it },
                    )

                    Route.Sensors -> ActionPage(
                        title = stringResource(R.string.page_sensors_title),
                        subtitle = stringResource(R.string.page_sensors_subtitle),
                        onBack = { route = backTarget(screen) },
                    ) {
                        SensorsPage(
                            status = sensors,
                            refreshing = sensorsRefreshing,
                            onRefresh = {
                                sensorsRefreshing = true
                                sensorsRefresh++
                            },
                        )
                    }

                    // Chat: nur lesende Live-Ansicht der DSH-Unterhaltung. Die
                    // Abfrage laeuft in ChatScreen, solange die Seite sichtbar ist.
                    Route.Chat -> ActionPage(
                        title = stringResource(R.string.chat_title),
                        subtitle = stringResource(R.string.chat_subtitle),
                        onBack = { route = backTarget(screen) },
                    ) {
                        ChatScreen(
                            baseUrl = active.base,
                            authHeader = { active.authHeader() },
                        )
                    }

                    Route.Control -> ActionPage(
                        title = stringResource(R.string.page_control_title),
                        subtitle = active.name,
                        onBack = { route = backTarget(screen) },
                    ) {
                        ControlTab(
                            profiles = profiles,
                            active = active,
                            state = state,
                            busy = busy,
                            installed = installedModules,
                            pendingLeft = pendingLeft,
                            wakePending = wakePending,
                            lastUpdated = lastUpdatedText,
                            refreshSeconds = settings.refreshSeconds,
                            refreshing = refreshing,
                            mini = mini,
                            onRefresh = {
                                refreshing = true
                                refresh++
                            },
                            onSwitchProfile = ::switchProfile,
                            onShutdown = { showShutdownConfirm = true },
                            onStartTimer = { seconds ->
                                runAction("/shutdown?delay=$seconds", context.getString(R.string.timer_started, fmtDuration(seconds)))
                            },
                            onWake = ::doWake,
                            onHibernate = { showHibernateConfirm = true },
                            onAbort = { runAction("/abort", context.getString(R.string.abort_triggered)) },
                            onShowLog = ::loadLog,
                            onOpenMarket = { route = Route.Market },
                            onOpenSettings = { route = Route.Settings },
                            onStartService = ::startServiceViaMini,
                            onStopService = { showServiceStopConfirm = true },
                            onToggleWebUi = ::toggleWebUi,
                            onOpenWebUi = ::openWebInterface,
                        )
                    }

                    Route.Steam -> ActionPage(
                        title = stringResource(R.string.page_steam_title),
                        subtitle = stringResource(R.string.page_steam_subtitle),
                        onBack = { route = backTarget(Route.Steam) },
                    ) {
                        SteamPage(
                            steam = steam,
                            loading = steamLoading,
                            busy = busy,
                            onRefresh = { refresh++ },
                        )
                    }

                    Route.Plugins -> ActionPage(
                        title = stringResource(R.string.page_plugins_title),
                        subtitle = stringResource(R.string.page_plugins_subtitle),
                        onBack = { route = backTarget(Route.Plugins) },
                    ) {
                    PluginsPage(
                        plugins = plugins,
                        pluginCatalog = pluginCatalog,
                        busy = busy,
                        loading = pluginsLoading,
                        busyKey = pluginBusyKey,
                        offline = pluginsOffline,
                        cachedAt = pluginsCachedAt,
                        onRefresh = { pluginRefresh++ },
                        onOpenPlugin = { plugin -> route = Route.PluginDetail(plugin.id) },
                        onInstall = ::installPlugin,
                        onUpdate = ::updatePlugin,
                    )
                    }

                    is Route.PluginDetail -> {
                        val plugin = plugins.firstOrNull { it.id == screen.id }
                        ActionPage(
                            title = plugin?.name ?: stringResource(R.string.page_plugins_title),
                            subtitle = stringResource(R.string.plugins_detail_subtitle),
                            onBack = { route = backTarget(screen) },
                        ) {
                            val pluginAutoClose = settings.pluginAutoClose[plugin?.id ?: ""]
                                ?: settings.pluginAutoClose["*"] ?: false
                            PluginDetailPage(
                                plugin = plugin,
                                output = pluginOutput,
                                busy = busy,
                                loading = pluginDetailLoading,
                                busyKey = pluginBusyKey,
                                autoClose = pluginAutoClose,
                                onAutoCloseChange = { value ->
                                    val newMap = settings.pluginAutoClose.toMutableMap()
                                    newMap[plugin?.id ?: ""] = value
                                    onSettingsChange(settings.copy(pluginAutoClose = newMap))
                                },
                                settingsSchema = pluginSettings,
                                settingsValues = pluginSettingsValues,
                                settingsNotice = pluginSettingsNotice,
                                settingsError = pluginSettingsError,
                                onSettingChange = { key, value ->
                                    pluginSettingsValues = pluginSettingsValues + (key to value)
                                    pluginSettingsNotice = null
                                    pluginSettingsError = null
                                },
                                onSaveSettings = { savePluginSettings(screen.id) },
                                onStart = { plugin?.let(::startPlugin) },
                                onStop = { plugin?.let(::stopPlugin) },
                                onRemove = { plugin?.let(::removePlugin) },
                                onRefresh = { pluginRefresh++ },
                                events = pluginEvents,
                                data = pluginData,
                                updateAvailable = pluginUpdateAvailable,
                                installedVersion = pluginInstalledVersion,
                                catalogVersion = pluginCatalogVersion,
                            )
                        }
                    }

                    Route.GameOptimization -> ActionPage(
                        title = stringResource(R.string.page_games_title),
                        subtitle = stringResource(R.string.page_games_subtitle),
                        onBack = { route = backTarget(Route.GameOptimization) },
                    ) {
                        GameOptimizationPage(
                            games = games,
                            config = gameConfig,
                            loading = gamesLoading,
                            busy = busy,
                            scanning = gamesScanning,
                            optimizerRunning = plugins.firstOrNull { it.id == "game-optimizer" }?.running == true,
                            optimizerGame = plugins.firstOrNull { it.id == "game-optimizer" }?.game.orEmpty(),
                            onRefresh = { gamesRefresh++ },
                            onScan = { gameAction("/games/scan", "POST", null, context.getString(R.string.games_scanned)) },
                            onCleanMemory = { cleanMemoryNow() },
                            onOptimize = { game -> optimizeGame(game) },
                            onStopOptimize = { stopOptimizer() },
                            onProfileChange = { game, profile ->
                                val config = gameConfig
                                if (config != null) {
                                    saveGameConfig(
                                        withGameProfile(config, game, profile),
                                        context.getString(R.string.games_profile_saved, game.name),
                                    )
                                }
                            },
                            onToggleHidden = { game ->
                                val config = gameConfig
                                if (config != null) {
                                    val hide = !isHiddenGame(game, config.hidden)
                                    saveGameConfig(
                                        config.copy(
                                            hidden = withHidden(config.hidden, game, hide)
                                        ),
                                        if (hide) {
                                            "${game.name} ausgeblendet"
                                        } else {
                                            "${game.name} eingeblendet"
                                        },
                                    )
                                }
                            },
                            onAddManual = { name, exe ->
                                val config = gameConfig
                                if (config != null) {
                                    saveGameConfig(
                                        withCustomGame(
                                            config,
                                            GameEntry(name = name.trim(), exe = exe.trim()),
                                        ),
                                        "${name.trim()} hinzugefügt",
                                    )
                                }
                            },
                            onDeleteManual = { game ->
                                val config = gameConfig
                                if (config != null) {
                                    saveGameConfig(
                                        withoutCustomGame(config, game),
                                        "${game.name} gelöscht",
                                    )
                                }
                            },
                            onKillChange = { name, present ->
                                val config = gameConfig
                                if (config != null) {
                                    saveGameConfig(
                                        config.copy(
                                            killList = withKillEntry(config.killList, name, present)
                                        ),
                                        if (present) "$name aufgenommen" else "$name entfernt",
                                    )
                                }
                            },
                        )
                    }

                    Route.Market -> ActionPage(
                        title = stringResource(R.string.page_market_title),
                        subtitle = stringResource(R.string.page_market_subtitle),
                        onBack = { route = backTarget(screen) },
                    ) {
                        MarketPage(
                            modules = catalogModules,
                            installed = installedModules,
                            versions = moduleVersions,
                            source = catalogSource,
                            busy = busy,
                            modulesLoading = catalogLoading,
                            pluginsLoading = pluginsLoading,
                            busyKey = pluginBusyKey,
                            onRefresh = { catalogRefresh++ },
                            onOpenModule = { module -> route = Route.ModuleDetail(module.id) },
                            onInstall = ::installModule,
                            onUninstall = ::uninstallModule,
                            onUpdate = ::updateModule,
                            plugins = plugins,
                            pluginCatalog = pluginCatalog,
                            pluginsOffline = pluginsOffline,
                            pluginsCachedAt = pluginsCachedAt,
                            routinesCachedAt = routinesCachedAt,
                            onRefreshPlugins = { pluginRefresh++ },
                            onInstallPlugin = ::installPlugin,
                            onUpdatePlugin = ::updatePlugin,
                            onOpenPlugins = { route = Route.Plugins },
                            onOpenRoutines = { route = Route.Routines },
                        )
                    }

                    is Route.ModuleDetail -> {
                        // Katalog kann sich geaendert haben: Modul fehlt dann,
                        // die Seite zeigt einen Hinweis statt zu crashen.
                        val module = catalogModules.firstOrNull { it.id == screen.id }
                        ActionPage(
                            title = module?.name ?: stringResource(R.string.page_market_title),
                            subtitle = stringResource(R.string.module_detail_subtitle),
                            onBack = { route = backTarget(screen) },
                        ) {
                            ModuleDetailPage(
                                module = module,
                                installed = module != null && module.id in installedModules,
                                installedVersion = module?.let {
                                    installedVersionOf(moduleVersions, it.id)
                                },
                                supported = module != null && module.id in SUPPORTED_MODULES,
                                busy = busy,
                                onInstall = { module?.let(::installModule) },
                                onUninstall = { module?.let(::uninstallModule) },
                                onUpdate = { module?.let(::updateModule) },
                            )
                        }
                    }
                    Route.Energy -> ActionPage(
                        title = stringResource(R.string.page_energy_title),
                        subtitle = stringResource(R.string.page_energy_subtitle),
                        onBack = { route = backTarget(screen) },
                    ) {
                        PlanTab(
                            activePlan = state.plan,
                            busy = busy,
                            onSelect = { key, label ->
                                state = state.copy(plan = key)
                                runAction("/power-plan?name=$key", "Energieplan: $label")
                            },
                        )
                    }

                    Route.WakeLogin -> ActionPage(
                        title = stringResource(R.string.page_wake_login_title),
                        subtitle = stringResource(R.string.page_wake_login_subtitle),
                        onBack = { route = backTarget(screen) },
                    ) {
                        WakeLoginPage(
                            status = autoLogonStatus,
                            loading = autoLogonLoading,
                            busy = busy,
                            user = autoLogonUser,
                            onUserChange = { autoLogonUser = it },
                            password = autoLogonPass,
                            onPasswordChange = { autoLogonPass = it },
                            remember = autoLogonRemember,
                            onRememberChange = { checked ->
                                autoLogonRemember = checked
                                // Abwaehlen loescht ein gemerktes Kennwort sofort.
                                if (!checked) AutoLogonStore.forget(context, active.id)
                            },
                            allowInsecure = autoLogonAllow,
                            onAllowInsecureChange = { autoLogonAllow = it },
                            onRefresh = { loadAutoLogon() },
                            onArm = { armAutoLogon() },
                            onDisarm = { disarmAutoLogon() },
                            onWake = { doWake() },
                        )
                    }

                    Route.Warnings -> ActionPage(
                        title = stringResource(R.string.page_warnings_title),
                        subtitle = stringResource(R.string.page_warnings_subtitle),
                        onBack = { route = backTarget(screen) },
                    ) {
                        WarningsPage(
                            status = warnings,
                            error = warningsError,
                            refreshing = warningsRefreshing,
                            busy = busy,
                            onRefresh = { warningsRefreshing = true; warningsRefresh++ },
                            onSaveRules = { newRules ->
                                warnings?.let { status -> saveWarningsRules(status.rules + newRules) }
                            },
                        )
                    }

                    Route.Routines -> ActionPage(
                        title = stringResource(R.string.page_routines_title),
                        subtitle = stringResource(R.string.page_routines_subtitle),
                        onBack = { route = backTarget(screen) },
                    ) {
                        RoutinesPage(
                            routines = routines,
                            templates = routineTemplates,
                            plugins = plugins,
                            loading = routinesLoading,
                            busy = busy,
                            offline = routinesOffline,
                            cachedAt = routinesCachedAt,
                            onRefresh = { refresh++ },
                            onRun = { routine ->
                                routineAction(
                                    "/routines/${routine.id}/run",
                                    "POST",
                                    "${routine.name} ausgeführt",
                                )
                            },
                            onToggle = { routine ->
                                routineAction(
                                    "/routines",
                                    "POST",
                                    if (routine.enabled) {
                                        "${routine.name} ausgeschaltet"
                                    } else {
                                        "${routine.name} eingeschaltet"
                                    },
                                    routineJson(withRoutineEnabled(routine, !routine.enabled)),
                                )
                            },
                            onDelete = { routine ->
                                routineAction(
                                    "/routines/${routine.id}",
                                    "DELETE",
                                    "${routine.name} gelöscht",
                                )
                            },
                            onSave = ::saveRoutine,
                            onCreateFromTemplate = ::createRoutineFromTemplate,
                        )
                    }

                    Route.History -> ActionPage(
                        title = stringResource(R.string.page_history_title),
                        subtitle = stringResource(R.string.page_history_subtitle),
                        onBack = { route = backTarget(screen) },
                    ) {
                        HistoryPage(
                            events = events,
                            logText = logText,
                            pcName = active.name,
                            busy = busy,
                            loading = historyLoading,
                            onRefresh = {
                                // Laedt Ereignisse und Log neu (siehe LaunchedEffect oben).
                                refresh++
                            },
                            onCopy = ::copyLog,
                        )
                    }

                    // Einstellungen ohne ActionPage-Rahmen: SettingsOverview bringt
                    // Zurueck-Pfeil und Titel selbst mit (eine Titelquelle, Morphe-Look).
                    // Die Insets liefert der aeussere Scaffold in AppRoot.
                    Route.Settings -> SettingsTab(
                        profiles = profiles,
                        active = active,
                        busy = busy,
                        settings = settings,
                        installedModules = installedModules,
                        onSettingsChange = onSettingsChange,
                        onModulesChange = { ids ->
                            // Import uebernimmt die Modul-IDs direkt in den Speicher.
                            ModuleStore.save(context, ids)
                            installedModules = ids
                        },
                        versionName = versionName,
                        onSwitch = ::switchProfile,
                        onAdd = ::addProfile,
                        onDelete = ::deleteProfile,
                        onSave = ::saveProfile,
                        onTestConnection = ::testConnection,
                        onOpenPlugins = { route = Route.Plugins },
                        onBack = { route = backTarget(screen) },
                    )

                }
            }

            // Duenner Fortschrittsbalken am oberen Rand: liegt ueber dem Inhalt,
            // verschiebt also nichts und stiehlt keinen Platz (statt dem alten
            // breiten Balken, der die ganze Seite nach unten geschoben hat).
            AnimatedVisibility(
                visible = busy,
                enter = fadeIn(tween(180)),
                exit = fadeOut(tween(260)),
                modifier = Modifier.align(Alignment.TopCenter)
            ) {
                LinearWavyProgressIndicator(
                    modifier = Modifier.fillMaxWidth(),
                    trackColor = Color.Transparent
                )
            }
        }
    }

    if (showShutdownConfirm) {
        val delay = active.defaultDelay
        AlertDialog(
            onDismissRequest = { showShutdownConfirm = false },
            title = { Text("PC herunterfahren?") },
            text = {
                Text(
                    (if (delay == 0) {
                        "Der PC ${active.name} fährt sofort herunter."
                    } else {
                        "Der PC ${active.name} fährt in $delay Sekunden herunter."
                    }) + "\n\nAbbrechen ist danach auf der Aktionsseite Steuerung möglich."
                )
            },
            confirmButton = {
                val shutdownMsg = if (delay == 0) {
                    stringResource(R.string.shutdown_triggered)
                } else {
                    stringResource(R.string.shutdown_planned, delay)
                }
                TextButton(
                    enabled = !busy,
                    onClick = {
                        showShutdownConfirm = false
                        runAction("/shutdown?delay=$delay", shutdownMsg)
                    }
                ) { Text("Ja") }
            },
            dismissButton = {
                TextButton(onClick = { showShutdownConfirm = false }) { Text("Nein") }
            }
        )
    }

    if (showHibernateConfirm) {
        AlertDialog(
            onDismissRequest = { showHibernateConfirm = false },
            title = { Text(stringResource(R.string.hibernate_confirm)) },
            confirmButton = {
                Button(enabled = !busy, onClick = {
                    showHibernateConfirm = false
                    runAction("/hibernate", context.getString(R.string.hibernate_triggered))
                }) { Text(stringResource(R.string.hibernate_label)) }
            },
            dismissButton = {
                TextButton(onClick = { showHibernateConfirm = false }) { Text(stringResource(R.string.timer_cancel)) }
            },
        )
    }

    if (showServiceStopConfirm) {
        AlertDialog(
            onDismissRequest = { showServiceStopConfirm = false },
            title = { Text(stringResource(R.string.service_stop_confirm_title)) },
            text = { Text(stringResource(R.string.service_stop_confirm_text)) },
            confirmButton = {
                TextButton(
                    enabled = !busy,
                    onClick = {
                        showServiceStopConfirm = false
                        stopServiceViaMini()
                    }
                ) { Text(stringResource(R.string.service_stop_confirm_ok)) }
            },
            dismissButton = {
                TextButton(onClick = { showServiceStopConfirm = false }) { Text("Abbrechen") }
            }
        )
    }

    if (showLog) {
        AlertDialog(
            onDismissRequest = { showLog = false },
            title = { Text("Verlauf") },
            text = {
                SelectionContainer {
                    Box(
                        modifier = Modifier
                            .heightIn(max = 400.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
                        Text(
                            text = logText,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showLog = false }) { Text("Schließen") }
            },
            dismissButton = {
                val historyCopied = stringResource(R.string.history_copied)
                Row {
                    TextButton(
                        onClick = {
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE)
                                as? ClipboardManager
                            clipboard?.setPrimaryClip(
                                ClipData.newPlainText("PC-Agent-Verlauf", logText)
                            )
                            message = historyCopied
                            showLog = false
                        }
                    ) { Text(stringResource(R.string.copy)) }
                    TextButton(enabled = !busy, onClick = { loadLog() }) { Text(stringResource(R.string.refresh_action)) }
                }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ControlTab(
    profiles: List<Profile>,
    active: Profile,
    state: AgentState,
    busy: Boolean,
    installed: Set<String>,
    pendingLeft: Int,
    wakePending: Boolean,
    lastUpdated: String,
    refreshSeconds: Int,
    refreshing: Boolean,
    mini: MiniStatus?,
    onRefresh: () -> Unit,
    onSwitchProfile: (String) -> Unit,
    onShutdown: () -> Unit,
    onStartTimer: (Int) -> Unit,
    onWake: () -> Unit,
    onHibernate: () -> Unit,
    onAbort: () -> Unit,
    onShowLog: () -> Unit,
    onOpenMarket: () -> Unit,
    onOpenSettings: () -> Unit,
    onStartService: () -> Unit,
    onStopService: () -> Unit,
    onToggleWebUi: (Boolean) -> Unit,
    onOpenWebUi: () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val colors = MaterialTheme.colorScheme
    val planText = planLabelRes(state.plan).let { res ->
        if (res != -1) stringResource(res) else planLabel(state.plan)
    }
    val pullState = rememberPullToRefreshState()
    PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = onRefresh,
        state = pullState,
        indicator = {
            PullToRefreshDefaults.LoadingIndicator(
                state = pullState,
                isRefreshing = refreshing,
                modifier = Modifier.align(Alignment.TopCenter),
            )
        },
        modifier = Modifier.fillMaxSize(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Hero wie im Entwurf: Status + Geraet + wichtigste Aktionen in einer
            // grossen Farbflaeche, nicht mehr in getrennten Karten.
            ExpressiveFeature(
                color = colors.primaryContainer,
                contentColor = colors.onPrimaryContainer,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier.weight(1f).semantics {
                            contentDescription = "${statusLabel(state.status)}: ${state.text}"
                        },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        StatusDot(color = statusColor(state.status), pulsing = state.status == PcStatus.ONLINE)
                        Text(statusLabel(state.status), style = MaterialTheme.typography.labelLarge)
                    }
                    if (state.status == PcStatus.ONLINE) {
                        Text(planText, style = MaterialTheme.typography.bodySmall)
                    }
                }
                Text(
                    text = active.name,
                    style = MaterialTheme.typography.headlineLarge,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(top = 4.dp),
                )
                if (state.status == PcStatus.ERROR) {
                    Text(state.text, style = MaterialTheme.typography.bodyMedium)
                } else {
                    Text("${active.host}:${active.port}", style = MaterialTheme.typography.bodyMedium)
                }
                if (profiles.size > 1) {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        profiles.forEach { p ->
                            ExpressiveChip(
                                label = p.name,
                                selected = p.id == active.id,
                                onClick = { onSwitchProfile(p.id) },
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    when (state.status) {
                        PcStatus.ONLINE -> {
                            val aborting = pendingLeft > 0
                            Button(
                                onClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    if (aborting) onAbort() else onShutdown()
                                },
                                enabled = !busy,
                                modifier = Modifier.weight(1f).heightIn(min = 52.dp),
                                shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp, bottomStart = 16.dp, bottomEnd = 16.dp),
                            ) {
                                Text(
                                    stringResource(if (aborting) R.string.home_hero_abort else R.string.home_hero_shutdown),
                                    textAlign = TextAlign.Center,
                                )
                            }
                            FilledTonalButton(
                                onClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    onHibernate()
                                },
                                enabled = !busy,
                                modifier = Modifier.weight(1f).heightIn(min = 52.dp),
                                shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp, bottomStart = 16.dp, bottomEnd = 16.dp),
                            ) {
                                Text(stringResource(R.string.hibernate_label), textAlign = TextAlign.Center)
                            }
                        }
                        PcStatus.OFFLINE -> {
                            Button(
                                onClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    onWake()
                                },
                                enabled = !busy,
                                modifier = Modifier.weight(1f).heightIn(min = 52.dp),
                                shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp, bottomStart = 16.dp, bottomEnd = 16.dp),
                            ) {
                                if (wakePending) {
                                    LoadingIndicator(
                                        modifier = Modifier.size(24.dp),
                                                                                color = colors.onPrimary,
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("PC startet ...", textAlign = TextAlign.Center)
                                } else {
                                    Text(stringResource(R.string.home_wake), textAlign = TextAlign.Center)
                                }
                            }
                            FilledTonalButton(
                                onClick = onRefresh,
                                enabled = !busy,
                                modifier = Modifier.weight(1f).heightIn(min = 52.dp),
                                shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp, bottomStart = 16.dp, bottomEnd = 16.dp),
                            ) {
                                Text(stringResource(R.string.refresh_action), textAlign = TextAlign.Center)
                            }
                        }
                        PcStatus.ERROR, PcStatus.UNKNOWN -> Unit
                    }
                }
                if (state.status == PcStatus.OFFLINE) {
                    Text(
                        text = if (wakePending) {
                            "Wake-on-LAN gesendet. Der PC braucht oft 10–30 Sekunden."
                        } else {
                            "Wake-on-LAN: Ethernet empfohlen; WoL im BIOS/UEFI und im Netzwerkadapter aktivieren."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onPrimaryContainer.copy(alpha = 0.78f),
                    )
                    if (wakePending) {
                        TextButton(onClick = onRefresh, enabled = !busy) {
                            Text(stringResource(R.string.check_now))
                        }
                    }
                }
                if (state.status == PcStatus.ERROR) {
                    TextButton(onClick = onOpenSettings) {
                        Text(stringResource(R.string.action_open_settings))
                    }
                }
            }

            // Laufender Countdown: gross und jederzeit abbrechbar.
            AnimatedVisibility(
                visible = pendingLeft > 0,
                enter = fadeIn(tween(240)) + expandVertically(tween(320)),
                exit = fadeOut(tween(180)) + shrinkVertically(tween(320)),
            ) {
                ExpressiveFeature(
                    color = colors.errorContainer,
                    contentColor = colors.onErrorContainer,
                ) {
                    Text(stringResource(R.string.timer_title), style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = stringResource(R.string.home_countdown, fmtDuration(pendingLeft)),
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    FilledTonalButton(
                        onClick = onAbort,
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp).heightIn(min = 50.dp),
                        shape = RoundedCornerShape(24.dp),
                    ) {
                        Text(stringResource(R.string.timer_cancel))
                    }
                }
            }

            // Ausschalt-Timer: freie Dauerwahl (Std/Min/Sek) + Schnellwahl-Chips.
            // Bewusst nicht mehr an das optionale Timer-Modul gebunden: die Aufgabe
            // verlangt den Timer als festen Bestandteil der Steuerungsseite; der
            // Aufruf bleibt derselbe (/shutdown?delay=).
            if (state.status == PcStatus.ONLINE && pendingLeft <= 0) {
                ShutdownTimerCard(busy = busy, onStart = onStartTimer)
            }

            ExpressiveHeading("Dienste")

            // PC-Service: Start/Schliessen laeuft ausschliesslich ueber den
            // Mini-Agenten und betrifft nur den Service - nie die Web-UI.
            val miniReachable = mini?.reachable == true
            if (miniReachable || state.status == PcStatus.ONLINE) {
                ExpressiveBox {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.service_card_title),
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                text = when {
                                    state.status == PcStatus.ONLINE -> stringResource(R.string.service_running)
                                    miniReachable && mini.mainRunning -> stringResource(R.string.service_starting)
                                    miniReachable -> stringResource(R.string.service_off_mini_ready)
                                    else -> stringResource(R.string.service_off_mini_missing)
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant,
                            )
                        }
                        if (miniReachable) {
                            if (state.status == PcStatus.ONLINE) {
                                FilledTonalButton(
                                    onClick = onStopService,
                                    enabled = !busy,
                                    shape = RoundedCornerShape(22.dp),
                                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                                ) { Text("Stopp") }
                            } else {
                                Button(
                                    onClick = onStartService,
                                    enabled = !busy,
                                    shape = RoundedCornerShape(22.dp),
                                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                                ) { Text(stringResource(R.string.service_start)) }
                            }
                        }
                    }
                    Text(
                        text = stringResource(if (miniReachable) R.string.service_hint_mini else R.string.service_hint_mini_missing),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
            }

            // Web-UI: eigener Schalter, getrennt vom Service. Service-Start/-Stop
            // aendert den Zustand nicht; er liegt beim Agenten in webui.json.
            if (state.status == PcStatus.ONLINE) {
                ExpressiveBox {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.webui_card_title),
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                text = when (state.webUiEnabled) {
                                    true -> stringResource(R.string.webui_state_on)
                                    false -> stringResource(R.string.webui_state_off)
                                    null -> stringResource(R.string.webui_state_unknown)
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant,
                            )
                        }
                        if (state.webUiEnabled != null) {
                            Switch(
                                checked = state.webUiEnabled == true,
                                onCheckedChange = { onToggleWebUi(it) },
                                enabled = !busy,
                            )
                        }
                    }
                    if (state.webUiEnabled != null) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            FilledTonalButton(
                                onClick = onOpenWebUi,
                                enabled = state.webUiEnabled == true && !busy,
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                                shape = RoundedCornerShape(22.dp),
                            ) { Text(stringResource(R.string.webui_open)) }
                        }
                    }
                    Text(
                        text = stringResource(R.string.webui_hint_separate),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
            }

            if (MODULE_LOG in installed && state.status == PcStatus.ONLINE) {
                OutlinedButton(
                    onClick = onShowLog,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
                    shape = RoundedCornerShape(24.dp),
                ) { Text(stringResource(R.string.history_title)) }
            }

            // Entdecker-Hinweis: Basis ist da, Zusaetze gibt es im Markt.
            if (MODULE_TIMER !in installed && MODULE_LOG !in installed) {
                TextButton(
                    onClick = onOpenMarket,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Mehr Funktionen im Markt+ …", fontSize = 14.sp)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Zuletzt geprüft: $lastUpdated · alle ${refreshSeconds} s",
                    fontSize = 12.sp,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onRefresh, enabled = !busy) {
                    Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.refresh_status))
                }
            }
        }
    }
}

@Composable
private fun ShutdownTimerCard(busy: Boolean, onStart: (Int) -> Unit) {
    var hours by rememberSaveable { mutableIntStateOf(1) }
    var minutes by rememberSaveable { mutableIntStateOf(0) }
    var seconds by rememberSaveable { mutableIntStateOf(0) }
    var pickerOpen by rememberSaveable { mutableStateOf(false) }
    var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val total = hours * 3600 + minutes * 60 + seconds
    val valid = timerRange(total) == TimerRange.OK
    val colors = MaterialTheme.colorScheme

    Surface(shape = RoundedCornerShape(30.dp), color = colors.surfaceContainerHigh) {
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.timer_title), style = MaterialTheme.typography.titleLarge)
            Surface(shape = RoundedCornerShape(22.dp), color = colors.secondaryContainer) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.timer_after), style = MaterialTheme.typography.bodySmall)
                        Text(formatTimerDuration(total), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Text(
                            text = timerEndText(total, nowMillis),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSecondaryContainer.copy(alpha = 0.78f),
                        )
                    }
                    FilledTonalButton(onClick = { pickerOpen = true }, enabled = !busy) {
                        Text("Dauer wählen")
                    }
                }
            }
            Button(
                onClick = { onStart(total) },
                enabled = !busy && valid,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                shape = RoundedCornerShape(24.dp),
            ) { Text(stringResource(R.string.timer_start)) }
        }
    }

    if (pickerOpen) {
        ModalBottomSheet(onDismissRequest = { pickerOpen = false }) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("Timer einstellen", style = MaterialTheme.typography.titleLarge)
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TimerWheel("Stunden", hours, TIMER_MAX_HOURS, Modifier.weight(1f)) { hours = it; nowMillis = System.currentTimeMillis() }
                    Text(":", style = MaterialTheme.typography.headlineMedium)
                    TimerWheel("Minuten", minutes, TIMER_MAX_MINUTES, Modifier.weight(1f)) { minutes = it; nowMillis = System.currentTimeMillis() }
                    Text(":", style = MaterialTheme.typography.headlineMedium)
                    TimerWheel("Sekunden", seconds, TIMER_MAX_SECONDS_FIELD, Modifier.weight(1f)) { seconds = it; nowMillis = System.currentTimeMillis() }
                }
                Text(
                    text = when (timerRange(total)) {
                        TimerRange.TOO_SHORT -> stringResource(R.string.timer_hint_min)
                        TimerRange.TOO_LONG -> stringResource(R.string.timer_hint_max)
                        TimerRange.OK -> stringResource(R.string.timer_hint_range)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (valid) colors.onSurfaceVariant else colors.error,
                )
                Button(
                    onClick = { pickerOpen = false; onStart(total) },
                    enabled = !busy && valid,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
                    shape = RoundedCornerShape(24.dp),
                ) { Text(stringResource(R.string.timer_start)) }
            }
        }
    }
}

@Composable
private fun TimerWheel(label: String, value: Int, maximum: Int, modifier: Modifier = Modifier, onValueChange: (Int) -> Unit) {
    var dragDistance by remember { mutableFloatStateOf(0f) }
    val currentValue by rememberUpdatedState(value)
    val updateValue by rememberUpdatedState(onValueChange)
    val colors = MaterialTheme.colorScheme
    Column(
        modifier
            .height(158.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(colors.surfaceContainerLowest)
            .pointerInput(maximum) {
                detectVerticalDragGestures(
                    onVerticalDrag = { change, amount ->
                        change.consume()
                        dragDistance += amount
                        var nextValue = currentValue
                        while (kotlin.math.abs(dragDistance) >= 28.dp.toPx()) {
                            val direction = if (dragDistance < 0f) 1 else -1
                            nextValue = stepTimerWheelValue(nextValue, direction, maximum)
                            updateValue(nextValue)
                            dragDistance -= direction * 28.dp.toPx()
                        }
                    },
                    onDragEnd = { dragDistance = 0f },
                    onDragCancel = { dragDistance = 0f },
                )
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        val previous = stepTimerWheelValue(value, -1, maximum)
        val next = stepTimerWheelValue(value, 1, maximum)
        TextButton(onClick = { onValueChange(previous) }, modifier = Modifier.weight(1f).fillMaxWidth()) {
            Text(previous.toString().padStart(2, '0'), style = MaterialTheme.typography.titleMedium, color = colors.onSurfaceVariant)
        }
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = colors.secondaryContainer,
            shape = RoundedCornerShape(12.dp),
        ) {
            Text(
                text = value.toString().padStart(2, '0'),
                modifier = Modifier.padding(vertical = 4.dp),
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.onSecondaryContainer,
            )
        }
        TextButton(onClick = { onValueChange(next) }, modifier = Modifier.weight(1f).fillMaxWidth()) {
            Text(next.toString().padStart(2, '0'), style = MaterialTheme.typography.titleMedium, color = colors.onSurfaceVariant)
        }
        Text(label, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
    }
}

@Composable
private fun timerPresetLabel(seconds: Int): String = stringResource(
    when (seconds) {
        1800 -> R.string.timer_preset_30
        3600 -> R.string.timer_preset_60
        7200 -> R.string.timer_preset_120
        else -> R.string.timer_preset_240
    }
)

/**
 * Markt+ in vier Bereichen: Core (immer dabei), Android-Module (kompiliert, kein
 * Download), PC-Plugins (Pakete des PC-Agenten) und Cache-Status. Module und
 * PC-Plugins bleiben getrennt, damit nie unklar ist, woher ein Eintrag kommt.
 *
 * Ein Tipp auf eine Modul-Karte oeffnet die Detailseite (`Route.ModuleDetail`);
 * Installieren/Entfernen/Aktualisieren geht weiter direkt auf der Karte. PC-Plugins
 * werden hier nur angezeigt; Details und Start/Stop liegen auf der Plugins-Seite.
 */
@Composable
private fun MarketPage(
    modules: List<CatalogModule>,
    installed: Set<String>,
    versions: Map<String, Int>,
    source: String,
    busy: Boolean,
    modulesLoading: Boolean,
    pluginsLoading: Boolean,
    busyKey: String?,
    onRefresh: () -> Unit,
    onOpenModule: (CatalogModule) -> Unit,
    onInstall: (CatalogModule) -> Unit,
    onUninstall: (CatalogModule) -> Unit,
    onUpdate: (CatalogModule) -> Unit,
    plugins: List<PluginInfo>,
    pluginCatalog: List<PluginCatalogEntry>,
    pluginsOffline: Boolean,
    pluginsCachedAt: Long?,
    routinesCachedAt: Long?,
    onRefreshPlugins: () -> Unit,
    onInstallPlugin: (PluginCatalogEntry) -> Unit,
    onUpdatePlugin: (PluginCatalogEntry) -> Unit,
    onOpenPlugins: () -> Unit,
    onOpenRoutines: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Hero wie im Entwurf: was der Marktplatz bietet, gross und vorneweg.
        ExpressiveFeature {
            Text("Marktplatz", style = MaterialTheme.typography.bodySmall)
            Text(
                text = stringResource(R.string.market_section_modules),
                style = MaterialTheme.typography.headlineLarge,
                fontWeight = FontWeight.Bold,
            )
            Text(stringResource(R.string.market_intro), style = MaterialTheme.typography.bodyMedium)
        }

        // ---------------- a) Core / Basis ----------------
        ExpressiveBox {
            ExpressiveHeading(stringResource(R.string.market_section_core))
            Text(
                text = stringResource(R.string.market_core_note),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf(
                    stringResource(R.string.market_core_onoff),
                    stringResource(R.string.market_core_status),
                    stringResource(R.string.market_core_hibernate),
                    stringResource(R.string.market_core_power_plan),
                ).forEach { label ->
                    MarketChip(label)
                }
            }
            OutlinedButton(
                onClick = onOpenRoutines,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                shape = RoundedCornerShape(24.dp),
            ) {
                Text(stringResource(R.string.market_open_routines))
            }
        }

        // ---------------- b) Android-Module ----------------
        ExpressiveBox {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    ExpressiveHeading(stringResource(R.string.market_section_modules))
                    Text(
                        text = stringResource(R.string.market_modules_note, source, modules.size),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
                ExpressiveRefreshButton(
                    loading = modulesLoading,
                    enabled = !busy,
                    onClick = onRefresh,
                    contentDescription = stringResource(R.string.plugins_refresh),
                    containerColor = colors.secondaryContainer,
                    contentColor = colors.onSecondaryContainer,
                )
            }
            if (modules.isEmpty()) {
                if (modulesLoading) {
                    ExpressiveLoading(stringResource(R.string.market_modules_loading))
                } else {
                    Text(
                        text = stringResource(R.string.market_modules_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
        }
        modules.forEachIndexed { index, module ->
            val isInstalled = module.id in installed
            ModuleCard(
                module = module,
                isInstalled = isInstalled,
                // Ohne Installation gibt es keine gemerkte Version.
                installedVersion = if (isInstalled) installedVersionOf(versions, module.id) else null,
                index = index,
                busy = busy,
                onOpen = { onOpenModule(module) },
                onInstall = { onInstall(module) },
                onUninstall = { onUninstall(module) },
                onUpdate = { onUpdate(module) },
            )
        }
        Text(
            text = stringResource(R.string.market_modules_footer),
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 4.dp),
        )

        // ---------------- c) PC-Plugins ----------------
        ExpressiveBox {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    ExpressiveHeading(stringResource(R.string.market_section_pc_plugins))
                    Text(
                        text = stringResource(R.string.market_pc_plugins_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
                ExpressiveRefreshButton(
                    loading = pluginsLoading,
                    enabled = !busy,
                    onClick = onRefreshPlugins,
                    contentDescription = stringResource(R.string.plugins_refresh),
                    containerColor = colors.secondaryContainer,
                    contentColor = colors.onSecondaryContainer,
                )
            }
            if (pluginCatalog.isEmpty()) {
                if (pluginsLoading && !pluginsOffline) {
                    ExpressiveLoading(stringResource(R.string.plugins_loading))
                } else {
                    Text(
                        text = stringResource(
                            if (pluginsOffline) R.string.cache_none_offline else R.string.plugins_empty
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
        }
        pluginCatalog.forEach { entry ->
            PcPluginRow(
                entry = entry,
                installed = plugins.firstOrNull { it.id == entry.id },
                offline = pluginsOffline,
                busy = busy,
                busyKey = busyKey,
                onInstall = { onInstallPlugin(entry) },
                onUpdate = { onUpdatePlugin(entry) },
            )
        }
        Button(
            onClick = onOpenPlugins,
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
            shape = RoundedCornerShape(24.dp),
        ) {
            Icon(Icons.Default.Build, contentDescription = null)
            Spacer(modifier = Modifier.width(8.dp))
            Text(stringResource(R.string.market_open_plugins, plugins.size))
        }

        // ---------------- d) Cache- und Offline-Status ----------------
        ExpressiveBox {
            ExpressiveHeading(stringResource(R.string.market_section_cache))
            if (pluginsOffline) {
                OfflineNotice(cachedAt = pluginsCachedAt, hint = stringResource(R.string.market_offline_hint))
            }
            Text(
                text = if (pluginsCachedAt != null) {
                    stringResource(R.string.market_synced_at, stringResource(R.string.market_pc_plugins_label), formatCacheTime(pluginsCachedAt))
                } else {
                    stringResource(R.string.market_not_synced, stringResource(R.string.market_pc_plugins_label))
                },
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
            Text(
                text = if (routinesCachedAt != null) {
                    stringResource(R.string.market_synced_at, stringResource(R.string.market_routines_label), formatCacheTime(routinesCachedAt))
                } else {
                    stringResource(R.string.market_not_synced, stringResource(R.string.market_routines_label))
                },
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
            Text(
                text = stringResource(R.string.market_cache_note),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
        }
    }
}

/** Ueberschrift eines Markt+-Bereichs (wie die Abschnittsueberschriften der Seiten). */
@Composable
private fun MarketSectionTitle(text: String) {
    Text(
        text = text,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.outline
    )
}

/** Kleine Pille fuer Basis-Funktionen (nicht anklickbar). */
@Composable
private fun MarketChip(label: String) {
    Surface(
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Text(
            text = label,
            fontSize = 13.sp,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
        )
    }
}

/**
 * Karte eines PC-Plugins aus dem Katalog des Agenten. Status ehrlich: offline
 * ist Installieren/Aktualisieren gesperrt und der Zustand als Cache-Stand markiert.
 */
@Composable
private fun PcPluginRow(
    entry: PluginCatalogEntry,
    installed: PluginInfo?,
    offline: Boolean,
    busy: Boolean,
    busyKey: String? = null,
    onInstall: () -> Unit,
    onUpdate: () -> Unit,
) {
    val installedVersion = installed?.version?.takeIf { it.isNotBlank() }
        ?: entry.installedVersion.takeIf { it.isNotBlank() }
    val state = pluginMarketState(entry, installedVersion)
    val statusText = when {
        state == PluginMarketState.UPDATE -> stringResource(R.string.market_plugin_status_update)
        state == PluginMarketState.INSTALLED -> stringResource(R.string.market_plugin_status_installed)
        offline -> stringResource(R.string.market_plugin_status_offline)
        else -> stringResource(R.string.market_plugin_status_available)
    }
    val sourceText = when (entry.source) {
        "pc-local" -> stringResource(R.string.market_source_pc_store)
        "" -> stringResource(R.string.market_source_pc_agent)
        else -> entry.source
    }
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = entry.name,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = statusText,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Text(
                text = entry.description.ifBlank { stringResource(R.string.market_plugin_no_description) },
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.outline
            )
            Text(
                text = stringResource(
                    R.string.market_plugin_meta,
                    entry.version,
                    if (entry.size > 0) pluginSizeText(entry.size) else stringResource(R.string.market_plugin_size_unknown),
                ),
                fontSize = 12.sp,
            )
            if (installedVersion != null) {
                Text(
                    text = stringResource(R.string.market_plugin_installed_version, installedVersion),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.outline
                )
            }
            if (installed?.running == true) {
                Text(
                    text = stringResource(R.string.plugins_state_active),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Text(
                text = stringResource(R.string.market_plugin_source, sourceText) +
                    if (entry.bundled) " · " + stringResource(R.string.market_plugin_bundled) else "",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.outline
            )
            if (entry.permissions.isEmpty()) {
                Text(
                    text = stringResource(R.string.market_plugin_no_permissions),
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.outline
                )
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    entry.permissions.forEach { permission ->
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = MaterialTheme.colorScheme.surfaceContainerHighest
                        ) {
                            Text(
                                text = permission,
                                fontSize = 10.sp,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
            }
            when (state) {
                PluginMarketState.INSTALLED -> Unit
                PluginMarketState.UPDATE -> TextButton(
                    enabled = !busy && !offline,
                    onClick = onUpdate,
                    modifier = Modifier.align(Alignment.End),
                ) {
                    // Paket wird geladen: Dauer real, Fortschritt unbekannt.
                    if (busyKey == "update:${entry.id}") {
                        ExpressiveButtonSpinner()
                    } else {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.plugin_action_update))
                }
                PluginMarketState.AVAILABLE -> TextButton(
                    enabled = !busy && !offline,
                    onClick = onInstall,
                    modifier = Modifier.align(Alignment.End),
                ) {
                    if (busyKey == "install:${entry.id}") {
                        ExpressiveButtonSpinner()
                    } else {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.plugins_install))
                }
            }
        }
    }
}
/**
 * Aktionsseite Plugins: 2-Spalten-Kachelraster der lokalen Plugins des Agenten.
 *
 * Jede Kachel oeffnet eine Detailseite (Start/Stop, Entfernen, Ausgabe). Dazu
 * kommen zwei Sonderkacheln ohne JS-Plugin - Steam und Spiele-Optimierung -,
 * weil beide einen eigenen Bereich mit eigener Seite haben. Der Marktplatz-
 * Katalog bleibt als Liste unter dem Raster.
 */
/**
 * Offline-Hinweis (P2): zeigt den Zeitpunkt des letzten gespeicherten Stands,
 * sonst, dass noch gar nichts gespeichert ist. [hint] nennt, was ohne PC nicht geht.
 */
@Composable
private fun OfflineNotice(cachedAt: Long?, hint: String) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = if (cachedAt != null) {
                    stringResource(R.string.cache_last_known, formatCacheTime(cachedAt))
                } else {
                    stringResource(R.string.cache_none_offline)
                },
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(text = hint, fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
        }
    }
}

@Composable
private fun PluginsPage(
    plugins: List<PluginInfo>,
    pluginCatalog: List<PluginCatalogEntry>,
    busy: Boolean,
    loading: Boolean,
    busyKey: String?,
    offline: Boolean,
    cachedAt: Long?,
    onRefresh: () -> Unit,
    onOpenPlugin: (PluginInfo) -> Unit,
    onInstall: (PluginCatalogEntry) -> Unit,
    onUpdate: (PluginCatalogEntry) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val running = plugins.count { it.running }
    val summary = when {
        plugins.isEmpty() -> stringResource(R.string.plugins_empty)
        running > 0 -> stringResource(R.string.tile_plugins_active, plugins.size, running)
        else -> stringResource(R.string.tile_plugins_count, plugins.size)
    }
    // Listenlayout wie im Entwurf: grosse Kennzahl oben, darunter gruppierte
    // Zeilen statt eines Kachelrasters.
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        ExpressiveFeature {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.plugins_section_title), style = MaterialTheme.typography.bodySmall)
                    Text(summary, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
                }
                ExpressiveRefreshButton(
                    loading = loading,
                    enabled = !busy,
                    onClick = onRefresh,
                    contentDescription = stringResource(R.string.plugins_refresh),
                    containerColor = colors.surfaceContainerHigh,
                    contentColor = colors.onSurface,
                )
            }
        }

        if (offline) {
            OfflineNotice(cachedAt = cachedAt, hint = stringResource(R.string.cache_hint_plugins))
        }

        if (plugins.isEmpty()) {
            ExpressiveBox {
                if (loading) {
                    ExpressiveLoading(stringResource(R.string.plugins_loading))
                } else {
                    Text(
                        text = stringResource(R.string.plugins_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
        } else {
            ExpressiveBox {
                plugins.forEachIndexed { index, plugin ->
                    if (index > 0) HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.6f))
                    ExpressiveRow(
                        icon = Icons.Default.Build,
                        title = plugin.name,
                        subtitle = stringResource(
                            R.string.plugins_tile_status,
                            pluginStateText(plugin),
                            pluginKindLabel(plugin),
                        ),
                        onClick = { onOpenPlugin(plugin) },
                        trailing = { StatusDot(color = pluginDotColor(plugin), pulsing = plugin.running) },
                    )
                }
            }
        }

        if (pluginCatalog.isNotEmpty()) {
            ExpressiveHeading(stringResource(R.string.plugins_catalog_title))
            pluginCatalog.forEach { entry ->
                PluginCatalogRow(
                    entry = entry,
                    plugins = plugins,
                    busy = busy,
                    busyKey = busyKey,
                    onInstall = { onInstall(entry) },
                    onUpdate = { onUpdate(entry) },
                )
            }
        }
    }
}

/** Zustand eines Plugins als Text (Aktiv/Bereit/Fehlt) fuer Kachel und Detailseite. */
@Composable
private fun pluginStateText(plugin: PluginInfo): String = when {
    !plugin.installed -> stringResource(R.string.plugins_state_missing)
    plugin.running && plugin.uptime > 0 ->
        stringResource(R.string.plugins_state_active_since, fmtDuration(plugin.uptime))
    plugin.running -> stringResource(R.string.plugins_state_active)
    else -> stringResource(R.string.plugins_state_ready)
}

/** Statuspunkt einer Plugin-Kachel: laeuft = gruen, bereit = grau, fehlt = gelb. */
private fun pluginDotColor(plugin: PluginInfo): Color = when {
    plugin.running -> statusColor(PcStatus.ONLINE)
    plugin.installed -> statusColor(PcStatus.UNKNOWN)
    else -> statusColor(PcStatus.ERROR)
}

/**
 * Detailseite eines Plugins: Zustand, Start/Stop, Entfernen und die letzten
 * Ausgabezeilen (`GET /plugins/{id}/output?lines=...`). Damit bleiben die
 * Aktionen der frueheren Karte in der Uebersicht erreichbar.
 *
 * Phase G4: Meldet der Agent ein Manifest-Schema (`GET /plugins/{id}/settings`),
 * erscheint zusaetzlich der Abschnitt "Einstellungen". Ohne Schema (404, alter
 * Agent, leeres Schema) bleibt er aus und die Seite ist wie bisher bedienbar.
 */
@Composable
private fun PluginDetailPage(
    plugin: PluginInfo?,
    output: String,
    busy: Boolean,
    loading: Boolean,
    busyKey: String?,
    autoClose: Boolean,
    onAutoCloseChange: (Boolean) -> Unit,
    settingsSchema: PluginSettingsSchema?,
    settingsValues: Map<String, String>,
    settingsNotice: String?,
    settingsError: String?,
    onSettingChange: (String, String) -> Unit,
    onSaveSettings: () -> Unit,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onRemove: () -> Unit,
    onRefresh: () -> Unit,
    events: List<PluginEvent> = emptyList(),
    data: PluginData? = null,
    updateAvailable: Boolean = false,
    installedVersion: String = "",
    catalogVersion: String = "",
) {
    if (plugin == null) {
        Column(modifier = Modifier.fillMaxSize().padding(20.dp)) {
            Text(
                text = stringResource(R.string.plugins_detail_missing),
                fontSize = 15.sp,
                color = MaterialTheme.colorScheme.outline,
            )
        }
        return
    }
    val autoCloseHint = if (autoClose) {
        stringResource(R.string.plugins_auto_close_off)
    } else {
        stringResource(R.string.plugins_auto_close_on)
    }
    val containerColor by animateColorAsState(
        targetValue = if (plugin.running) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        animationSpec = tween(320, easing = FastOutSlowInEasing),
        label = "pluginDetailColor"
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = containerColor,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = plugin.name,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    ) {
                        Text(
                            text = pluginKindLabel(plugin),
                            fontSize = 10.sp,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StatusDot(color = pluginDotColor(plugin), pulsing = plugin.running)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = pluginStateText(plugin),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                // Version und Rechte nur zeigen, wenn der Agent sie meldet.
                val extra = listOfNotNull(
                    stringResource(R.string.plugins_detail_version, plugin.version),
                    plugin.permissions.takeIf { it.isNotEmpty() }?.let {
                        stringResource(R.string.plugins_detail_permissions, it.joinToString(", "))
                    },
                ).joinToString(" · ")
                Text(
                    text = extra,
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.outline,
                )
                if (updateAvailable && installedVersion.isNotBlank() && catalogVersion.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                    ) {
                        Text(
                            text = stringResource(
                                R.string.plugin_update_available,
                                installedVersion,
                                catalogVersion,
                            ),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
                if (plugin.description.isNotBlank()) {
                    Text(
                        text = plugin.description,
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.outline,
                    )
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (plugin.running) {
                Button(
                    enabled = !busy,
                    onClick = onStop,
                    modifier = Modifier.weight(1f),
                ) {
                    if (busyKey == "stop:${plugin.id}") {
                        ExpressiveButtonSpinner()
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    Text(stringResource(R.string.plugins_stop))
                }
            } else {
                Button(
                    enabled = !busy && plugin.installed,
                    onClick = onStart,
                    modifier = Modifier.weight(1f),
                ) {
                    if (busyKey == "start:${plugin.id}") {
                        ExpressiveButtonSpinner()
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    Text(stringResource(R.string.plugins_start))
                }
            }
            if (plugin.installed && !plugin.builtin) {
                OutlinedButton(
                    enabled = !busy,
                    onClick = onRemove,
                ) {
                    if (busyKey == "remove:${plugin.id}") {
                        ExpressiveButtonSpinner()
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    Text(stringResource(R.string.plugins_remove))
                }
            }
        }

        // Der Schalter steht auch hier, weil er genau beim Start zaehlt.
        SettingsGroup {
            SettingsSwitchRow(
                icon = Icons.Default.Build,
                title = stringResource(R.string.plugins_auto_close),
                subtitle = autoCloseHint,
                checked = !autoClose,
                enabled = true,
                onCheckedChange = { keepOpen -> onAutoCloseChange(!keepOpen) },
            )
        }

        // Phase G4: Einstellungen aus dem Manifest-Schema (nur wenn vorhanden).
        if (settingsSchema != null && !settingsSchema.isEmpty) {
            PluginSettingsSection(
                schema = settingsSchema,
                values = settingsValues,
                busy = busy,
                saving = busyKey == "settings:${plugin.id}",
                notice = settingsNotice,
                error = settingsError,
                onChange = onSettingChange,
                onSave = onSaveSettings,
            )
        }

        Text(
            text = stringResource(R.string.plugins_detail_output),
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.outline,
        )
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (loading && output.isBlank()) {
                ExpressiveLoading(
                    text = stringResource(R.string.plugins_detail_output_loading),
                    modifier = Modifier.padding(14.dp),
                )
            } else {
                Text(
                    text = output.ifBlank { stringResource(R.string.plugins_detail_output_empty) },
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                )
            }
        }

        // Phase M4: Strukturierte Ereignisse des Plugins.
        if (events.isNotEmpty()) {
            Text(
                text = stringResource(R.string.plugins_detail_events),
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.outline,
            )
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    events.take(20).forEach { event ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = event.name,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = event.payload.takeIf { it.isNotBlank() }
                                    ?: stringResource(R.string.plugins_detail_event_no_payload),
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                            )
                        }
                    }
                }
            }
        }

        // Phase M4: Freie Daten des Plugins.
        val dataValues = data?.values
        if (dataValues != null && dataValues.isNotEmpty()) {
            Text(
                text = stringResource(R.string.plugins_detail_data),
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.outline,
            )
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    dataValues.forEach { (key, value) ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = key,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = value,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                            )
                        }
                    }
                }
            }
        }

        OutlinedButton(
            onClick = onRefresh,
            enabled = !busy && !loading,
            modifier = Modifier.fillMaxWidth().height(48.dp),
            shape = RoundedCornerShape(14.dp),
        ) {
            if (loading) {
                ExpressiveButtonSpinner()
            } else {
                Icon(Icons.Default.Refresh, contentDescription = null)
            }
            Spacer(modifier = Modifier.width(8.dp))
            Text(stringResource(R.string.plugins_detail_refresh))
        }
    }
}

/**
 * Abschnitt "Einstellungen" einer Plugin-Detailseite (Phase G4). Die Felder
 * kommen aus dem Manifest-Schema des Agenten: Textfeld, Zahlenfeld mit
 * min/max-Pruefung, Schalter und Auswahl (Filter-Chips statt Menue, damit keine
 * zusaetzliche Bibliothek noetig ist). "Speichern" schickt alle Werte zusammen.
 */
@Composable
private fun PluginSettingsSection(
    schema: PluginSettingsSchema,
    values: Map<String, String>,
    busy: Boolean,
    saving: Boolean = false,
    notice: String?,
    error: String?,
    onChange: (String, String) -> Unit,
    onSave: () -> Unit,
) {
    Text(
        text = stringResource(R.string.plugins_settings_title),
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.outline,
    )
    SettingsDetailCard {
        schema.fields.forEach { field ->
            PluginSettingFieldRow(
                field = field,
                value = values[field.key] ?: field.defaultValue,
                enabled = !busy,
                onChange = { onChange(field.key, it) },
            )
        }
        Button(
            onClick = onSave,
            enabled = !busy,
            modifier = Modifier.fillMaxWidth().height(48.dp),
            shape = RoundedCornerShape(14.dp),
        ) {
            if (saving) {
                ExpressiveButtonSpinner()
                Spacer(modifier = Modifier.width(8.dp))
            }
            Text(stringResource(R.string.plugins_settings_save))
        }
        Text(
            text = stringResource(R.string.plugins_settings_hint),
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.outline,
        )
        // Rueckmeldung: gespeichert (primaer) oder abgelehnt (Fehlerfarbe).
        notice?.let {
            Text(text = it, fontSize = 13.sp, color = MaterialTheme.colorScheme.primary)
        }
        error?.let {
            Text(text = it, fontSize = 13.sp, color = MaterialTheme.colorScheme.error)
        }
    }
}

/** Ein Feld des Plugin-Schemas: Text, Zahl (mit Grenzen), Schalter oder Auswahl. */
@Composable
private fun PluginSettingFieldRow(
    field: PluginSettingField,
    value: String,
    enabled: Boolean,
    onChange: (String) -> Unit,
) {
    when (field.type) {
        PluginSettingType.TEXT -> OutlinedTextField(
            value = value,
            onValueChange = onChange,
            label = { Text(field.label) },
            singleLine = true,
            enabled = enabled,
            modifier = Modifier.fillMaxWidth(),
        )

        PluginSettingType.NUMBER -> {
            val numberError = checkPluginNumber(field, value)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedTextField(
                    value = value,
                    onValueChange = onChange,
                    label = { Text(field.label) },
                    singleLine = true,
                    enabled = enabled,
                    isError = numberError != null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (numberError != null) {
                    Text(
                        text = pluginNumberErrorText(field, numberError),
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }

        PluginSettingType.SWITCH -> Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text = field.label, fontSize = 15.sp, modifier = Modifier.weight(1f))
            Switch(
                checked = value == "true",
                onCheckedChange = { onChange(if (it) "true" else "false") },
                enabled = enabled,
            )
        }

        PluginSettingType.SELECT -> Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = field.label,
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                field.options.forEach { option ->
                    FilterChip(
                        selected = value == option,
                        enabled = enabled,
                        onClick = { onChange(option) },
                        label = { Text(option) },
                    )
                }
            }
        }
    }
}

/** Fehlertext eines Zahlenfelds (deutsche Texte aus `strings.xml`). */
@Composable
private fun pluginNumberErrorText(field: PluginSettingField, error: PluginNumberError): String =
    when (error) {
        PluginNumberError.EMPTY -> stringResource(R.string.plugins_settings_error_empty)
        PluginNumberError.NOT_A_NUMBER -> stringResource(R.string.plugins_settings_error_number)
        PluginNumberError.TOO_SMALL -> stringResource(
            R.string.plugins_settings_error_min,
            jsonScalarText(field.min),
        )

        PluginNumberError.TOO_LARGE -> stringResource(
            R.string.plugins_settings_error_max,
            jsonScalarText(field.max),
        )
    }

/** Zeile im Plugin-Katalog: Name, Beschreibung, Installieren-/Aktualisieren-Knopf. */
@Composable
private fun PluginCatalogRow(
    entry: PluginCatalogEntry,
    plugins: List<PluginInfo>,
    busy: Boolean,
    busyKey: String? = null,
    onInstall: () -> Unit,
    onUpdate: () -> Unit,
) {
    val installedPlugin = plugins.firstOrNull { it.id == entry.id }
    val installedVersion = installedPlugin?.version.orEmpty()
    val updateAvailable = entry.installed && installedPlugin != null &&
        (entry.version.toIntOrNull() ?: 0) > (installedVersion.toIntOrNull() ?: 0)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = entry.name, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(
                text = entry.description.ifBlank { "Plugin fuer den PC-Agenten." },
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.outline
            )
            if (updateAvailable) {
                Text(
                    text = stringResource(
                        R.string.plugin_update_hint,
                        installedVersion,
                        entry.version,
                    ),
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.outline,
                    maxLines = 1,
                )
            }
        }
        if (entry.installed && !updateAvailable) {
            Text(
                text = stringResource(R.string.plugins_installed),
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.outline,
                modifier = Modifier.padding(horizontal = 8.dp)
            )
        } else if (updateAvailable) {
            // Installation/Update laden ein Paket aus dem Store: echte Dauer,
            // aber kein gemeldeter Fortschritt -> unbestimmter Indikator am Knopf.
            val updating = busyKey == "update:${entry.id}"
            TextButton(
                enabled = !busy,
                onClick = onUpdate
            ) {
                if (updating) {
                    ExpressiveButtonSpinner()
                } else {
                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                }
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.plugin_action_update))
            }
        } else {
            val installing = busyKey == "install:${entry.id}"
            TextButton(
                enabled = !busy,
                onClick = onInstall
            ) {
                if (installing) {
                    ExpressiveButtonSpinner()
                } else {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                }
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.plugins_install))
            }
        }
    }
}

/**
 * Karte fuer ein Markt-Modul: erscheint gestaffelt (Kaskade) und animiert
 * die Auswahl-Farbe wie die Profil-Karten. Ein Tipp oeffnet die Detailseite.
 * Module, deren Feature-Code die App noch nicht kennt (SUPPORTED_MODULES),
 * zeigen einen Hinweis statt Buttons. Ist der Katalog neuer als die gemerkte
 * Version, erscheint "Update verfuegbar" plus Knopf (Phase F5).
 */
@Composable
private fun ModuleCard(
    module: CatalogModule,
    isInstalled: Boolean,
    installedVersion: Int?,
    index: Int,
    busy: Boolean,
    onOpen: () -> Unit,
    onInstall: () -> Unit,
    onUninstall: () -> Unit,
    onUpdate: () -> Unit,
) {
    val updateAvailable = moduleUpdateAvailable(module, installedVersion)
    val newerThanCatalog = catalogOlderThanInstalled(module, installedVersion)
    Appearing(index = index) {
        val containerColor by animateColorAsState(
            targetValue = if (isInstalled) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainerHigh
            },
            animationSpec = tween(320, easing = FastOutSlowInEasing),
            label = "moduleCardColor"
        )
        Card(
            onClick = onOpen,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = containerColor)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = module.name,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        if (module.version > 1 || isInstalled) {
                            Spacer(modifier = Modifier.width(6.dp))
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = MaterialTheme.colorScheme.surfaceContainerHighest
                            ) {
                                Text(
                                    text = if (isInstalled) "installiert" else "v${module.version}",
                                    fontSize = 10.sp,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                    Text(
                        text = module.description.ifBlank { "Zusaetzliches PC-Modul." },
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.outline
                    )
                    if (updateAvailable) ModuleUpdateBadge()
                    if (newerThanCatalog) {
                        Text(
                            text = stringResource(R.string.module_newer_than_catalog),
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.outline
                        )
                    }
                    if (module.id !in SUPPORTED_MODULES) {
                        Text(
                            text = stringResource(R.string.module_unsupported_hint),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.tertiary
                        )
                    }
                }
                when {
                    module.id !in SUPPORTED_MODULES -> Unit // Hinweis genuegt
                    // Update zuerst: das Modul bleibt installiert, die Version wandert.
                    updateAvailable -> TextButton(enabled = !busy, onClick = onUpdate) {
                        Text(stringResource(R.string.module_action_update))
                    }
                    isInstalled -> TextButton(enabled = !busy, onClick = onUninstall) {
                        Text(stringResource(R.string.module_action_uninstall))
                    }
                    else -> TextButton(enabled = !busy, onClick = onInstall) {
                        Text(stringResource(R.string.module_action_install))
                    }
                }
            }
        }
    }
}

/** Kleiner Hinweis "Update verfuegbar" - auf der Karte und in der Detailseite. */
@Composable
private fun ModuleUpdateBadge() {
    Surface(
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.tertiaryContainer
    ) {
        Text(
            text = stringResource(R.string.module_update_available),
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onTertiaryContainer,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
        )
    }
}

/**
 * Detailseite eines Markt-Moduls: Name, Beschreibung, Katalogversion, Status
 * ("Installiert (vN)" / "Nicht installiert"), was das Modul freischaltet und
 * genau eine Aktion (Installieren, Entfernen, Aktualisieren). Ist der Katalog
 * aelter als die Installation, gibt es bewusst keinen Knopf zum Zurueck.
 */
@Composable
private fun ModuleDetailPage(
    module: CatalogModule?,
    installed: Boolean,
    installedVersion: Int?,
    supported: Boolean,
    busy: Boolean,
    onInstall: () -> Unit,
    onUninstall: () -> Unit,
    onUpdate: () -> Unit,
) {
    if (module == null) {
        // Modul ist aus dem Katalog verschwunden - kein Absturz, nur Hinweis.
        Box(modifier = Modifier.fillMaxSize().padding(24.dp)) {
            Text(
                text = stringResource(R.string.module_detail_missing),
                fontSize = 14.sp,
                color = MaterialTheme.colorScheme.outline,
            )
        }
        return
    }
    val updateAvailable = moduleUpdateAvailable(module, installedVersion)
    val newerThanCatalog = catalogOlderThanInstalled(module, installedVersion)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            text = module.name,
            fontSize = 26.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground
        )
        Text(
            text = module.description.ifBlank { "Zusaetzliches PC-Modul." },
            fontSize = 14.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        // Status und Versionen: was ist installiert, was bietet der Katalog?
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = if (installed) {
                        stringResource(
                            R.string.module_status_installed,
                            installedVersion ?: MODULE_VERSION_FALLBACK
                        )
                    } else {
                        stringResource(R.string.module_status_not_installed)
                    },
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = stringResource(R.string.module_catalog_version, module.version),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.outline
                )
            }
        }

        Text(
            text = stringResource(R.string.module_features_title),
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.outline
        )
        Text(text = moduleFeatureText(module.id), fontSize = 14.sp)

        if (updateAvailable) {
            ModuleUpdateBadge()
            Text(
                text = stringResource(
                    R.string.module_update_hint,
                    module.version,
                    installedVersion ?: MODULE_VERSION_FALLBACK
                ),
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.outline
            )
        }
        if (newerThanCatalog) {
            Text(
                text = stringResource(R.string.module_newer_than_catalog),
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.outline
            )
        }
        if (!supported) {
            Text(
                text = stringResource(R.string.module_unsupported_hint),
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.tertiary
            )
        }

        when {
            !supported -> Unit // Feature-Code fehlt noch, deshalb kein Knopf
            updateAvailable -> Button(
                onClick = onUpdate,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth().height(52.dp),
                shape = RoundedCornerShape(16.dp)
            ) { Text(stringResource(R.string.module_action_update)) }
            installed -> OutlinedButton(
                onClick = onUninstall,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth().height(52.dp),
                shape = RoundedCornerShape(16.dp)
            ) { Text(stringResource(R.string.module_action_remove)) }
            else -> Button(
                onClick = onInstall,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth().height(52.dp),
                shape = RoundedCornerShape(16.dp)
            ) { Text(stringResource(R.string.module_action_install)) }
        }

        Text(
            text = stringResource(R.string.module_detail_hint),
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.outline
        )
    }
}

@Composable
private fun PlanTab(
    activePlan: String,
    busy: Boolean,
    onSelect: (String, String) -> Unit,
) {
    val plans = listOf(
        Triple("high", "Höchstleistung", "Maximale Leistung"),
        Triple("balanced", "Ausbalanciert", "Leistung nach Bedarf"),
        Triple("saver", "Energiesparen", "Weniger Stromverbrauch"),
    )
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Grosse Farbflaeche: aktiver Plan mit Name und Erklaerung.
        ExpressiveFeature {
            Text("Aktiver Energieplan", style = MaterialTheme.typography.bodySmall)
            AnimatedContent(
                targetState = activePlan,
                transitionSpec = {
                    (fadeIn(tween(220)) + slideInVertically(tween(260)) { -it / 2 }) togetherWith
                        (fadeOut(tween(160)) + slideOutVertically(tween(220)) { it / 2 })
                },
                label = "activePlan",
            ) { plan ->
                val label = plans.firstOrNull { it.first == plan }?.second
                    ?: planLabelRes(plan).let { res -> if (res != -1) stringResource(res) else planLabel(plan) }
                Text(label, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
            }
            val activeDescription = plans.firstOrNull { it.first == activePlan }?.third ?: "Vom System gesetzt"
            Text(activeDescription, style = MaterialTheme.typography.bodyMedium)
        }

        ExpressiveHeading("Plan wählen")
        ExpressiveBox {
            plans.forEachIndexed { index, (key, label, description) ->
                val active = key == activePlan
                if (index > 0) {
                    HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.6f))
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(22.dp))
                        .clickable(enabled = !busy) { onSelect(key, label) }
                        .then(
                            if (active) Modifier.background(colors.secondaryContainer, RoundedCornerShape(22.dp))
                            else Modifier
                        )
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = if (active) colors.primary else colors.secondaryContainer,
                        contentColor = if (active) colors.onPrimary else colors.onSecondaryContainer,
                    ) {
                        Box(Modifier.size(46.dp), contentAlignment = Alignment.Center) {
                            Icon(ExpressiveIcons.Energy, contentDescription = null, modifier = Modifier.size(22.dp))
                        }
                    }
                    Column(Modifier.weight(1f)) {
                        Text(label, style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = if (active) "Aktiv · $description" else description,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                    if (active) {
                        Icon(Icons.Default.Check, contentDescription = "Aktiv", tint = colors.primary)
                    }
                }
            }
        }
        if (busy) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LoadingIndicator(modifier = Modifier.size(22.dp))
                Text("Energieplan wird umgestellt …", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
        }
    }
}

/**
 * Karte fuer ein PC-Profil: erscheint gestaffelt (Kaskade) und animiert die
 * Auswahl-Farbe weich. "deletable" verhindert das Loeschen der letzten Karte.
 */
@Composable
private fun ProfileCard(
    profile: Profile,
    isActive: Boolean,
    index: Int,
    deletable: Boolean,
    onSwitch: () -> Unit,
    onDelete: () -> Unit,
) {
    Appearing(index = index) {
        val containerColor by animateColorAsState(
            targetValue = if (isActive) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainerHigh
            },
            animationSpec = tween(320, easing = FastOutSlowInEasing),
            label = "profileCardColor"
        )
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = containerColor)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = profile.name + if (isActive) " (aktiv)" else "",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = if (profile.isComplete) {
                            "${profile.host}:${profile.port}"
                        } else {
                            "noch nicht eingerichtet"
                        },
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.outline
                    )
                }
                if (!isActive) {
                    TextButton(onClick = onSwitch) { Text("Aktivieren") }
                }
                if (deletable) {
                    IconButton(onClick = onDelete) {
                        Icon(
                            Icons.Default.Delete,
                            contentDescription = stringResource(R.string.delete_profile),
                            tint = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        }
    }
}

private enum class SettingsDestination(
    val title: String,
    val subtitle: String,
) {
    PROFILE("PC-Profile", "Verbindung und Geräte verwalten"),
    APPEARANCE("Darstellung", "Farbschema und Aktualisierung"),
    HISTORY("Verlauf", "Aufbewahrung und Logzeilen"),
    LIVE_CARD("Live-Karte", "Statusleisten-Benachrichtigung"),
    RESET("Zurücksetzen", "Einstellungen zurücksetzen"),
    BACKUP("Sicherung", "Einstellungen exportieren/importieren"),
    ABOUT("Über die App", "Version, Aktualisierungen und weitere Informationen"),
}

@Composable
private fun SettingsTab(
    profiles: List<Profile>,
    active: Profile,
    busy: Boolean,
    settings: AppSettings,
    installedModules: Set<String>,
    onSettingsChange: (AppSettings) -> Unit,
    onModulesChange: (Set<String>) -> Unit,
    versionName: String,
    onSwitch: (String) -> Unit,
    onAdd: () -> Unit,
    onDelete: (String) -> Unit,
    onSave: (Profile) -> Unit,
    onTestConnection: () -> Unit,
    onOpenPlugins: () -> Unit,
    onBack: () -> Unit,
) {
    var destination by remember { mutableStateOf<SettingsDestination?>(null) }

    var name by remember(active) { mutableStateOf(active.name) }
    var host by remember(active) { mutableStateOf(active.host) }
    var port by remember(active) { mutableStateOf(active.port) }
    var miniPort by remember(active) { mutableStateOf(active.miniPort) }
    var user by remember(active) { mutableStateOf(active.user) }
    var pass by remember(active) { mutableStateOf(active.pass) }
    var mac by remember(active) { mutableStateOf(active.mac) }
    var broadcast by remember(active) { mutableStateOf(active.broadcast) }
    var defaultDelay by remember(active) { mutableStateOf(active.defaultDelay) }
    var showPass by remember { mutableStateOf(false) }
    var macError by remember(active) { mutableStateOf<String?>(null) }
    var scanError by remember { mutableStateOf<String?>(null) }
    var showScanner by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf(false) }
    var resetArea by remember { mutableStateOf<SettingsArea?>(null) }
    var resetNotice by remember { mutableStateOf<SettingsArea?>(null) }
    var fileNotice by remember { mutableIntStateOf(0) }
    var importError by remember { mutableStateOf<String?>(null) }
    var pendingImport by remember { mutableStateOf<SettingsImportResult.Ok?>(null) }
    var pendingExport by remember { mutableStateOf("") }
    val valid = host.isNotBlank() && isValidPort(port)
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    BackHandler(enabled = destination != null) { destination = null }
    BackHandler(enabled = showScanner) { showScanner = false }

    // G3 Export: System-Dateidialog (SAF), kein Speicher-Recht noetig.
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri == null) {
            fileNotice = R.string.settings_backup_export_cancelled
        } else {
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
                fileNotice = if (written) {
                    R.string.settings_backup_export_done
                } else {
                    R.string.settings_backup_export_failed
                }
            }
        }
    }

    // G3 Import: tolerant lesen (parseSettingsImport); Profile bleiben aussen vor.
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) {
            fileNotice = R.string.settings_backup_import_cancelled
        } else {
            scope.launch {
                val body = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openInputStream(uri)
                            ?.bufferedReader()?.use { it.readText() }
                    }.getOrNull()
                }
                if (body == null) {
                    importError = context.getString(R.string.settings_backup_import_unreadable)
                } else when (val result = parseSettingsImport(body)) {
                    is SettingsImportResult.Ok -> pendingImport = result
                    is SettingsImportResult.Failed -> importError = context.getString(
                        when (result.error) {
                            SettingsImportError.WRONG_VERSION -> R.string.settings_backup_import_version
                            else -> R.string.settings_backup_import_invalid
                        }
                    )
                }
            }
        }
    }

    if (showScanner) {
        QrScannerScreen(
            title = "QR-Code vom PC scannen",
            onResult = { raw ->
                showScanner = false
                val pairing = parsePcSetupQr(raw)
                if (pairing == null) {
                    scanError = context.getString(R.string.qr_scan_invalid)
                } else {
                    name = pairing.name
                    host = pairing.host
                    port = pairing.port.toString()
                    pairing.user?.let { user = it }
                    pairing.password?.let { pass = it }
                    scanError = null
                    saved = false
                }
            },
            onClose = { showScanner = false },
        )
        return
    }

    Column(modifier = Modifier.fillMaxSize()) {
        val page = destination
        if (page == null) {
            SettingsOverview(
                active = active,
                busy = busy,
                settings = settings,
                versionName = versionName,
                profiles = profiles,
                modules = installedModules,
                onOpenPage = { destination = it },
                onOpenPlugins = onOpenPlugins,
                onTestConnection = onTestConnection,
                onSettingsChange = onSettingsChange,
                onModulesChange = onModulesChange,
                onBack = onBack,
            )
        } else {
            SettingsPageHeader(
                title = page.title,
                subtitle = page.subtitle,
                onBack = { destination = null },
            )

            when (page) {
                SettingsDestination.PROFILE -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = "Gespeicherte PCs",
                            fontSize = 14.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )

                        profiles.forEachIndexed { index, profile ->
                            ProfileCard(
                                profile = profile,
                                isActive = profile.id == active.id,
                                index = index,
                                deletable = profiles.size > 1,
                                onSwitch = { onSwitch(profile.id) },
                                onDelete = { onDelete(profile.id) },
                            )
                        }

                        OutlinedButton(
                            onClick = onAdd,
                            modifier = Modifier.fillMaxWidth().height(50.dp),
                            shape = RoundedCornerShape(16.dp),
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("PC hinzufügen")
                        }

                        SettingsDetailCard {
                            Text(
                                text = "Profil bearbeiten: " + active.name,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            OutlinedButton(
                                onClick = { scanError = null; showScanner = true },
                                modifier = Modifier.fillMaxWidth().height(48.dp),
                                shape = RoundedCornerShape(16.dp),
                            ) {
                                Text("QR-Code vom PC scannen")
                            }
                            Text(
                                text = stringResource(R.string.qr_settings_import_hint),
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.outline,
                            )
                            scanError?.let {
                                Text(text = it, fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                            }
                            OutlinedTextField(
                                value = name,
                                onValueChange = { name = it; saved = false },
                                label = { Text("Name") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = host,
                                onValueChange = { host = it; saved = false },
                                label = { Text("IP des PCs") },
                                placeholder = { Text("192.168.1.100") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = port,
                                onValueChange = { port = it; saved = false },
                                label = { Text("Port") },
                                singleLine = true,
                                isError = !isValidPort(port),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = miniPort,
                                onValueChange = { miniPort = it.filter(Char::isDigit); saved = false },
                                label = { Text(stringResource(R.string.settings_mini_port)) },
                                supportingText = { Text(stringResource(R.string.settings_mini_port_hint)) },
                                singleLine = true,
                                isError = !isValidMiniPort(miniPort),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = user,
                                onValueChange = { user = it; saved = false },
                                label = { Text("Benutzername") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = pass,
                                onValueChange = { pass = it; saved = false },
                                label = { Text("Passwort") },
                                singleLine = true,
                                visualTransformation = if (showPass) {
                                    VisualTransformation.None
                                } else {
                                    PasswordVisualTransformation()
                                },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                trailingIcon = {
                                    TextButton(onClick = { showPass = !showPass }) {
                                        Text(if (showPass) "Verbergen" else "Anzeigen", fontSize = 12.sp)
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = mac,
                                onValueChange = { mac = it; macError = null; saved = false },
                                label = { Text("MAC-Adresse (für WoL)") },
                                placeholder = { Text("AA:BB:CC:DD:EE:FF") },
                                singleLine = true,
                                isError = macError != null,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            macError?.let {
                                Text(text = it, fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                            }
                            OutlinedTextField(
                                value = broadcast,
                                onValueChange = { broadcast = it; saved = false },
                                label = { Text("Broadcast-Adresse (WoL)") },
                                placeholder = { Text("255.255.255.255") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Standard-Timer beim Herunterfahren",
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            DelayChips(
                                selected = defaultDelay,
                                onSelect = { defaultDelay = it; saved = false },
                            )
                        }

                        Button(
                            onClick = {
                                if (!isValidMac(mac)) {
                                    macError = "Format: AA:BB:CC:DD:EE:FF"
                                } else {
                                    macError = null
                                    onSave(
                                        active.copy(
                                            name = name.trim().ifBlank { "PC" },
                                            host = host.trim(),
                                            port = port.trim(),
                                            miniPort = miniPort.trim(),
                                            user = user.trim(),
                                            pass = pass,
                                            mac = mac.trim(),
                                            broadcast = broadcast.trim().ifBlank { "255.255.255.255" },
                                            defaultDelay = defaultDelay,
                                        ),
                                    )
                                    saved = true
                                }
                            },
                            enabled = valid,
                            modifier = Modifier.fillMaxWidth().height(54.dp),
                            shape = RoundedCornerShape(16.dp),
                        ) {
                            Text(stringResource(R.string.save_changes), fontSize = 16.sp)
                        }
                        if (saved) {
                            Text(
                                text = "Profil gespeichert.",
                                fontSize = 14.sp,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }

                        OutlinedButton(
                            onClick = onTestConnection,
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth().height(50.dp),
                            shape = RoundedCornerShape(16.dp),
                        ) {
                            if (busy) {
                                LoadingIndicator(
                                    modifier = Modifier.size(24.dp),
                                                                    )
                                Spacer(modifier = Modifier.width(8.dp))
                            }
                            Text(stringResource(R.string.test_connection), fontSize = 15.sp)
                        }
                        Text(
                            text = "Zugangsdaten einmalig in der Web-Oberfläche am PC anlegen: http://localhost:8000/",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.outline,
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                    }
                }

                SettingsDestination.APPEARANCE -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        SettingsDetailCard {
                            Text("Hell / Dunkel", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                            Text(
                                "Wähle, ob PC Steuerung dem System folgt oder immer hell bzw. dunkel bleibt.",
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                ThemeMode.entries.forEach { mode ->
                                    FilterChip(
                                        selected = settings.themeMode == mode,
                                        onClick = { onSettingsChange(settings.copy(themeMode = mode)) },
                                        label = { Text(themeModeLabel(mode)) },
                                    )
                                }
                            }
                        }

                        SettingsDetailCard {
                            Text(
                                stringResource(R.string.settings_palette),
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                stringResource(R.string.settings_palette_sub),
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            // Drei Chips passen auf schmalen Screens nicht in eine
                            // Zeile: FlowRow bricht sauber um statt rechts abzuschneiden.
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                PaletteMode.entries.forEach { palette ->
                                    FilterChip(
                                        selected = settings.paletteMode == palette,
                                        onClick = { onSettingsChange(settings.copy(paletteMode = palette)) },
                                        label = { Text(paletteModeLabel(palette)) },
                                    )
                                }
                            }
                        }

                        SettingsDetailCard {
                            Text(
                                "Akzentfarbe",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                stringResource(R.string.settings_accent_color_sub),
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            // Zwei Reihen: die fuenf Chips sind zusammen breiter als
                            // das Karten-Innere und wuerden sonst umbrechen/ueberlaufen.
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    AccentColor.entries.take(3).forEach { color ->
                                        FilterChip(
                                            selected = settings.accentColor == color,
                                            onClick = { onSettingsChange(settings.copy(accentColor = color)) },
                                            label = { Text(accentColorLabel(color)) },
                                        )
                                    }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    AccentColor.entries.drop(3).forEach { color ->
                                        FilterChip(
                                            selected = settings.accentColor == color,
                                            onClick = { onSettingsChange(settings.copy(accentColor = color)) },
                                            label = { Text(accentColorLabel(color)) },
                                        )
                                    }
                                }
                            }
                        }

                        if (settings.paletteMode != PaletteMode.MATERIAL_YOU) SettingsDetailCard {
                            Text(
                                stringResource(R.string.settings_tile_columns),
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                stringResource(R.string.settings_tile_columns_sub),
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf(2 to stringResource(R.string.settings_tile_columns_2), 3 to stringResource(R.string.settings_tile_columns_3)).forEach { (columns, label) ->
                                    FilterChip(
                                        selected = settings.tileColumns == columns,
                                        onClick = { onSettingsChange(settings.copy(tileColumns = columns)) },
                                        label = { Text(label) },
                                    )
                                }
                            }
                        }

                        SettingsDetailCard {
                            Text(
                                "Status-Aktualisierung",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                "Wie oft die App den PC-Status abfragt. Ein größeres Intervall spart Akku und Daten.",
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                AppSettingsStore.REFRESH_CHOICES.forEach { seconds ->
                                    FilterChip(
                                        selected = settings.refreshSeconds == seconds,
                                        onClick = {
                                            onSettingsChange(settings.copy(refreshSeconds = seconds))
                                        },
                                        label = { Text("$seconds s") },
                                    )
                                }
                            }
                        }
                    }
                }

                SettingsDestination.HISTORY -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        SettingsDetailCard {
                            Text(
                                stringResource(R.string.settings_history_lines),
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                stringResource(R.string.settings_history_hint),
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                HISTORY_LINES_CHOICES.forEach { lines ->
                                    FilterChip(
                                        selected = settings.historyLines == lines,
                                        onClick = {
                                            onSettingsChange(settings.copy(historyLines = lines))
                                        },
                                        label = {
                                            Text(
                                                stringResource(R.string.settings_history_value, lines),
                                            )
                                        },
                                    )
                                }
                            }
                        }

                        SettingsDetailCard {
                            Text(
                                stringResource(R.string.settings_history_rotate_title),
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                stringResource(R.string.settings_history_rotate),
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Spacer(modifier = Modifier.height(24.dp))
                    }
                }

SettingsDestination.LIVE_CARD -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        SettingsDetailCard {
                            Text("Live-Karte in der Statusleiste", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                            Text("Dauerkarte \"PC ist an\" mit Herunterfahren/Ruhezustand-Knöpfen.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            SettingsSwitchRow(icon = Icons.Default.Build, title = "Dauerkarte", subtitle = "PC ist an", checked = settings.onlineCard, enabled = true, onCheckedChange = { onSettingsChange(settings.copy(onlineCard = it)) }, horizontalPadding = 0.dp)
                        }
                        SettingsDetailCard {
                            Text("Live-Benachrichtigungen", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                            SettingsSwitchRow(icon = Icons.Default.Build, title = "Downloads", subtitle = "", checked = settings.liveDownloads, enabled = true, onCheckedChange = { onSettingsChange(settings.copy(liveDownloads = it)) }, horizontalPadding = 0.dp)
                            SettingsSwitchRow(icon = Icons.Default.Build, title = "Countdown", subtitle = "", checked = settings.liveCountdown, enabled = true, onCheckedChange = { onSettingsChange(settings.copy(liveCountdown = it)) }, horizontalPadding = 0.dp)
                            SettingsSwitchRow(icon = Icons.Default.Build, title = "Warnungen", subtitle = "", checked = settings.liveWarnings, enabled = true, onCheckedChange = { onSettingsChange(settings.copy(liveWarnings = it)) }, horizontalPadding = 0.dp)
                            SettingsSwitchRow(icon = Icons.Default.Build, title = "Startphase", subtitle = "", checked = settings.liveStarting, enabled = true, onCheckedChange = { onSettingsChange(settings.copy(liveStarting = it)) }, horizontalPadding = 0.dp)
                        }
                        Spacer(modifier = Modifier.height(24.dp))
                    }
                }

                SettingsDestination.RESET -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        SettingsDetailCard {
                            Text("Zurücksetzen", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                            Text("Setzt nur die App-Einstellungen zurück, keine Profile.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            listOf(
                                SettingsArea.APPEARANCE to stringResource(R.string.settings_area_appearance),
                                SettingsArea.CONTROL to stringResource(R.string.settings_area_control),
                                SettingsArea.LIVE_CARD to stringResource(R.string.settings_area_live_card),
                                SettingsArea.HISTORY to stringResource(R.string.settings_area_history),
                            ).forEach { (area, label) ->
                                Button(
                                    onClick = { resetArea = area },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(16.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                                ) {
                                    Text(stringResource(R.string.settings_reset), fontSize = 15.sp)
                                }
                                Text(
                                    text = label,
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                            }
                        }
                        Spacer(modifier = Modifier.height(24.dp))
                    }
                }

                SettingsDestination.BACKUP -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        SettingsDetailCard {
                            Text(stringResource(R.string.settings_backup), fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                            Text(stringResource(R.string.settings_backup_sub), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Button(
                                onClick = {
                                    pendingExport = settingsExportJson(
                                        settings = settings,
                                        modules = installedModules,
                                        profiles = profiles,
                                        exportedAt = LocalDateTime.now()
                                            .format(
                                                DateTimeFormatter.ofPattern(
                                                    "yyyy-MM-dd HH:mm:ss",
                                                    Locale.GERMANY,
                                                ),
                                            ),
                                    )
                                    fileNotice = 0
                                    exportLauncher.launch(settingsExportFileName())
                                },
                                modifier = Modifier.fillMaxWidth().height(50.dp),
                                shape = RoundedCornerShape(16.dp),
                            ) {
                                Text(stringResource(R.string.settings_backup_export), fontSize = 15.sp)
                            }
                            Button(
                                onClick = {
                                    fileNotice = 0
                                    importLauncher.launch(arrayOf("*/*"))
                                },
                                modifier = Modifier.fillMaxWidth().height(50.dp),
                                shape = RoundedCornerShape(16.dp),
                            ) {
                                Text(stringResource(R.string.settings_backup_import), fontSize = 15.sp)
                            }
                        }
                        if (fileNotice != 0) {
                            Text(
                                text = stringResource(fileNotice),
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        Spacer(modifier = Modifier.height(24.dp))
                    }
                }

                SettingsDestination.ABOUT -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        SettingsDetailCard {
                            Text(
                                text = stringResource(R.string.settings_about_title),
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = stringResource(R.string.settings_about_subtitle),
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = stringResource(R.string.settings_about_version, versionName),
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = stringResource(R.string.settings_about_github_sub),
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }

                        SettingsDetailCard {
                            Text(
                                text = stringResource(R.string.settings_about_credits_title),
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = stringResource(R.string.settings_about_credits),
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }

                        SettingsDetailCard {
                            Text(
                                text = stringResource(R.string.settings_about_license_title),
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = stringResource(R.string.settings_about_license),
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }

                        SettingsDetailCard {
                            Text(
                                text = stringResource(R.string.settings_about_permissions_title),
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = stringResource(R.string.settings_about_permissions),
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }

                        val githubUrl = stringResource(R.string.settings_about_github_sub)
                        // Wie in der Uebersicht: auch die einzelne Zeile auf der
                        // About-Seite bekommt ihre eigene Karte.
                        SettingsRowCard {
                            SettingsOverviewRow(
                                icon = Icons.Default.Info,
                                title = stringResource(R.string.settings_about_github),
                                subtitle = stringResource(R.string.settings_about_github_sub),
                                onClick = {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(githubUrl)))
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    // Bereichs-Reset: Bestaetigung vor dem Zuruecksetzen (AlertDialog wie im Bestand).
    resetArea?.let { area ->
        AlertDialog(
            onDismissRequest = { resetArea = null },
            title = {
                Text(stringResource(R.string.settings_reset_title, settingsAreaLabel(area)))
            },
            text = { Text(stringResource(R.string.settings_reset_text, settingsAreaLabel(area))) },
            confirmButton = {
                TextButton(
                    onClick = {
                        // Nur die Felder dieses Bereichs, sofort speichern.
                        onSettingsChange(resetSettingsArea(settings, area))
                        resetNotice = area
                        fileNotice = 0
                        resetArea = null
                    },
                ) { Text(stringResource(R.string.settings_reset)) }
            },
            dismissButton = {
                TextButton(onClick = { resetArea = null }) {
                    Text(stringResource(R.string.settings_reset_cancel))
                }
            },
        )
    }

    // G3: Import erst nach Bestaetigung uebernehmen (Profile bleiben aussen vor).
    pendingImport?.let { imported ->
        AlertDialog(
            onDismissRequest = { pendingImport = null },
            title = { Text(stringResource(R.string.settings_backup_import_title)) },
            text = { Text(stringResource(R.string.settings_backup_import_text)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        onSettingsChange(imported.settings)
                        onModulesChange(imported.modules)
                        fileNotice = R.string.settings_backup_import_done
                        pendingImport = null
                    },
                ) { Text(stringResource(R.string.settings_backup_import_apply)) }
            },
            dismissButton = {
                TextButton(onClick = { pendingImport = null }) {
                    Text(stringResource(R.string.settings_reset_cancel))
                }
            },
        )
    }

    // G3: Die Datei war keine Einstellungsdatei (oder nicht lesbar).
    importError?.let { text ->
        AlertDialog(
            onDismissRequest = { importError = null },
            title = { Text(stringResource(R.string.settings_backup_import)) },
            text = { Text(text) },
            confirmButton = {
                TextButton(onClick = { importError = null }) {
                    Text(stringResource(R.string.games_cancel))
                }
            },
        )
    }

}

@Composable
private fun SettingsOverview(
    active: Profile,
    busy: Boolean,
    settings: AppSettings,
    versionName: String,
    profiles: List<Profile>,
    modules: Set<String>,
    onOpenPage: (SettingsDestination) -> Unit,
    onOpenPlugins: () -> Unit,
    onTestConnection: () -> Unit,
    onSettingsChange: (AppSettings) -> Unit,
    onModulesChange: (Set<String>) -> Unit,
    onBack: () -> Unit,
) {
    // G1: Suchbegriff; gefiltert wird mit der reinen Funktion aus Settings.kt.
    var query by remember { mutableStateOf("") }
    val context = LocalContext.current

    // G1: Die Bereiche mit ihren Eintraegen. Gesucht wird in Titel, Untertitel
    // und Bereichsname (reine Funktion `searchSettings` in Settings.kt).
    val connectionSection = stringResource(R.string.settings_section_connection)
    val appearanceSection = stringResource(R.string.settings_section_appearance)
    val controlSection = stringResource(R.string.settings_section_control)
    val pluginsSection = stringResource(R.string.settings_section_plugins)
    val historySection = stringResource(R.string.settings_section_history)
    val dataSection = stringResource(R.string.settings_section_data)
    val aboutSection = stringResource(R.string.settings_section_about)

    fun searchEntry(key: String, title: String, subtitle: String, section: String) =
        SettingsSearchEntry(key = key, title = title, subtitle = subtitle, section = section)

    val profilesSubtitle = if (active.isComplete) {
        active.name + "  ·  " + active.host + ":" + active.port
    } else {
        active.name + "  ·  " + stringResource(R.string.settings_profiles_not_setup)
    }

    // Bereich (fuer das Zuruecksetzen) plus seine Eintraege. `null` = Bereich
    // ohne eigenen Reset-Knopf (Verbindung, Daten, Ueber die App).
    val sections: List<Pair<SettingsArea?, SettingsSearchSection>> = listOf(
        null to SettingsSearchSection(
            title = connectionSection,
            entries = listOf(
                searchEntry(
                    "profiles",
                    stringResource(R.string.settings_profiles),
                    profilesSubtitle,
                    connectionSection,
                ),
                searchEntry(
                    "test_connection",
                    stringResource(R.string.settings_test_connection),
                    stringResource(R.string.settings_test_connection_sub),
                    connectionSection,
                ),
            ),
        ),
        SettingsArea.APPEARANCE to SettingsSearchSection(
            title = appearanceSection,
            entries = listOf(
                searchEntry(
                    "appearance",
                    stringResource(R.string.settings_appearance),
                    themeModeLabel(settings.themeMode),
                    appearanceSection,
                ),
                searchEntry(
                    "palette",
                    stringResource(R.string.settings_palette),
                    paletteModeLabel(settings.paletteMode),
                    appearanceSection,
                ),
                searchEntry(
                    "refresh",
                    stringResource(R.string.settings_refresh),
                    stringResource(R.string.settings_refresh_value, settings.refreshSeconds),
                    appearanceSection,
                ),
            ),
        ),
        SettingsArea.CONTROL to SettingsSearchSection(
            title = controlSection,
            entries = listOf(
                searchEntry(
                    "online_card",
                    stringResource(R.string.settings_online_card),
                    if (settings.onlineCard) {
                        stringResource(R.string.settings_online_card_on)
                    } else {
                        stringResource(R.string.settings_online_card_off)
                    },
                    controlSection,
                ),
                searchEntry(
                    "mini_auto_start",
                    stringResource(R.string.settings_mini_auto_start),
                    if (settings.miniAutoStart) {
                        stringResource(R.string.settings_mini_auto_start_on)
                    } else {
                        stringResource(R.string.settings_mini_auto_start_off)
                    },
                    controlSection,
                ),
                searchEntry(
                    "live_card",
                    "Live-Karte",
                    "Statusleisten-Benachrichtigung",
                    controlSection,
                ),
            ),
        ),
        SettingsArea.PLUGINS to SettingsSearchSection(
            title = pluginsSection,
            entries = listOf(
                searchEntry(
                    "plugins",
                    "Plugins",
                    "Plugin-Verwaltung",
                    pluginsSection,
                ),
            ),
        ),
        SettingsArea.HISTORY to SettingsSearchSection(
            title = historySection,
            entries = listOf(
                searchEntry(
                    "history",
                    stringResource(R.string.settings_history),
                    stringResource(R.string.settings_history_value, settings.historyLines),
                    historySection,
                ),
            ),
        ),
        null to SettingsSearchSection(
            title = dataSection,
            entries = listOf(
                searchEntry("data_export", "Export", "Einstellungen exportieren", dataSection),
                searchEntry("data_import", "Import", "Einstellungen importieren", dataSection),
                searchEntry("data_reset", "Zuruecksetzen", "Alle Einstellungen zuruecksetzen", dataSection),
            ),
        ),
        null to SettingsSearchSection(
            title = aboutSection,
            entries = listOf(
                searchEntry(
                    "about",
                    stringResource(R.string.settings_about),
                    "Version " + versionName,
                    aboutSection,
                ),
                searchEntry(
                    "updates",
                    stringResource(R.string.settings_updates),
                    "GitHub Releases · PC Steuerung " + versionName,
                    aboutSection,
                ),
            ),
        ),
    )

    val visible = searchSettings(sections.map { it.second }, query)
    // Bereich eines sichtbaren Abschnitts (fuer den Reset-Knopf).
    val resetTargets = sections.associate { (area, section) -> section.title to area }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 24.dp),
    ) {
        // Eine Titelquelle (Morphe-Vorbild): Zurueck-Pfeil + grosser Titel.
        // Kompakt: 24sp Titel, schmalere Raender.
        // Der fruehere ActionPage-Rahmen ist weg; die Insets liefert bereits
        // der aeussere Scaffold in AppRoot.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 8.dp, end = 16.dp, top = 6.dp, bottom = 0.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.action_back),
                )
            }
            Text(
                text = stringResource(R.string.settings_title),
                modifier = Modifier.padding(start = 4.dp),
                fontSize = 24.sp,
                lineHeight = 30.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground,
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp)
                .padding(top = 10.dp),
            // 6dp zwischen den Kindern: zusammen mit dem 10dp-Oberrand des
            // Gruppen-Labels ergibt sich zwischen Gruppen 16dp Luft.
            verticalArrangement = Arrangement.spacedBy(UiTokens.GapCompact),
        ) {
            // Hero wie im Entwurf: aktives Profil gross, mit direktem Weg zu
            // Profilbearbeitung und Verbindungstest.
            val heroColors = MaterialTheme.colorScheme
            ExpressiveFeature(color = heroColors.primaryContainer, contentColor = heroColors.onPrimaryContainer) {
                Text("Aktives Profil", style = MaterialTheme.typography.bodySmall)
                Text(
                    text = active.name,
                    style = MaterialTheme.typography.headlineLarge,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = if (active.isComplete) "${active.host}:${active.port}" else stringResource(R.string.settings_profiles_not_setup),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = { onOpenPage(SettingsDestination.PROFILE) },
                        modifier = Modifier.weight(1f).heightIn(min = 50.dp),
                        shape = RoundedCornerShape(24.dp),
                    ) { Text(stringResource(R.string.settings_profiles)) }
                    FilledTonalButton(
                        onClick = onTestConnection,
                        enabled = !busy,
                        modifier = Modifier.weight(1f).heightIn(min = 50.dp),
                        shape = RoundedCornerShape(24.dp),
                    ) {
                        if (busy) {
                            LoadingIndicator(modifier = Modifier.size(24.dp))
                        } else {
                            Text(stringResource(R.string.settings_test_connection))
                        }
                    }
                }
            }

            // G1: Suchfeld ueber den Bereichen. Filtert Titel, Untertitel, Bereich.
            // Kompakte Pill (48dp) mit Platzhalter; dezente Standardkontur in
            // allen Paletten, damit sich das Feld ohne Polygon-Kontur abhebt.
            val searchShape = RoundedCornerShape(UiTokens.RadiusStandard)
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
                shape = searchShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.22f)),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        // Ganze 48dp-Pille antippen: Textfeld fuellt die Hoehe der Zeile.
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        singleLine = true,
                        textStyle = TextStyle(
                            fontSize = 14.sp,
                            color = MaterialTheme.colorScheme.onSurface,
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        decorationBox = { innerTextField ->
                            Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                if (query.isEmpty()) {
                                    Text(
                                        text = stringResource(R.string.settings_search),
                                        fontSize = 14.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                innerTextField()
                            }
                        },
                    )
                    if (query.isNotEmpty()) {
                        IconButton(
                            onClick = { query = "" },
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = stringResource(R.string.settings_search_clear),
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }

            if (visible.isEmpty()) {
                Text(
                    text = stringResource(R.string.settings_search_empty),
                    fontSize = 14.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            visible.forEach { section ->
                val area = resetTargets[section.title]
                // Gruppen-Header mit kleinem Symbol. Zuordnung ueber den Bereichsnamen
                // (nicht ueber die Trefferliste, damit die Suche das Symbol nicht aendert).
                val sectionIcon = when (section.title) {
                    connectionSection -> Icons.Default.Settings
                    appearanceSection -> Icons.Default.Star
                    controlSection -> Icons.Default.Build
                    pluginsSection -> Icons.Default.ShoppingCart
                    historySection -> Icons.AutoMirrored.Filled.List
                    dataSection -> Icons.Default.Refresh
                    aboutSection -> Icons.Default.Info
                    else -> Icons.Default.Settings
                }
                SettingsSectionLabel(text = section.title, icon = sectionIcon)
                // Morphe-Look: jede Zeile ist eine eigene abgerundete Karte.
                // Die fruehere gemeinsame Gruppe mit Trennlinien entfaellt hier;
                // SettingsGroup bleibt fuer die Plugins-Detailseite bestehen.
                Column(verticalArrangement = Arrangement.spacedBy(UiTokens.GapCompact)) {
                    section.entries.forEach { item ->
                        SettingsRowCard {
                            when (item.key) {
                                "profiles" -> SettingsOverviewRow(
                                    icon = Icons.Default.Settings,
                                    title = item.title,
                                    subtitle = item.subtitle,
                                    onClick = { onOpenPage(SettingsDestination.PROFILE) },
                                )

                                "test_connection" -> SettingsOverviewRow(
                                    icon = Icons.Default.Refresh,
                                    title = item.title,
                                    subtitle = item.subtitle,
                                    enabled = !busy,
                                    onClick = onTestConnection,
                                    trailing = if (busy) {
                                        {
                                            LoadingIndicator(
                                                modifier = Modifier.size(24.dp),
                                                                                            )
                                        }
                                    } else {
                                        null
                                    },
                                )

                                "appearance", "palette", "refresh" -> SettingsOverviewRow(
                                    icon = if (item.key == "appearance" || item.key == "palette") {
                                        Icons.Default.Star
                                    } else {
                                        Icons.Default.Refresh
                                    },
                                    title = item.title,
                                    subtitle = item.subtitle,
                                    onClick = { onOpenPage(SettingsDestination.APPEARANCE) },
                                )

                                "online_card" -> SettingsSwitchRow(
                                    icon = Icons.Default.Build,
                                    title = item.title,
                                    subtitle = item.subtitle,
                                    checked = settings.onlineCard,
                                    enabled = true,
                                    onCheckedChange = {
                                        onSettingsChange(settings.copy(onlineCard = it))
                                    },
                                )

                                "mini_auto_start" -> SettingsSwitchRow(
                                    icon = Icons.Default.PlayArrow,
                                    title = item.title,
                                    subtitle = item.subtitle,
                                    checked = settings.miniAutoStart,
                                    enabled = true,
                                    onCheckedChange = {
                                        onSettingsChange(settings.copy(miniAutoStart = it))
                                    },
                                )

                                "live_card" -> SettingsOverviewRow(
                                    icon = Icons.Default.PlayArrow,
                                    title = item.title,
                                    subtitle = item.subtitle,
                                    onClick = { onOpenPage(SettingsDestination.LIVE_CARD) },
                                )

                                "history" -> SettingsOverviewRow(
                                    icon = Icons.AutoMirrored.Filled.List,
                                    title = item.title,
                                    subtitle = item.subtitle,
                                    onClick = { onOpenPage(SettingsDestination.HISTORY) },
                                )

                                "about" -> SettingsOverviewRow(
                                    icon = Icons.Default.Info,
                                    title = item.title,
                                    subtitle = item.subtitle,
                                    onClick = { onOpenPage(SettingsDestination.ABOUT) },
                                )

                                // AppUpdaterPanel hat weder Surface noch Padding (nur
                                // eine Spalte) -> eigene Karte mit 12dp Innenabstand.
                                "updates" -> Box(modifier = Modifier.padding(12.dp)) {
                                    AppUpdaterPanel(
                                        versionName = versionName,
                                        settings = settings,
                                        onSettingsChange = onSettingsChange,
                                    )
                                }

                                "plugins" -> SettingsOverviewRow(
                                    icon = Icons.Default.Build,
                                    title = item.title,
                                    subtitle = item.subtitle,
                                    onClick = onOpenPlugins,
                                )

                                "data_export", "data_import" -> SettingsOverviewRow(
                                    icon = Icons.Default.Build,
                                    title = item.title,
                                    subtitle = item.subtitle,
                                    onClick = { onOpenPage(SettingsDestination.BACKUP) },
                                )

                                "data_reset" -> SettingsOverviewRow(
                                    icon = Icons.Default.Build,
                                    title = item.title,
                                    subtitle = item.subtitle,
                                    onClick = { onOpenPage(SettingsDestination.RESET) },
                                )

                                else -> Unit
                            }
                        }
                    }
                }
            }
        }
    }

}

@Composable
private fun SettingsPageHeader(
    title: String,
    subtitle: String,
    onBack: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 8.dp, end = 16.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = stringResource(R.string.action_back),
            )
        }
        Column(modifier = Modifier.padding(start = 6.dp)) {
            Text(
                text = title,
                fontSize = 22.sp,
                lineHeight = 27.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Text(
                text = subtitle,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Kleiner Gruppen-Header ueber einer Kartenliste: Symbol + Versalien-Text. */
@Composable
private fun SettingsSectionLabel(text: String, icon: ImageVector) {
    // Abstand zur vorherigen Gruppe: 10dp Oberrand plus 6dp Column-Abstand
    // (GapCompact) = 16dp. Das Symbol bleibt dezent in onSurfaceVariant.
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 6.dp, end = 4.dp, top = UiTokens.GapRegular, bottom = 0.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp),
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = text,
            fontSize = 18.sp,
            lineHeight = 24.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun SettingsGroup(content: @Composable ColumnScope.() -> Unit) {
    // Material 3 Expressive: grosse Rundung, Flaeche ohne Kontur.
    val shape = RoundedCornerShape(30.dp)
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(content = content)
    }
}

/**
 * Eine einzelne Einstellungszeile als eigene abgerundete Flaeche (16dp, ohne
 * Kontur). Nur in der Uebersicht verwenden: die Zeilen selbst
 * (SettingsOverviewRow/SettingsSwitchRow) bleiben nackte Zeilen, damit sie in
 * Detailseiten weiter in SettingsGroup/SettingsDetailCard passen.
 */
@Composable
private fun SettingsRowCard(content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(26.dp)
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        content = content,
    )
}

@Composable
private fun SettingsDetailCard(content: @Composable ColumnScope.() -> Unit) {
    // Material 3 Expressive: grosse Rundung, Flaeche ohne Kontur.
    val shape = RoundedCornerShape(30.dp)
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(UiTokens.GapRegular),
            content = content,
        )
    }
}

@Composable
private fun SettingsOverviewRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    trailing: (@Composable () -> Unit)? = null,
    /** false fuer reine Aktionen (Export/Import): kein Pfeil nach rechts. */
    showChevron: Boolean = true,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(24.dp),
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = 14.sp,
                lineHeight = 19.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(modifier = Modifier.height(1.dp))
            Text(
                text = subtitle,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        if (trailing != null) {
            trailing()
        } else if (showChevron) {
            Text(
                text = "›",
                fontSize = 22.sp,
                lineHeight = 22.sp,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

/** Deutscher Name eines Einstellungs-Bereichs (Dialog und Rueckmeldung). */
@Composable
private fun settingsAreaLabel(area: SettingsArea): String = when (area) {
    SettingsArea.APPEARANCE -> stringResource(R.string.settings_area_appearance)
    SettingsArea.CONTROL -> stringResource(R.string.settings_area_control)
    SettingsArea.HISTORY -> stringResource(R.string.settings_area_history)
    SettingsArea.PLUGINS -> stringResource(R.string.settings_area_plugins)
    SettingsArea.LIVE_CARD -> stringResource(R.string.settings_area_live_card)
    SettingsArea.UPDATES -> "Updates"
}

@Composable
private fun SettingsGroupDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(horizontal = 16.dp),
        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.16f),
    )
}

@Composable
private fun SettingsSwitchRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    /** In Detailkarten 0dp, weil die Karte bereits 14dp Innenabstand mitbringt. */
    horizontalPadding: Dp = 14.dp,
) {
    // Die ganze Zeile schaltet (kompakt, mind. 56dp hoch) und traegt die Switch-Rolle
    // fuer TalkBack. Der Switch ist nur noch Optik (onCheckedChange = null),
    // damit ein Tipp auf den Schalter nicht doppelt umschaltet.
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = onCheckedChange,
            )
            .padding(horizontal = horizontalPadding, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(24.dp),
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = 14.sp,
                lineHeight = 19.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (subtitle.isNotEmpty()) {
                Spacer(modifier = Modifier.height(1.dp))
                Text(
                    text = subtitle,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(modifier = Modifier.width(8.dp))
        // onCheckedChange = null: Der Klick kommt von der Zeile (toggleable).
        Switch(
            checked = checked,
            onCheckedChange = null,
            enabled = enabled,
        )
    }
}

@Composable
private fun themeModeLabel(mode: ThemeMode): String = when (mode) {
    ThemeMode.SYSTEM -> "System"
    ThemeMode.LIGHT -> "Hell"
    ThemeMode.DARK -> "Dunkel"
}

@Composable
private fun paletteModeLabel(palette: PaletteMode): String = when (palette) {
    PaletteMode.MATERIAL_YOU -> stringResource(R.string.settings_palette_material_you)
    PaletteMode.ONE_UI -> stringResource(R.string.settings_palette_oneui)
    PaletteMode.POLYGON -> stringResource(R.string.settings_palette_polygon)
}

@Composable
private fun accentColorLabel(color: AccentColor): String = when (color) {
    AccentColor.PRIMARY -> stringResource(R.string.settings_accent_primary)
    AccentColor.SECONDARY -> stringResource(R.string.settings_accent_secondary)
    AccentColor.TERTIARY -> stringResource(R.string.settings_accent_tertiary)
    AccentColor.ERROR -> stringResource(R.string.settings_accent_error)
    AccentColor.SURFACE -> stringResource(R.string.settings_accent_surface)
}

// ---------------------------------------------------------------------------
// Kachel-Startbildschirm und Aktionsseiten
//
// Bewusst ein eigener, kleiner Navigations-State statt einer Bibliothek: die
// Startseite ist ein Kachel-Raster, jede Kachel oeffnet genau eine Aktionsseite
// (Zurueck-Pfeil im TopAppBar, System-Zurueck ueber BackHandler).
// ---------------------------------------------------------------------------

/** Ziele der App: die Startseite plus je eine Aktionsseite pro Kachel. */
sealed interface Route {
    data object Home : Route
    data object More : Route
    data object Control : Route

    /** Systemwerte (CPU, RAM, GPU, Netzwerk, Datentraeger, Luefter, Temperaturen). */
    data object Sensors : Route
    data object Steam : Route
    data object Plugins : Route

    /** Detailseite eines Plugins (Zustand, Start/Stop, Entfernen, Ausgabe). */
    data class PluginDetail(val id: String) : Route

    /** Spiel-Optimierung: Spiele-Liste und Konfiguration (`GET /games`). */
    data object GameOptimization : Route
    data object Market : Route

    /** Detailseite eines Markt-Moduls (Status, freigeschaltete Funktion, Aktion). */
    data class ModuleDetail(val id: String) : Route
    data object Routines : Route
    data object History : Route
    data object Energy : Route
    data object Warnings : Route

    /** Wake & Login: Auto-Login fuer den naechsten Start vormerken (ADR-002). */
    data object WakeLogin : Route

    /** Chat: nur lesende Live-Ansicht der DSH-Unterhaltung auf dem PC. */
    data object Chat : Route
    data object Settings : Route
}

/**
 * Ziel der Zurueck-Taste: Detailseiten fuehren zu ihrer Uebersicht zurueck,
 * alle anderen Aktionsseiten zur Kachel-Startseite.
 */
private fun backTarget(route: Route): Route = when (route) {
    is Route.PluginDetail -> Route.Plugins
    Route.GameOptimization -> Route.Plugins
    is Route.ModuleDetail -> Route.Market
    Route.Chat -> Route.More
    Route.Home, Route.More, Route.Control, Route.Sensors -> Route.Home
    else -> Route.More
}

/** Gemeinsamer Rahmen einer Aktionsseite: runder Zurueck-Knopf, grosser Titel. */
@Composable
private fun ActionPage(
    title: String,
    subtitle: String? = null,
    onBack: () -> Unit,
    content: @Composable () -> Unit,
) {
    val polygonUi = LocalPolygonUi.current
    val colors = MaterialTheme.colorScheme
    val container = if (polygonUi) Color.Transparent else colors.background
    Scaffold(
        // Polygon: das Low-Poly-Muster scheint im Inhalt und oben durch.
        containerColor = container,
        contentColor = colors.onBackground,
        topBar = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(container)
                    .padding(start = 10.dp, end = 20.dp, top = 10.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Surface(
                    onClick = onBack,
                    shape = RoundedCornerShape(50),
                    color = colors.secondaryContainer,
                    contentColor = colors.onSecondaryContainer,
                    modifier = Modifier.size(46.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.action_back),
                        )
                    }
                }
                Column(Modifier.weight(1f).padding(start = 4.dp)) {
                    if (subtitle != null) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        text = title,
                        style = MaterialTheme.typography.headlineLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        },
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) { content() }
    }
}

/** Eine Kachel: Ziel, Titel, Kurzstatus, Symbol und optionaler Statuspunkt. */
private data class HomeTileSpec(
    val route: Route,
    val title: String,
    val status: String,
    val icon: ImageVector,
    val dotColor: Color? = null,
    val pulsing: Boolean = false,
    /** Optionaler Fortschritt 0..1 (z. B. laufender Steam-Download). */
    val progress: Float? = null,
)

/** Kachel im Raster: grosse Touch-Flaeche, Material-3-Farben, abgerundet. */
@Composable
private fun HomeTile(tile: HomeTileSpec, onClick: () -> Unit, index: Int = 0) {
    // Gestaffeltes Einfliegen beim Oeffnen der Startseite + sanftes Druecken.
    var appeared by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { appeared = true }
    // Kurz und knackig: die Kacheln sollen nicht spuerbar "nachlaufen".
    val appearDelay = (index * 16).coerceAtMost(96)
    val appear by animateFloatAsState(
        targetValue = if (appeared) 1f else 0f,
        animationSpec = tween(durationMillis = 160, delayMillis = appearDelay, easing = FastOutSlowInEasing),
        label = "tileAppear",
    )
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed) 0.97f else 1f,
        animationSpec = tween(durationMillis = 90, easing = FastOutSlowInEasing),
        label = "tilePress",
    )
    val polygonUi = LocalPolygonUi.current
    // Einheitlich 24dp in allen Paletten; im Polygon zusaetzlich feine Kontur.
    val tileShape = RoundedCornerShape(UiTokens.RadiusLarge)
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 132.dp)
            .graphicsLayer {
                scaleX = pressScale
                scaleY = pressScale
                alpha = appear
                translationY = (1f - appear) * 8.dp.toPx()
            }
            .clip(tileShape)
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                onClick = onClick,
            )
            .semantics { contentDescription = "${tile.title}: ${tile.status}" }
            .polygonCard(tileShape),
        shape = tileShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = if (polygonUi) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.10f)),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(UiTokens.GapMedium),
            verticalArrangement = Arrangement.spacedBy(UiTokens.GapCompact),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = tile.icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp),
                    )
                }
                Spacer(modifier = Modifier.weight(1f))
                if (tile.dotColor != null) {
                    StatusDot(color = tile.dotColor, pulsing = tile.pulsing)
                    Spacer(modifier = Modifier.width(2.dp))
                }
                // Dezenter Pfeil: macht das Oeffnen der Kachel klarer.
                Text(
                    text = "\u203a",
                    fontSize = 22.sp,
                    lineHeight = 22.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = tile.title,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = tile.status,
                fontSize = 12.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            tile.progress?.let { progress ->
                Spacer(modifier = Modifier.height(2.dp))
                LinearWavyProgressIndicator(
                    progress = { progress.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

/** Kleine Kennzahl-Pille im Status-/Aktionspanel der Startseite. */
/**
 * Status-/Aktionspanel oben auf der Startseite: PC-Status, Energieplan,
 * echte CPU/RAM-Werte und die wichtigsten Aktionen (Herunterfahren/Abbrechen
 * und Steuerung) auf einen Blick.
 */
@Composable
private fun HomeHeroPanel(
    state: AgentState,
    active: Profile,
    pendingLeft: Int,
    lastUpdated: String,
    busy: Boolean,
    onShutdown: () -> Unit,
    onAbort: () -> Unit,
    onWake: () -> Unit,
    onHibernate: () -> Unit,
    onOpenControl: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val planText = planLabelRes(state.plan).let { res ->
        if (res != -1) stringResource(res) else planLabel(state.plan)
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(topStart = 48.dp, topEnd = 48.dp, bottomEnd = 25.dp, bottomStart = 48.dp),
        color = colors.primaryContainer,
        contentColor = colors.onPrimaryContainer,
    ) {
        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatusDot(statusColor(state.status), state.status == PcStatus.ONLINE)
                Text(statusLabel(state.status), style = MaterialTheme.typography.labelLarge)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(active.name, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Icon(ExpressiveIcons.Monitor, contentDescription = null, modifier = Modifier.size(65.dp).graphicsLayer { rotationZ = -8f }, tint = colors.onPrimaryContainer.copy(alpha = 0.30f))
            }
            if (state.status == PcStatus.ERROR) {
                Text(state.text, style = MaterialTheme.typography.bodyLarge)
            } else {
                Text(planText, style = MaterialTheme.typography.bodyLarge)
            }
            Text(stringResource(R.string.home_updated, lastUpdated), style = MaterialTheme.typography.bodySmall)
            if (pendingLeft > 0) {
                Text(stringResource(R.string.home_countdown, fmtDuration(pendingLeft)), style = MaterialTheme.typography.titleMedium)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = if (pendingLeft > 0) onAbort else if (state.status == PcStatus.OFFLINE) onWake else onShutdown,
                    enabled = !busy && (state.status == PcStatus.ONLINE || state.status == PcStatus.OFFLINE),
                    modifier = Modifier.weight(1f).heightIn(min = 52.dp),
                    shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp, bottomStart = 16.dp, bottomEnd = 16.dp),
                ) {
                    Text(stringResource(when {
                        pendingLeft > 0 -> R.string.home_hero_abort
                        state.status == PcStatus.OFFLINE -> R.string.home_wake
                        else -> R.string.home_hero_shutdown
                    }), textAlign = TextAlign.Center)
                }
                FilledTonalButton(
                    onClick = if (state.status == PcStatus.ONLINE) onHibernate else onOpenControl,
                    enabled = !busy,
                    modifier = Modifier.weight(1f).heightIn(min = 52.dp),
                    shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp, bottomStart = 16.dp, bottomEnd = 16.dp),
                ) {
                    Text(stringResource(if (state.status == PcStatus.ONLINE) R.string.hibernate_label else R.string.nav_control), textAlign = TextAlign.Center)
                }
            }
        }
    }
}

@Composable
private fun HomeMetrics(sensors: SensorsStatus?) {
    val colors = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(30.dp), color = colors.surfaceContainerHigh) {
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(stringResource(R.string.home_metrics), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                listOf("CPU" to sensors?.cpu?.percent, "RAM" to sensors?.ram?.percent).forEach { (label, percent) ->
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        Text(label, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                        Text(sensorPercentText(percent), style = if (percent == null) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                        if (percent != null) LinearWavyProgressIndicator(
                            progress = { (percent / 100).toFloat().coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ExpressiveToolRow(tile: HomeTileSpec, first: Boolean, last: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val top = if (first) 24.dp else 8.dp
    val bottom = if (last) 24.dp else 8.dp
    Surface(onClick = onClick, color = colors.surfaceContainerHigh,
        shape = RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 74.dp).padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Surface(shape = RoundedCornerShape(50), color = colors.secondaryContainer, contentColor = colors.onSecondaryContainer) {
                Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { Icon(tile.icon, contentDescription = null) }
            }
            Column(Modifier.weight(1f)) {
                Text(tile.title, style = MaterialTheme.typography.titleMedium)
                Text(tile.status, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            tile.dotColor?.let { StatusDot(it, tile.pulsing) }
            Text("›", style = MaterialTheme.typography.headlineSmall, color = colors.onSurfaceVariant)
        }
    }
}

/**
 * Startseite: 2-Spalten-Raster mit Kurzstatus je Kachel. Die Inhalte selbst
 * liegen auf den Aktionsseiten; hier bleibt bewusst nur der Ueberblick.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HomeScreen(
    more: Boolean,
    expressive: Boolean,
    onWake: () -> Unit,
    onHibernate: () -> Unit,
    active: Profile,
    state: AgentState,
    busy: Boolean,
    pendingLeft: Int,
    lastUpdated: String,
    refreshSeconds: Int,
    refreshing: Boolean,
    plugins: List<PluginInfo>,
    installedModules: Set<String>,
    moduleCount: Int,
    routines: List<RoutineInfo>,
    events: List<AgentEvent>,
    warnings: WarningsStatus?,
    autoLogon: AutoLogonStatus?,
    steam: SteamStatus?,
    steamLoading: Boolean,
    sensors: SensorsStatus?,
    games: List<GameEntry>,
    mini: MiniStatus? = null,
    tileColumns: Int,
    onRefresh: () -> Unit,
    onShutdown: () -> Unit,
    onAbort: () -> Unit,
    onOpen: (Route) -> Unit,
) {
    val runningPlugins = plugins.count { it.running }
    val pluginStatus = when {
        plugins.isEmpty() -> stringResource(R.string.tile_no_plugins)
        runningPlugins > 0 ->
            stringResource(R.string.tile_plugins_active, plugins.size, runningPlugins)
        else -> stringResource(R.string.tile_plugins_count, plugins.size)
    }
    val marketStatus = if (moduleCount <= 0) {
        stringResource(R.string.plugins_empty)
    } else {
        stringResource(R.string.tile_modules_installed, installedModules.size, moduleCount)
    }
    val steamStatus = when {
        steam == null && steamLoading -> stringResource(R.string.tile_steam_checking)
        steam == null -> stringResource(R.string.tile_steam_unavailable)
        steam.downloading && steam.appName.isNotBlank() ->
            stringResource(R.string.tile_steam_downloading, steam.appName)
        steam.downloading -> stringResource(R.string.tile_steam_download_count, steam.downloads.size)
        !steam.detected -> stringResource(R.string.tile_steam_not_detected)
        else -> stringResource(R.string.tile_steam_no_downloads)
    }
    val routineStatus = if (routines.isEmpty()) {
        stringResource(R.string.tile_no_routines)
    } else {
        stringResource(R.string.tile_routines_count, routines.size)
    }
    val historyStatus = events.firstOrNull()
        ?.let { listOf(it.action, it.time).filter(String::isNotBlank).joinToString(" · ") }
        ?.takeIf { it.isNotBlank() }
        ?: stringResource(R.string.tile_no_events)
    // Kurzstatus der Systemwerte-Kachel: nur echte Messwerte zeigen, sonst
    // "Nicht verfügbar" (kein Platzhalter, keine 0 %).
    val sensorsStatus = if (sensors == null ||
        (sensors.cpu.percent == null && sensors.ram.percent == null)
    ) {
        stringResource(R.string.sensors_unavailable)
    } else {
        stringResource(
            R.string.tile_sensors_status,
            sensorPercentText(sensors.cpu.percent),
            sensorPercentText(sensors.ram.percent),
        )
    }

    val tiles = listOf(
        // Steuerung hat keine eigene Kachel mehr: das Status-/Aktionspanel oben
        // zeigt Status/Energieplan/CPU/RAM und oeffnet die Seite ueber "Steuerung".
        // Wake & Login: Kurzstatus aus dem zuletzt gelesenen Registry-Stand.
        HomeTileSpec(
            route = Route.WakeLogin,
            title = stringResource(R.string.tile_wake_login),
            status = if (autoLogon?.enabled == true) {
                stringResource(
                    R.string.tile_wake_login_armed,
                    autoLogon.user.ifBlank { active.name },
                )
            } else {
                stringResource(R.string.tile_wake_login_off)
            },
            icon = ExpressiveIcons.Key,
            dotColor = if (autoLogon?.enabled == true) statusColor(PcStatus.ONLINE) else null,
        ),
        // Chat: nur lesende Live-Ansicht; die Kachel selbst fragt nichts ab.
        HomeTileSpec(
            route = Route.Chat,
            title = stringResource(R.string.chat_title),
            status = stringResource(R.string.tile_chat_status),
            icon = ExpressiveIcons.Chat,
        ),
        // Systemwerte: Icons.Default.Memory liegt nur in material-icons-extended,
        // das die App bewusst nicht einbindet - daher das vorhandene Info-Symbol.
        HomeTileSpec(
            route = Route.Sensors,
            title = stringResource(R.string.tile_sensors),
            status = sensorsStatus,
            icon = ExpressiveIcons.Activity,
        ),
        HomeTileSpec(
            route = Route.Steam,
            title = stringResource(R.string.tile_steam),
            status = steamStatus,
            icon = ExpressiveIcons.Download,
            dotColor = if (steam?.downloading == true) statusColor(PcStatus.ONLINE) else null,
            pulsing = steam?.downloading == true,
        ),
        HomeTileSpec(
            route = Route.GameOptimization,
            title = stringResource(R.string.tile_games),
            status = stringResource(R.string.tile_games_status, games.size),
            icon = ExpressiveIcons.Game,
        ),
        HomeTileSpec(
            route = Route.Energy,
            title = stringResource(R.string.tile_energy),
            status = planLabelRes(state.plan).let { if (it == -1) planLabel(state.plan) else stringResource(it) },
            icon = ExpressiveIcons.Energy,
        ),
        HomeTileSpec(
            route = Route.Routines,
            title = stringResource(R.string.tile_routines),
            status = routineStatus,
            icon = ExpressiveIcons.Clock,
            dotColor = if (routines.isNotEmpty()) MaterialTheme.colorScheme.primary else null,
        ),
        HomeTileSpec(
            route = Route.Plugins,
            title = stringResource(R.string.tile_plugins),
            status = pluginStatus,
            icon = ExpressiveIcons.Grid,
            dotColor = if (runningPlugins > 0) statusColor(PcStatus.ONLINE) else null,
            pulsing = runningPlugins > 0,
        ),
        HomeTileSpec(
            route = Route.Warnings,
            title = stringResource(R.string.page_warnings_title),
            status = when {
                warnings == null -> stringResource(R.string.warnings_unavailable)
                warnings?.isEmpty == true -> stringResource(R.string.warnings_no_rules)
                warnings?.active?.isNotEmpty() == true -> stringResource(R.string.warnings_active_count, warnings?.active?.size ?: 0)
                else -> stringResource(R.string.warnings_ok)
            },
            icon = Icons.Default.Warning,
            dotColor = if (warnings?.active?.isNotEmpty() == true) statusColor(PcStatus.ERROR) else null,
            pulsing = warnings?.active?.isNotEmpty() == true,
        ),
        HomeTileSpec(
            route = Route.Market,
            title = stringResource(R.string.tile_market),
            status = marketStatus,
            icon = ExpressiveIcons.Download,
        ),
        HomeTileSpec(
            route = Route.History,
            title = stringResource(R.string.tile_history),
            status = historyStatus,
            icon = Icons.AutoMirrored.Filled.List,
        ),
        HomeTileSpec(
            route = Route.Settings,
            title = stringResource(R.string.tile_settings),
            status = active.name,
            icon = Icons.Default.Settings,
        ),
    )

    val orderedTiles = listOf(Route.Sensors, Route.Energy, Route.Routines, Route.Steam, Route.Plugins,
        Route.Market, Route.GameOptimization, Route.Warnings, Route.WakeLogin, Route.History, Route.Chat, Route.Settings)
        .mapNotNull { target -> tiles.firstOrNull { it.route == target } }
    val visibleTiles = if (more || !expressive) orderedTiles else orderedTiles.drop(1).take(4)
    val pullState = rememberPullToRefreshState()
    PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = onRefresh,
        state = pullState,
        indicator = {
            PullToRefreshDefaults.LoadingIndicator(
                state = pullState,
                isRefreshing = refreshing,
                modifier = Modifier.align(Alignment.TopCenter),
            )
        },
        modifier = Modifier.fillMaxSize(),
    ) {
        Box(Modifier.fillMaxSize()) {
            LazyVerticalGrid(
                columns = GridCells.Fixed(if (expressive) 1 else tileColumns.coerceIn(2, 3)),
                modifier = Modifier.fillMaxHeight().widthIn(max = 720.dp).align(Alignment.TopCenter),
                contentPadding = PaddingValues(horizontal = 22.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(if (expressive) 4.dp else 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(bottom = 6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(if (more) R.string.nav_more else R.string.app_name), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                            IconButton(onClick = onRefresh, enabled = !busy && !refreshing) {
                                // Waehrend des Aktualisierens dreht der Knopf einen
                                // unbestimmten Indikator statt des Aktualisieren-Symbols.
                                if (refreshing) {
                                    LoadingIndicator(modifier = Modifier.size(24.dp))
                                } else {
                                    Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.home_refresh))
                                }
                            }
                        }
                        if (!more) {
                            Text(stringResource(R.string.home_title), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
                            Text(stringResource(R.string.home_subtitle), color = MaterialTheme.colorScheme.onSurfaceVariant)
                            HomeHeroPanel(state, active, pendingLeft, lastUpdated, busy, onShutdown, onAbort, onWake, onHibernate) { onOpen(Route.Control) }
                            HomeMetrics(sensors.takeIf { state.status == PcStatus.ONLINE })
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(stringResource(R.string.home_tools), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                                TextButton(onClick = { onOpen(Route.More) }) { Text(stringResource(R.string.home_all_tools)) }
                            }
                        }
                    }
                }
                itemsIndexed(visibleTiles) { index, tile ->
                    if (expressive) ExpressiveToolRow(tile, index == 0, index == visibleTiles.lastIndex) { onOpen(tile.route) }
                    else HomeTile(tile, { onOpen(tile.route) }, index)
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Aktionsseite Systemwerte (`GET /sensors`)
//
// Sieben Unterkacheln in zwei Spalten. Jeder Block kann einzeln fehlen:
// dann steht dort "Nicht verfuegbar" (Text aus strings.xml), niemals eine 0.
// ---------------------------------------------------------------------------

/** Prozentwert als Text fuer Kachel und Seite; null = "Nicht verfuegbar". */
@Composable
private fun sensorPercentText(value: Double?): String = if (value == null) {
    stringResource(R.string.sensors_unavailable)
} else {
    stringResource(R.string.sensors_percent_value, fmtSensorPercent(value))
}

/** Groesse in MB mit Einheit aus der Ressourcendatei. */
@Composable
private fun sensorMbText(value: Long): String =
    stringResource(R.string.sensors_mb_value, fmtSensorMb(value))

/** Groesse in GB mit Einheit aus der Ressourcendatei. */
@Composable
private fun sensorGbText(value: Double): String =
    stringResource(R.string.sensors_gb_value, fmtSensorGb(value))

/** Durchsatz als Mbit/s mit Einheit aus der Ressourcendatei. */
@Composable
private fun sensorRateText(bytesPerSecond: Double): String =
    stringResource(R.string.sensors_rate_value, fmtSensorRate(bytesPerSecond))

/** Eine Unterkachel im Raster: Titel klein oben, Messwert darunter. */
@Composable
private fun SensorTile(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val polygonUi = LocalPolygonUi.current
    // Material 3 Expressive: grosse Rundung, Papierflaeche ohne Kontur.
    val shape = RoundedCornerShape(if (polygonUi) 24.dp else 30.dp)
    Surface(
        modifier = modifier.fillMaxWidth().polygonCard(shape),
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = title,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            content()
        }
    }
}

/** Grosser Messwert einer Unterkachel (grau, wenn kein Wert vorliegt). */
@Composable
private fun SensorValue(text: String, available: Boolean = true) {
    Text(
        text = text,
        fontSize = 27.sp,
        fontWeight = FontWeight.Bold,
        color = if (available) {
            MaterialTheme.colorScheme.onSurface
        } else {
            MaterialTheme.colorScheme.outline
        },
    )
}

/** Kleine Zusatzzeile (Einheit, Kerne, Name) einer Unterkachel. */
@Composable
private fun SensorDetail(text: String) {
    Text(
        text = text,
        fontSize = 11.sp,
        lineHeight = 15.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** Duenner Fortschrittsbalken; ohne Prozentwert bleibt er weg. */
@Composable
private fun SensorBar(percent: Double?) {
    if (percent == null) return
    LinearWavyProgressIndicator(
        progress = { (percent / 100.0).toFloat().coerceIn(0f, 1f) },
        modifier = Modifier.fillMaxWidth(),
    )
}

/** "Nicht verfuegbar" plus optionaler Grund des Agenten. */
@Composable
private fun SensorUnavailable(reason: String = "") {
    SensorValue(stringResource(R.string.sensors_unavailable), available = false)
    if (reason.isNotBlank()) SensorDetail(reason)
}

/** Zwei Unterkacheln nebeneinander, gleich hoch. */
@Composable
private fun SensorRow(content: @Composable RowScope.() -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}

/**
 * Inhalt der Systemwerte-Seite. [status] ist null, solange noch nichts geladen
 * wurde; ein leerer Status (Agent ohne `/sensors`, 404) zeigt nur den Hinweis.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SensorsPage(
    status: SensorsStatus?,
    refreshing: Boolean,
    onRefresh: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val pullState = rememberPullToRefreshState()
    PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = onRefresh,
        state = pullState,
        indicator = {
            PullToRefreshDefaults.LoadingIndicator(
                state = pullState,
                isRefreshing = refreshing,
                modifier = Modifier.align(Alignment.TopCenter),
            )
        },
        modifier = Modifier.fillMaxSize(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            when {
                status == null -> ExpressiveBox {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        LoadingIndicator(modifier = Modifier.size(24.dp))
                        Text(stringResource(R.string.sensors_loading), style = MaterialTheme.typography.bodyLarge)
                    }
                }

                status.isEmpty -> ExpressiveFeature(color = colors.errorContainer, contentColor = colors.onErrorContainer) {
                    Text(stringResource(R.string.sensors_unavailable), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text(stringResource(R.string.sensors_unavailable_hint), style = MaterialTheme.typography.bodyMedium)
                }

                else -> SensorTiles(status = status, refreshing = refreshing, onRefresh = onRefresh)
            }
        }
    }
}

/** Auslastung als grosse Farbflaeche oben; die uebrigen Messwerte als Karten darunter. */
@Composable
private fun SensorTiles(status: SensorsStatus, refreshing: Boolean, onRefresh: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    ExpressiveFeature {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Auslastung", style = MaterialTheme.typography.titleMedium)
                Text("CPU und Arbeitsspeicher · live", style = MaterialTheme.typography.bodySmall)
            }
            if (refreshing) {
                LoadingIndicator(modifier = Modifier.size(24.dp))
            } else {
                Surface(
                    onClick = onRefresh,
                    shape = RoundedCornerShape(50),
                    color = colors.surfaceContainerHigh,
                    contentColor = colors.onSurface,
                    modifier = Modifier.heightIn(min = 44.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Text(stringResource(R.string.sensors_refresh), style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            val cpu = status.cpu
            if (!cpu.available) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.sensors_tile_cpu), style = MaterialTheme.typography.bodySmall, color = colors.onSecondaryContainer.copy(alpha = 0.78f))
                    Text(stringResource(R.string.sensors_unavailable), style = MaterialTheme.typography.titleMedium)
                    if (cpu.reason.isNotBlank()) Text(cpu.reason, style = MaterialTheme.typography.bodySmall)
                }
            } else {
                ExpressiveMetric(
                    label = stringResource(R.string.sensors_tile_cpu),
                    value = sensorPercentText(cpu.percent),
                    percent = cpu.percent,
                    modifier = Modifier.weight(1f),
                )
            }
            val ram = status.ram
            if (!ram.available) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.sensors_tile_ram), style = MaterialTheme.typography.bodySmall, color = colors.onSecondaryContainer.copy(alpha = 0.78f))
                    Text(stringResource(R.string.sensors_unavailable), style = MaterialTheme.typography.titleMedium)
                    if (ram.reason.isNotBlank()) Text(ram.reason, style = MaterialTheme.typography.bodySmall)
                }
            } else {
                ExpressiveMetric(
                    label = stringResource(R.string.sensors_tile_ram),
                    value = sensorPercentText(ram.percent),
                    percent = ram.percent,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        Text(stringResource(R.string.sensors_hint), style = MaterialTheme.typography.bodySmall, color = colors.onSecondaryContainer.copy(alpha = 0.72f))
    }
    SensorRow {
        SensorGpuTile(status.gpu, Modifier.weight(1f))
        SensorNetworkTile(status.network, Modifier.weight(1f))
    }
    SensorTile(title = stringResource(R.string.sensors_tile_disks)) {
        if (status.disks.isEmpty()) {
            SensorUnavailable()
        } else {
            status.disks.forEach { disk ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = disk.name,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    SensorValue(
                        text = if (disk.percent == null) {
                            stringResource(R.string.sensors_unavailable)
                        } else {
                            stringResource(
                                R.string.sensors_percent_value,
                                fmtSensorPercent(disk.percent),
                            )
                        },
                        available = disk.percent != null,
                    )
                }
                if (disk.freeGb != null && disk.totalGb != null) {
                    SensorDetail(
                        stringResource(
                            R.string.sensors_disk_free,
                            sensorGbText(disk.freeGb),
                            sensorGbText(disk.totalGb),
                        )
                    )
                }
                SensorBar(disk.percent)
            }
        }
    }
    SensorRow {
        SensorGroupTile(
            title = stringResource(R.string.sensors_tile_fans),
            group = status.fans,
            modifier = Modifier.weight(1f),
        )
        SensorGroupTile(
            title = stringResource(R.string.sensors_tile_temperatures),
            group = status.temperatures,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun SensorGpuTile(gpu: SensorGpu, modifier: Modifier = Modifier) {
    SensorTile(title = stringResource(R.string.sensors_tile_gpu), modifier = modifier) {
        if (!gpu.available) {
            SensorUnavailable(gpu.reason)
        } else {
            SensorValue(sensorPercentText(gpu.percent), available = gpu.percent != null)
            if (gpu.name.isNotBlank()) SensorDetail(gpu.name)
            if (gpu.memoryUsedMb != null && gpu.memoryTotalMb != null) {
                SensorDetail(
                    stringResource(
                        R.string.sensors_gpu_memory,
                        sensorMbText(gpu.memoryUsedMb),
                        sensorMbText(gpu.memoryTotalMb),
                    )
                )
            }
            SensorBar(gpu.percent)
        }
    }
}

@Composable
private fun SensorNetworkTile(network: SensorNetwork, modifier: Modifier = Modifier) {
    val unavailable = stringResource(R.string.sensors_unavailable)
    SensorTile(title = stringResource(R.string.sensors_tile_network), modifier = modifier) {
        if (!network.available) {
            SensorUnavailable(network.reason)
        } else {
            val hasRate = network.rxBps != null || network.txBps != null
            if (!hasRate) {
                SensorValue(text = unavailable, available = false)
            } else {
                // Download und Upload getrennt hervorheben statt in einer Zeile.
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.sensors_download),
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.outline,
                        )
                        Text(
                            text = network.rxBps?.let { sensorRateText(it) } ?: unavailable,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.sensors_upload),
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.outline,
                        )
                        Text(
                            text = network.txBps?.let { sensorRateText(it) } ?: unavailable,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
            if (network.name.isNotBlank()) SensorDetail(network.name)
        }
    }
}

@Composable
private fun SensorGroupTile(
    title: String,
    group: SensorGroup,
    modifier: Modifier = Modifier,
) {
    SensorTile(title = title, modifier = modifier) {
        // Der Agent liefert hier aktuell nur die Verfuegbarkeit (available und
        // reason). Ohne Messwert bleibt es bei "Nicht verfügbar" - nie eine
        // erfundene Zahl.
        SensorUnavailable(group.reason)
    }
}

/**
 * Aktionsseite Warnungen (`GET /warnings`). Zeigt Regeln, aktive Warnungen
 * und Verlauf. Der Agent prueft die Schwellen (auch bei geschlossener App),
 * die App meldet jedes Ereignis genau einmal ueber den Foreground-Service.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WarningsPage(
    status: WarningsStatus?,
    error: String?,
    refreshing: Boolean,
    busy: Boolean,
    onRefresh: () -> Unit,
    onSaveRules: (List<WarningRule>) -> Unit,
) {
    val pullState = rememberPullToRefreshState()
    PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = onRefresh,
        state = pullState,
        indicator = {
            PullToRefreshDefaults.LoadingIndicator(
                state = pullState,
                isRefreshing = refreshing,
                modifier = Modifier.align(Alignment.TopCenter),
            )
        },
        modifier = Modifier.fillMaxSize(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when {
                error != null -> {
                    ExpressiveFeature(color = MaterialTheme.colorScheme.errorContainer, contentColor = MaterialTheme.colorScheme.onErrorContainer) {
                        Text(
                            text = stringResource(R.string.warnings_unavailable),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(stringResource(R.string.warnings_load_error, error), style = MaterialTheme.typography.bodyMedium)
                    }
                }

                status == null -> ExpressiveBox {
                    ExpressiveLoading(text = stringResource(R.string.warnings_loading))
                }

                status.isEmpty -> {
                    ExpressiveFeature(color = MaterialTheme.colorScheme.errorContainer, contentColor = MaterialTheme.colorScheme.onErrorContainer) {
                        Text(
                            text = stringResource(R.string.warnings_unavailable),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(stringResource(R.string.warnings_unavailable_hint), style = MaterialTheme.typography.bodyMedium)
                    }
                }

                else -> WarningsContent(status = status, busy = busy, onSaveRules = onSaveRules)
            }
        }
    }
}

@Composable
private fun WarningsContent(
    status: WarningsStatus,
    busy: Boolean,
    onSaveRules: (List<WarningRule>) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val enabledRules = status.rules.count { it.enabled }
    val hasActive = status.active.isNotEmpty()

    // Hero wie im Entwurf: Gesamtlage gross, Regeln und Verlauf darunter.
    ExpressiveFeature(
        color = if (hasActive) colors.errorContainer else colors.secondaryContainer,
        contentColor = if (hasActive) colors.onErrorContainer else colors.onSecondaryContainer,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatusDot(color = if (hasActive) colors.error else colors.primary, pulsing = hasActive)
            Text("Systemüberwachung", style = MaterialTheme.typography.labelLarge)
        }
        Text(
            text = if (hasActive) "Warnung aktiv" else "Alles im Rahmen",
            style = MaterialTheme.typography.headlineLarge,
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = "$enabledRules aktive Regeln" + if (hasActive) " · ${status.active.size} ausgelöst" else "",
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(stringResource(R.string.warnings_hint), style = MaterialTheme.typography.bodySmall)
    }

    ExpressiveHeading(stringResource(R.string.warnings_rules_title))
    if (status.rules.isEmpty()) {
        ExpressiveBox { Text(stringResource(R.string.warnings_no_rules), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant) }
    } else {
        ExpressiveBox {
            status.rules.forEachIndexed { index, rule ->
                if (index > 0) HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.6f))
                WarningRuleRow(rule = rule)
            }
        }
    }

    ExpressiveHeading(stringResource(R.string.warnings_active_title))
    if (status.active.isEmpty()) {
        StatusNotice(
            icon = Icons.Default.Check,
            text = stringResource(R.string.warnings_no_active),
        )
    } else {
        status.active.forEach { alert ->
            WarningAlertRow(alert = alert, isActive = true)
        }
    }

    ExpressiveHeading(stringResource(R.string.warnings_history_title))
    if (status.triggered.isEmpty()) {
        Text(
            text = stringResource(R.string.warnings_no_history),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
    } else {
        status.triggered.forEach { alert ->
            WarningAlertRow(alert = alert, isActive = false)
        }
    }

    // Neue Regel anlegen: eigene Karte, damit das Formular nicht an der Liste klebt.
    ExpressiveBox {
        WarningEditor(onSaveRules = onSaveRules, busy = busy)
    }
}

@Composable
private fun WarningRuleRow(rule: WarningRule) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = rule.label,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
            Surface(
                shape = RoundedCornerShape(50),
                color = if (rule.enabled) colors.primary else colors.surfaceContainerHighest,
                contentColor = if (rule.enabled) colors.onPrimary else colors.onSurfaceVariant,
            ) {
                Text(
                    text = stringResource(
                        if (rule.enabled) R.string.warnings_rule_active else R.string.warnings_rule_inactive
                    ),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
        }
        val metricLabel = when (rule.metric) {
            "cpu_percent" -> stringResource(R.string.warnings_metric_cpu)
            "ram_percent" -> stringResource(R.string.warnings_metric_ram)
            "gpu_percent" -> stringResource(R.string.warnings_metric_gpu)
            "disk_free_percent" -> stringResource(R.string.warnings_metric_disk)
            else -> rule.metric
        }
        val opLabel = if (rule.op == ">") stringResource(R.string.warnings_op_gt)
        else if (rule.op == "<") stringResource(R.string.warnings_op_lt)
        else rule.op
        Text(
            text = stringResource(
                R.string.warnings_rule_detail,
                metricLabel,
                opLabel,
                rule.threshold,
                rule.durationS,
            ),
            fontSize = 13.sp,
            color = colors.onSurfaceVariant,
        )
    }
}

@Composable
private fun WarningAlertRow(alert: WarningAlert, isActive: Boolean) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (isActive) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = alert.message,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                if (alert.since.isNotBlank()) {
                    Text(
                        text = stringResource(R.string.warnings_since, alert.since),
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (alert.value != null && alert.threshold != null) {
                Text(
                    text = stringResource(
                        R.string.warnings_alert_detail,
                        alert.value,
                        alert.threshold,
                        alert.op,
                    ),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun WarningEditor(
    onSaveRules: (List<WarningRule>) -> Unit,
    busy: Boolean,
) {
    var metric by remember { mutableStateOf("cpu_percent") }
    var op by remember { mutableStateOf(">") }
    var threshold by remember { mutableStateOf("90") }
    var duration by remember { mutableStateOf("30") }
    var enabled by remember { mutableStateOf(true) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = stringResource(R.string.warnings_new_rule),
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = metric,
                onValueChange = { metric = it },
                label = { Text(stringResource(R.string.warnings_metric)) },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = op,
                onValueChange = { op = it },
                label = { Text(stringResource(R.string.warnings_op)) },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = threshold,
                onValueChange = { threshold = it },
                label = { Text(stringResource(R.string.warnings_threshold)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = duration,
                onValueChange = { duration = it },
                label = { Text(stringResource(R.string.warnings_duration)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Switch(
                    checked = enabled,
                    onCheckedChange = { enabled = it },
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = stringResource(R.string.warnings_enabled),
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
        Button(
            onClick = {
                val newRule = WarningRule(
                    id = "rule_${System.currentTimeMillis()}",
                    label = "Regel ${System.currentTimeMillis()}",
                    metric = metric,
                    op = op,
                    threshold = threshold.toDoubleOrNull() ?: 90.0,
                    durationS = duration.toIntOrNull() ?: 30,
                    enabled = enabled,
                )
                onSaveRules(listOf(newRule))
            },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth().height(48.dp),
            shape = RoundedCornerShape(14.dp),
        ) {
            if (busy) {
                ExpressiveButtonSpinner()
                Spacer(modifier = Modifier.width(8.dp))
            }
            Text(stringResource(R.string.warnings_add_rule))
        }
    }
}

/**
 * Aktionsseite Steam. `GET /steam` ist neu im Agenten: Fehlt die Route (404)
 * oder ist die Antwort unlesbar, zeigt die Seite "nicht verfuegbar" - sie
 * stuerzt nie ab und blockiert keine andere Funktion.
 */
@Composable
private fun EmptyStateCard(
    icon: ImageVector,
    title: String,
    hint: String? = null,
    tint: Color = MaterialTheme.colorScheme.primary,
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.14f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(tint.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
            }
            Text(
                text = title,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (hint != null) {
                Text(
                    text = hint,
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** Kompakte positive Zustandsmeldung (z. B. "Keine aktiven Warnungen"). */
@Composable
private fun StatusNotice(icon: ImageVector, text: String) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.14f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Text(
                text = text,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
private fun SteamPage(
    steam: SteamStatus?,
    loading: Boolean,
    busy: Boolean,
    onRefresh: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        when {
            steam == null && loading -> {
                ExpressiveFeature {
                    ExpressiveLoading(text = stringResource(R.string.steam_loading))
                }
            }

            steam == null -> {
                ExpressiveFeature(color = colors.errorContainer, contentColor = colors.onErrorContainer) {
                    Text(stringResource(R.string.steam_unavailable), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text(stringResource(R.string.steam_unavailable_hint), style = MaterialTheme.typography.bodyMedium)
                }
            }

            else -> SteamDetails(steam = steam)
        }

        Button(
            onClick = onRefresh,
            enabled = !busy && !loading,
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
            shape = RoundedCornerShape(24.dp),
        ) {
            if (loading) {
                ExpressiveButtonSpinner()
            } else {
                Icon(Icons.Default.Refresh, contentDescription = null)
            }
            Spacer(modifier = Modifier.width(8.dp))
            Text(stringResource(if (loading) R.string.steam_loading else R.string.steam_refresh))
        }
    }
}

/** Erkannte Installation, Millennium und laufende Downloads im Entwurfsraster. */
@Composable
private fun SteamDetails(steam: SteamStatus) {
    val colors = MaterialTheme.colorScheme
    val chipLabels = listOf(
        if (steam.detected) stringResource(R.string.steam_detected) else stringResource(R.string.steam_not_detected),
        if (steam.running) stringResource(R.string.steam_running) else stringResource(R.string.steam_not_running),
        if (steam.millennium) stringResource(R.string.steam_millennium_on) else stringResource(R.string.steam_millennium_off),
    )
    val chipActive = listOf(steam.detected, steam.running, steam.millennium)
    val activeDownload = steam.downloads.firstOrNull()

    // Hero: laufender Download (oder Steam-Zustand) gross und auf einen Blick.
    ExpressiveFeature {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatusDot(
                color = if (steam.running || steam.downloading) statusColor(PcStatus.ONLINE) else colors.onSecondaryContainer.copy(alpha = 0.5f),
                pulsing = steam.downloading,
            )
            Text(
                text = if (steam.running) stringResource(R.string.steam_running) else stringResource(R.string.steam_not_running),
                style = MaterialTheme.typography.labelLarge,
            )
        }
        Text(
            text = activeDownload?.name ?: stringResource(R.string.tile_steam),
            style = MaterialTheme.typography.headlineLarge,
            fontWeight = FontWeight.Bold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = when {
                steam.downloading -> "Download läuft"
                !steam.detected -> stringResource(R.string.steam_not_detected)
                else -> stringResource(R.string.steam_no_downloads)
            },
            style = MaterialTheme.typography.bodyLarge,
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            chipLabels.forEachIndexed { index, label ->
                Surface(
                    shape = RoundedCornerShape(50),
                    color = if (chipActive[index]) colors.primary else colors.secondaryContainer.copy(alpha = 0.55f),
                    contentColor = if (chipActive[index]) colors.onPrimary else colors.onSecondaryContainer,
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                }
            }
        }
    }

    ExpressiveHeading(stringResource(R.string.steam_downloads_title))
    if (steam.downloads.isEmpty()) {
        ExpressiveBox {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Surface(shape = RoundedCornerShape(50), color = colors.secondaryContainer, contentColor = colors.onSecondaryContainer) {
                    Box(Modifier.size(46.dp), contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null)
                    }
                }
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.steam_no_downloads), style = MaterialTheme.typography.titleMedium)
                    Text(
                        stringResource(R.string.steam_no_downloads_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
        }
    } else {
        ExpressiveBox {
            steam.downloads.forEachIndexed { index, download ->
                if (index > 0) HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.6f))
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Surface(shape = RoundedCornerShape(50), color = colors.secondaryContainer, contentColor = colors.onSecondaryContainer) {
                        Box(Modifier.size(46.dp), contentAlignment = Alignment.Center) {
                            Icon(ExpressiveIcons.Download, contentDescription = null, modifier = Modifier.size(22.dp))
                        }
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = download.name,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text("Download läuft", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Aktionsseite Spiele-Optimierung (`GET /games`, `GET/POST /game-config`)
//
// Cover-Raster statt Textliste: jedes Spiel zeigt sein Cover (Steam Store,
// sonst ein Platzhalter). Tippen oeffnet die Info mit oeffentlichen Metadaten
// (siehe GameMetadata.kt) sowie Ausblenden/Loeschen. Ausblenden wirkt ueber
// die Liste `hidden` der Konfiguration; ausgeblendete Spiele bleiben in der
// Suche und lassen sich in der Info wieder einblenden. Manuell hinzugefuegte
// Spiele liegen in `custom` und koennen zusaetzlich geloescht werden.
// ---------------------------------------------------------------------------

/** Eindeutiger Schluessel eines Spiels fuer Auswahl und Raster. */
private fun gameUiKey(game: GameEntry): String =
    gamePathKey(game.exe).ifEmpty { "name:" + gameNameKey(game.name) }

@Composable
private fun GameOptimizationPage(
    games: List<GameEntry>,
    config: GameConfig?,
    loading: Boolean,
    busy: Boolean,
    scanning: Boolean,
    optimizerRunning: Boolean,
    optimizerGame: String,
    onRefresh: () -> Unit,
    onScan: () -> Unit,
    onCleanMemory: () -> Unit,
    onOptimize: (GameEntry) -> Unit,
    onStopOptimize: () -> Unit,
    onProfileChange: (GameEntry, GameProfile) -> Unit,
    onToggleHidden: (GameEntry) -> Unit,
    onAddManual: (String, String) -> Unit,
    onDeleteManual: (GameEntry) -> Unit,
    onKillChange: (String, Boolean) -> Unit,
) {
    val context = LocalContext.current
    var showAdd by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    var newExe by remember { mutableStateOf("") }
    var newKill by remember { mutableStateOf("") }
    var selectedKey by rememberSaveable { mutableStateOf<String?>(null) }

    val hiddenEntries = config?.hidden.orEmpty()
    val visible = games.filterNot { isHiddenGame(it, hiddenEntries) }
    val hidden = games.filter { isHiddenGame(it, hiddenEntries) }
    val selected = selectedKey?.let { key -> games.firstOrNull { gameUiKey(it) == key } }

    // Oeffentliche Metadaten einmal je Spiel laden. Fehlender Schluessel =
    // noch unterwegs, Wert `null` = kein Treffer oder kein Netz. Steam-Spiele
    // mit App-ID aus dem Scan brauchen keine Namenssuche.
    var metas by remember {
        mutableStateOf<Map<String, GameMeta?>>(
            // Nur echte Cache-Treffer eintragen: fehlende Schluessel sollen im
            // LaunchedEffect unten nachgeladen werden (nicht als "nichts da" gelten).
            games.mapNotNull { game ->
                val key = gameMetaCacheKey(game.name, game.appId)
                if (key.isEmpty()) return@mapNotNull null
                GameMetadataRepository.cached(context, game.name, game.appId)?.let { key to it }
            }.toMap()
        )
    }
    LaunchedEffect(games) {
        games.distinctBy { gameMetaCacheKey(it.name, it.appId) }
            .filter {
                val key = gameMetaCacheKey(it.name, it.appId)
                key.isNotEmpty() && key !in metas
            }
            .forEach { game ->
                val key = gameMetaCacheKey(game.name, game.appId)
                launch(Dispatchers.IO) {
                    val meta = GameMetadataRepository.lookup(context, game.name, game.appId)
                    withContext(Dispatchers.Main) { metas = metas + (key to meta) }
                }
            }
    }

    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 104.dp),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            // Hero wie im Entwurf: Spielanzahl/Optimierungsstatus gross, Aktionen darunter.
            ExpressiveFeature {
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (optimizerRunning) "Optimierung aktiv" else stringResource(R.string.games_section_found),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(
                            text = if (optimizerRunning && optimizerGame.isNotBlank()) optimizerGame else stringResource(R.string.games_count, games.size),
                            style = MaterialTheme.typography.headlineLarge,
                            fontWeight = FontWeight.Bold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    ExpressiveRefreshButton(
                        loading = loading,
                        enabled = !busy,
                        onClick = onRefresh,
                        contentDescription = stringResource(R.string.games_refresh),
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                    )
                }
                if (optimizerRunning && optimizerGame.isBlank()) {
                    Text("Optimierung aktiv", style = MaterialTheme.typography.bodyMedium)
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilledTonalButton(
                        enabled = !busy,
                        onClick = onScan,
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        shape = RoundedCornerShape(24.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp),
                    ) {
                        // Der Scan durchsucht mehrere Quellen und meldet keinen
                        // Fortschritt -> unbestimmter Indikator im Knopf.
                        if (scanning) {
                            ExpressiveButtonSpinner()
                        } else {
                            Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.games_scan), maxLines = 1, fontSize = 14.sp)
                    }
                    FilledTonalButton(
                        enabled = !busy,
                        onClick = onCleanMemory,
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        shape = RoundedCornerShape(24.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp),
                    ) {
                        Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("RAM bereinigen", maxLines = 1, fontSize = 14.sp)
                    }
                }
            }
        }

        if (scanning) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                ExpressiveBox {
                    ExpressiveLoading(
                        text = stringResource(R.string.games_scanning),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        if (loading && games.isEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                ExpressiveBox {
                    ExpressiveLoading(
                        text = stringResource(R.string.games_loading),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else if (games.isEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Text(
                    text = stringResource(R.string.games_empty),
                    fontSize = 14.sp,
                    color = MaterialTheme.colorScheme.outline,
                )
            }
        }

        itemsIndexed(visible, key = { index, game -> "v:$index:" + gameUiKey(game) }) { _, game ->
            GameCoverCard(
                game = game,
                meta = metas[gameMetaCacheKey(game.name, game.appId)],
                hidden = false,
                onClick = { selectedKey = gameUiKey(game) },
            )
        }

        if (hidden.isNotEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = stringResource(R.string.games_section_hidden),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.outline,
                    )
                    // Wichtig fuer die Bedienung: ausgeblendet heisst nicht geloescht.
                    Text(
                        text = stringResource(R.string.games_hidden_hint),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.outline,
                    )
                }
            }
            itemsIndexed(hidden, key = { index, game -> "h:$index:" + gameUiKey(game) }) { _, game ->
                GameCoverCard(
                    game = game,
                    meta = metas[gameMetaCacheKey(game.name, game.appId)],
                    hidden = true,
                    onClick = { selectedKey = gameUiKey(game) },
                )
            }
        }

        item(span = { GridItemSpan(maxLineSpan) }) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = stringResource(R.string.games_section_manual),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.outline,
                )
                Text(
                    text = stringResource(R.string.games_manual_hint),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.outline,
                )
                OutlinedButton(
                    enabled = !busy,
                    onClick = {
                        newName = ""
                        newExe = ""
                        showAdd = true
                    },
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Icon(Icons.Default.Add, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.games_manual_add))
                }
            }
        }

        item(span = { GridItemSpan(maxLineSpan) }) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = stringResource(R.string.games_section_kill),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.outline,
                )
                Text(
                    text = stringResource(R.string.games_kill_hint),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.outline,
                )
                if (config == null) {
                    Text(
                        text = stringResource(R.string.games_config_unavailable),
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.error,
                    )
                } else {
                    if (config.killList.isEmpty()) {
                        Text(
                            text = stringResource(R.string.games_kill_empty),
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.outline,
                        )
                    }
                    config.killList.forEach { name ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = name,
                                fontSize = 14.sp,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(enabled = !busy, onClick = { onKillChange(name, false) }) {
                                Text(stringResource(R.string.games_kill_remove))
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = newKill,
                            onValueChange = { newKill = it },
                            label = { Text(stringResource(R.string.games_kill_name)) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            enabled = !busy && newKill.isNotBlank(),
                            onClick = {
                                onKillChange(newKill, true)
                                newKill = ""
                            },
                        ) { Text(stringResource(R.string.games_kill_add)) }
                    }
                }
            }
        }
    }

    if (showAdd) {
        AlertDialog(
            onDismissRequest = { showAdd = false },
            title = { Text(stringResource(R.string.games_manual_add)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = newName,
                        onValueChange = { newName = it },
                        label = { Text(stringResource(R.string.games_manual_name)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = newExe,
                        onValueChange = { newExe = it },
                        label = { Text(stringResource(R.string.games_manual_exe)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = newName.isNotBlank() && newExe.isNotBlank(),
                    onClick = {
                        showAdd = false
                        onAddManual(newName, newExe)
                    },
                ) { Text(stringResource(R.string.games_manual_save)) }
            },
            dismissButton = {
                TextButton(onClick = { showAdd = false }) {
                    Text(stringResource(R.string.games_cancel))
                }
            },
        )
    }

    if (selected != null) {
        val metaKey = gameMetaCacheKey(selected.name, selected.appId)
        GameDetailDialog(
            game = selected,
            meta = metas[metaKey],
            metaLoaded = metas.containsKey(metaKey),
            config = config,
            hidden = isHiddenGame(selected, hiddenEntries),
            busy = busy,
            configurable = config != null,
            optimizerRunning = optimizerRunning,
            optimizerGame = optimizerGame,
            onOptimize = { onOptimize(selected) },
            onStopOptimize = onStopOptimize,
            onProfileChange = { profile -> onProfileChange(selected, profile) },
            onDismiss = { selectedKey = null },
            onToggleHidden = { onToggleHidden(selected) },
            onDelete = if (selected.isManual) ({
                selectedKey = null
                onDeleteManual(selected)
            }) else null,
        )
    }
}

/** Ein Spiel als Cover-Kachel: Bild (oder Platzhalter), Name, Laufstatus. */
@Composable
private fun GameCoverCard(
    game: GameEntry,
    meta: GameMeta?,
    hidden: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(UiTokens.RadiusStandard)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                contentDescription = game.name +
                    (if (game.running) ", läuft" else "") +
                    (if (hidden) ", ausgeblendet" else "")
            },
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .clip(shape)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
        ) {
            val urls = remember(meta) { meta?.let { listOf(it.coverUrl, it.headerUrl) }.orEmpty() }
            GameCoverImage(
                urls = urls,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                placeholder = { GameCoverPlaceholder(game.name, Modifier.fillMaxSize()) },
            )
            if (game.running) {
                Surface(
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.align(Alignment.TopStart).padding(6.dp),
                ) {
                    Text(
                        text = stringResource(R.string.games_running),
                        fontSize = 9.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
            if (hidden) {
                Surface(
                    shape = RoundedCornerShape(50),
                    color = Color.Black.copy(alpha = 0.65f),
                    modifier = Modifier.align(Alignment.BottomStart).padding(6.dp),
                ) {
                    Text(
                        text = stringResource(R.string.games_hidden_badge),
                        fontSize = 9.sp,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
        }
        Text(
            text = game.name,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            lineHeight = 17.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(top = 6.dp, start = 2.dp, end = 2.dp),
        )
    }
}

/** Farbiger Verlauf mit Initiale, solange kein Cover da ist. */
@Composable
private fun GameCoverPlaceholder(name: String, modifier: Modifier = Modifier) {
    val (base, dark) = remember(name) {
        val hue = ((name.hashCode() % 360) + 360) % 360
        Color.hsv(hue.toFloat(), 0.42f, 0.58f) to Color.hsv(((hue + 35) % 360).toFloat(), 0.62f, 0.28f)
    }
    Box(
        modifier = modifier.background(Brush.linearGradient(listOf(base, dark))),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = name.trim().take(1).uppercase(Locale.ROOT).ifEmpty { "?" },
            fontSize = 34.sp,
            fontWeight = FontWeight.Bold,
            color = Color.White.copy(alpha = 0.9f),
        )
    }
}

/** Auswahl unterhalb des Spiel-Banners: Info oder Einstellungen. */
private enum class GameDetailTab { INFO, SETTINGS }

/** Laeuft der Optimierer gerade fuer dieses Spiel? */
private fun optimizerMatchesGame(optimizerGame: String, game: GameEntry): Boolean {
    if (optimizerGame.isBlank()) return false
    val target = game.exe.ifBlank { game.name }
    return gamePathKey(optimizerGame) == gamePathKey(target)
}

/** Dateiname aus einem Windows-Pfad fuer kompakte Anzeigen. */
private fun exeDisplayName(path: String): String =
    path.trim().trimEnd('\\', '/').substringAfterLast('\\').substringAfterLast('/').ifBlank { path.trim() }

/** Kompakter Knopf unter dem Banner (Optimieren, Info, Einstellungen). */
@Composable
private fun GameDetailButton(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    primary: Boolean = false,
    enabled: Boolean = true,
) {
    val shape = RoundedCornerShape(14.dp)
    val background = when {
        primary -> MaterialTheme.colorScheme.primary
        selected -> MaterialTheme.colorScheme.secondaryContainer
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
    val foreground = when {
        primary -> MaterialTheme.colorScheme.onPrimary
        selected -> MaterialTheme.colorScheme.onSecondaryContainer
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        shape = shape,
        color = background,
        contentColor = foreground,
        modifier = modifier
            .height(58.dp)
            .alpha(if (enabled) 1f else 0.45f)
            .clip(shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = label,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Detailansicht eines Spiels: Banner oben, darunter Optimieren / Info / Einstellungen. */
@Composable
private fun GameDetailDialog(
    game: GameEntry,
    meta: GameMeta?,
    metaLoaded: Boolean,
    config: GameConfig?,
    hidden: Boolean,
    busy: Boolean,
    configurable: Boolean,
    optimizerRunning: Boolean,
    optimizerGame: String,
    onOptimize: () -> Unit,
    onStopOptimize: () -> Unit,
    onProfileChange: (GameProfile) -> Unit,
    onDismiss: () -> Unit,
    onToggleHidden: () -> Unit,
    onDelete: (() -> Unit)?,
) {
    var tab by rememberSaveable(game.name, game.exe) { mutableStateOf(GameDetailTab.INFO) }
    var showFullImage by rememberSaveable(game.name, game.exe) { mutableStateOf(false) }
    val profile = profileForGame(config ?: GameConfig(), game)
    val forThisGame = optimizerMatchesGame(optimizerGame, game)
    val bannerOpenLabel = stringResource(R.string.games_banner_open)
    val bannerUrls = remember(meta) { meta?.let { listOf(it.headerUrl, it.coverUrl) }.orEmpty() }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 18.dp),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.widthIn(max = 520.dp).fillMaxWidth().fillMaxHeight(0.94f),
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    // Kompakter Banner (ca. 118 dp): bleibt oben stehen und
                    // oeffnet per Tipp die Vollbildansicht des ganzen Bildes.
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(118.dp)
                            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                            .clickable(enabled = meta != null) { showFullImage = true }
                            .semantics {
                                if (meta != null) contentDescription = bannerOpenLabel
                            },
                    ) {
                        GameCoverImage(
                            urls = bannerUrls,
                            contentDescription = null,
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop,
                            placeholder = { GameCoverPlaceholder(game.name, Modifier.fillMaxSize()) },
                        )
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = Color.Black.copy(alpha = 0.55f),
                            modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
                        ) {
                            IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = stringResource(R.string.games_detail_close),
                                    tint = Color.White,
                                )
                            }
                        }
                        if (meta != null) {
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = Color.Black.copy(alpha = 0.55f),
                                modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp),
                            ) {
                                Text(
                                    text = bannerOpenLabel,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                )
                            }
                        }
                    }
                    // Drei Knoepfe direkt unter dem Banner.
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        GameDetailButton(
                            label = stringResource(R.string.games_detail_optimize),
                            icon = Icons.Default.PlayArrow,
                            onClick = onOptimize,
                            modifier = Modifier.weight(1f),
                            primary = true,
                            enabled = !busy,
                        )
                        GameDetailButton(
                            label = stringResource(R.string.games_detail_info),
                            icon = Icons.Default.Info,
                            onClick = { tab = GameDetailTab.INFO },
                            modifier = Modifier.weight(1f),
                            selected = tab == GameDetailTab.INFO,
                        )
                        GameDetailButton(
                            label = stringResource(R.string.games_detail_settings),
                            icon = Icons.Default.Settings,
                            onClick = { tab = GameDetailTab.SETTINGS },
                            modifier = Modifier.weight(1f),
                            selected = tab == GameDetailTab.SETTINGS,
                        )
                    }
                    if (optimizerRunning) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 8.dp),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = if (forThisGame) {
                                        stringResource(R.string.games_optimize_running)
                                    } else {
                                        stringResource(
                                            R.string.games_optimize_running_for,
                                            exeDisplayName(optimizerGame).ifBlank { "?" },
                                        )
                                    },
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(enabled = !busy, onClick = onStopOptimize) {
                                    Text(stringResource(R.string.games_optimize_stop))
                                }
                            }
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    // Inhalt des gewaehlten Knopfes; scrollt bei Platzmangel.
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (tab == GameDetailTab.INFO) {
                            GameInfoTab(
                                game = game,
                                meta = meta,
                                metaLoaded = metaLoaded,
                                hidden = hidden,
                                busy = busy,
                                configurable = configurable,
                                onToggleHidden = onToggleHidden,
                                onDelete = onDelete,
                            )
                        } else {
                            GameSettingsTab(
                                game = game,
                                profile = profile,
                                killList = config?.killList.orEmpty(),
                                configurable = configurable,
                                busy = busy,
                                onProfileChange = onProfileChange,
                            )
                        }
                    }
                }
            }
        }
    }
    // Vollbildansicht: das ganze Bild (nicht beschnitten), Tippen schliesst.
    if (showFullImage && meta != null) {
        Dialog(
            onDismissRequest = { showFullImage = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.94f))
                    .clickable { showFullImage = false },
                contentAlignment = Alignment.Center,
            ) {
                GameCoverImage(
                    urls = bannerUrls,
                    contentDescription = stringResource(R.string.games_banner_image_desc, meta.name),
                    modifier = Modifier.fillMaxWidth(),
                    contentScale = ContentScale.Fit,
                    placeholder = {
                        GameCoverPlaceholder(
                            game.name,
                            Modifier.fillMaxWidth().aspectRatio(16f / 9f),
                        )
                    },
                )
                IconButton(
                    onClick = { showFullImage = false },
                    modifier = Modifier.align(Alignment.TopEnd).padding(16.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = stringResource(R.string.games_detail_close),
                        tint = Color.White,
                    )
                }
                Text(
                    text = stringResource(R.string.games_banner_source),
                    fontSize = 12.sp,
                    color = Color.White.copy(alpha = 0.8f),
                    modifier = Modifier.align(Alignment.BottomCenter).padding(24.dp),
                )
            }
        }
    }
}

/** Info-Reiter: alles, was frueher unter dem Banner stand (Metadaten, Pfad, Aktionen). */
@Composable
private fun GameInfoTab(
    game: GameEntry,
    meta: GameMeta?,
    metaLoaded: Boolean,
    hidden: Boolean,
    busy: Boolean,
    configurable: Boolean,
    onToggleHidden: () -> Unit,
    onDelete: (() -> Unit)?,
) {
    val context = LocalContext.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = meta?.name ?: game.name,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        if (game.running) {
            Surface(
                shape = RoundedCornerShape(50),
                color = MaterialTheme.colorScheme.primaryContainer,
            ) {
                Text(
                    text = stringResource(R.string.games_running),
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
        }
    }

    if (meta != null && meta.genres.isNotEmpty()) {
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            meta.genres.forEach { genre ->
                Surface(
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                ) {
                    Text(
                        text = genre,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }
        }
    }

    if (meta != null && meta.shortDescription.isNotBlank()) {
        Text(
            text = meta.shortDescription,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    if (meta != null) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (meta.developers.isNotEmpty()) {
                GameInfoRow(
                    label = stringResource(R.string.games_detail_developer),
                    value = meta.developers.joinToString(", "),
                )
            }
            if (meta.publishers.isNotEmpty()) {
                GameInfoRow(
                    label = stringResource(R.string.games_detail_publisher),
                    value = meta.publishers.joinToString(", "),
                )
            }
            if (meta.releaseDate.isNotBlank()) {
                GameInfoRow(
                    label = stringResource(R.string.games_detail_release),
                    value = meta.releaseDate,
                )
            }
            meta.metacritic?.let { score ->
                GameInfoRow(
                    label = stringResource(R.string.games_detail_metacritic),
                    value = "$score / 100",
                )
            }
        }
        Text(
            text = stringResource(R.string.games_detail_meta_hint),
            fontSize = 10.sp,
            color = MaterialTheme.colorScheme.outline,
        )
        TextButton(
            onClick = {
                runCatching {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(meta.storeUrl)))
                }.onFailure { Log.w(TAG, "Steam-Seite konnte nicht geoeffnet werden", it) }
            },
            contentPadding = PaddingValues(horizontal = 0.dp, vertical = 0.dp),
        ) {
            Text(stringResource(R.string.games_detail_steam))
        }
    } else if (!metaLoaded) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LoadingIndicator(modifier = Modifier.size(22.dp))
            Text(
                text = stringResource(R.string.games_meta_loading),
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.outline,
            )
        }
    } else {
        Text(
            text = stringResource(R.string.games_meta_unavailable),
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.outline,
        )
    }

    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    GameInfoRow(
        label = stringResource(R.string.games_detail_source),
        value = game.source.ifBlank { "—" },
    )
    if (game.exe.isNotBlank()) {
        GameInfoRow(
            label = stringResource(R.string.games_detail_path),
            value = game.exe,
            monospace = true,
        )
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OutlinedButton(
            enabled = !busy && configurable,
            onClick = onToggleHidden,
            shape = RoundedCornerShape(12.dp),
        ) {
            Text(stringResource(if (hidden) R.string.games_show else R.string.games_hide))
        }
        if (onDelete != null) {
            TextButton(enabled = !busy && configurable, onClick = onDelete) {
                Text(
                    text = stringResource(R.string.games_delete),
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

/** Einstellungen nur fuer dieses Spiel (gelten beim naechsten Optimieren). */
@Composable
private fun GameSettingsTab(
    game: GameEntry,
    profile: GameProfile,
    killList: List<String>,
    configurable: Boolean,
    busy: Boolean,
    onProfileChange: (GameProfile) -> Unit,
) {
    val enabled = !busy && configurable
    Text(
        text = stringResource(R.string.games_profile_title),
        fontSize = 16.sp,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface,
    )
    Text(
        text = stringResource(R.string.games_profile_hint, game.name),
        fontSize = 12.sp,
        lineHeight = 16.sp,
        color = MaterialTheme.colorScheme.outline,
    )
    if (!configurable) {
        Text(
            text = stringResource(R.string.games_config_unavailable),
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.error,
        )
    }
    Text(
        text = stringResource(R.string.games_profile_power),
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        GAME_PROFILE_PLANS.forEach { plan ->
            FilterChip(
                selected = profile.powerPlan == plan,
                onClick = { onProfileChange(profile.copy(powerPlan = plan)) },
                enabled = enabled,
                label = { Text(planLabel(plan), fontSize = 12.sp, maxLines = 1) },
            )
        }
    }
    SettingsSwitchRow(
        icon = Icons.Default.Build,
        title = stringResource(R.string.games_profile_close_apps),
        subtitle = stringResource(R.string.games_profile_close_apps_hint),
        checked = profile.closeApps,
        enabled = enabled,
        onCheckedChange = { onProfileChange(profile.copy(closeApps = it)) },
        horizontalPadding = 0.dp,
    )
    if (profile.closeApps) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(start = 36.dp).padding(bottom = 2.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = if (killList.isEmpty()) {
                    stringResource(R.string.games_profile_kill_empty)
                } else {
                    stringResource(R.string.games_profile_kill_list, killList.joinToString(", "))
                },
                fontSize = 12.sp,
                lineHeight = 16.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = stringResource(R.string.games_profile_kill_hint),
                fontSize = 11.sp,
                lineHeight = 15.sp,
                color = MaterialTheme.colorScheme.outline,
            )
        }
    }
    SettingsSwitchRow(
        icon = Icons.Default.Delete,
        title = stringResource(R.string.games_profile_clean_memory),
        subtitle = stringResource(R.string.games_profile_clean_memory_hint),
        checked = profile.cleanMemory,
        enabled = enabled,
        onCheckedChange = { onProfileChange(profile.copy(cleanMemory = it)) },
        horizontalPadding = 0.dp,
    )
    SettingsSwitchRow(
        icon = Icons.Default.Star,
        title = stringResource(R.string.games_profile_boost),
        subtitle = stringResource(R.string.games_profile_boost_hint),
        checked = profile.boostGame,
        enabled = enabled,
        onCheckedChange = { onProfileChange(profile.copy(boostGame = it)) },
        horizontalPadding = 0.dp,
    )
    Text(
        text = stringResource(R.string.games_profile_applies),
        fontSize = 11.sp,
        lineHeight = 15.sp,
        color = MaterialTheme.colorScheme.outline,
    )
}

/** Eine Zeile "Bezeichnung: Wert" in der Spiel-Info. */
@Composable
private fun GameInfoRow(
    label: String,
    value: String,
    monospace: Boolean = false,
) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = label,
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.outline,
            modifier = Modifier.widthIn(min = 86.dp),
        )
        Text(
            text = value,
            fontSize = if (monospace) 11.sp else 13.sp,
            lineHeight = if (monospace) 15.sp else 18.sp,
            fontFamily = if (monospace) FontFamily.Monospace else null,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
    }
}

/**
 * Aktionsseite Routinen (Phase E).
 *
 * Liste aus `GET /routines`: Name, Kurztext des Ausloesers, `next_run`, die
 * Schritte und der Verlauf (aufklappbar). "Jetzt" loest
 * `POST /routines/{id}/run` aus, An/Aus ersetzt die Routine per `POST /routines`
 * (die Kennung bleibt gleich), "Loeschen" nutzt `DELETE /routines/{id}`.
 *
 * Neu/Bearbeiten laeuft ueber [RoutineEditorDialog] (1-3 Schritte, Bedingungen,
 * Pruefung vor dem Speichern). Vorlagen kommen aus `GET /routine-templates` und
 * werden nach einer Rueckfrage per `POST /routines` angelegt; kennt der Agent
 * die Route nicht (leere Liste), fehlt der Abschnitt ganz.
 */
@Composable
private fun RoutinesPage(
    routines: List<RoutineInfo>,
    templates: List<RoutineTemplate>,
    plugins: List<PluginInfo>,
    loading: Boolean,
    busy: Boolean,
    offline: Boolean,
    cachedAt: Long?,
    onRefresh: () -> Unit,
    onRun: (RoutineInfo) -> Unit,
    onToggle: (RoutineInfo) -> Unit,
    onDelete: (RoutineInfo) -> Unit,
    onSave: (RoutineDraft) -> Unit,
    onCreateFromTemplate: (RoutineTemplate) -> Unit,
) {
    // null = Dialog zu. Ein Entwurf ohne id legt neu an, mit id aendert er.
    var editorDraft by remember { mutableStateOf<RoutineDraft?>(null) }
    var templateToAdd by remember { mutableStateOf<RoutineTemplate?>(null) }
    // Offline keine Schreib-/Run-Aktionen anbieten; "Aktualisieren" bleibt aktiv.
    val writeBlocked = busy || offline
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Hero wie im Entwurf: die naechste geplante Routine gross oben.
        val nextRoutine = routines.filter { it.enabled && it.nextRun.isNotBlank() }.minByOrNull { it.nextRun }
            ?: routines.firstOrNull { it.enabled }
        ExpressiveFeature {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = if (nextRoutine != null) "Nächste Routine" else "Routinen",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        text = nextRoutine?.let { it.nextRun.ifBlank { it.triggerText } } ?: "Keine Routine aktiv",
                        style = MaterialTheme.typography.headlineLarge,
                        fontWeight = FontWeight.Bold,
                    )
                }
                ExpressiveRefreshButton(
                    loading = loading,
                    enabled = !busy,
                    onClick = onRefresh,
                    contentDescription = stringResource(R.string.routines_refresh),
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                )
            }
            if (nextRoutine != null) {
                Text(nextRoutine.name, style = MaterialTheme.typography.titleMedium)
                Text(
                    text = nextRoutine.actionTexts.joinToString(" · ").ifBlank { nextRoutine.triggerText },
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            Text(stringResource(R.string.routines_hint), style = MaterialTheme.typography.bodySmall)
        }

        if (offline) {
            OfflineNotice(cachedAt = cachedAt, hint = stringResource(R.string.cache_hint_routines))
        }

        Button(
            enabled = !writeBlocked,
            onClick = { editorDraft = RoutineDraft() },
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
            shape = RoundedCornerShape(24.dp),
        ) {
            Icon(Icons.Default.Add, contentDescription = null)
            Spacer(modifier = Modifier.width(8.dp))
            Text(stringResource(R.string.routines_new))
        }

        if (routines.isEmpty()) {
            if (loading) {
                ExpressiveBox {
                    ExpressiveLoading(
                        text = stringResource(R.string.routines_loading),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                EmptyStateCard(
                    icon = Icons.Default.DateRange,
                    title = stringResource(R.string.routines_empty),
                    hint = stringResource(R.string.routines_empty_hint),
                )
            }
        }

        routines.forEach { routine ->
            RoutineCard(
                routine = routine,
                busy = writeBlocked,
                onRun = { onRun(routine) },
                onToggle = { onToggle(routine) },
                onDelete = { onDelete(routine) },
                onEdit = { editorDraft = routineToDraft(routine) },
            )
        }

        // Vorlagen: nur wenn der Agent `GET /routine-templates` kennt.
        if (templates.isNotEmpty()) {
            Text(
                text = stringResource(R.string.routines_templates),
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.outline,
            )
            Text(
                text = stringResource(R.string.routines_templates_hint),
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.outline,
            )
            templates.forEach { template ->
                RoutineTemplateRow(
                    template = template,
                    busy = writeBlocked,
                    onAdd = { templateToAdd = template },
                )
            }
        }
    }

    editorDraft?.let { draft ->
        RoutineEditorDialog(
            initial = draft,
            plugins = plugins,
            busy = writeBlocked,
            onDismiss = { editorDraft = null },
            onSave = { saved ->
                editorDraft = null
                onSave(saved)
            },
        )
    }

    templateToAdd?.let { template ->
        AlertDialog(
            onDismissRequest = { templateToAdd = null },
            title = { Text(stringResource(R.string.routines_template_confirm_title)) },
            text = { Text(stringResource(R.string.routines_template_confirm, template.name)) },
            confirmButton = {
                TextButton(
                    enabled = !writeBlocked,
                    onClick = {
                        templateToAdd = null
                        onCreateFromTemplate(template)
                    },
                ) { Text(stringResource(R.string.routines_template_apply)) }
            },
            dismissButton = {
                TextButton(onClick = { templateToAdd = null }) {
                    Text(stringResource(R.string.routines_cancel))
                }
            },
        )
    }
}

/** Eine Vorlage als Zeile: Name, Ausloeser, Schritte und "Anlegen". */
@Composable
private fun RoutineTemplateRow(
    template: RoutineTemplate,
    busy: Boolean,
    onAdd: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = template.name,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = routineTriggerText(template.trigger),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (template.actions.isNotEmpty()) {
                    Text(
                        text = template.actions.joinToString(" · ") { it.label },
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.outline,
                    )
                }
            }
            TextButton(enabled = !busy, onClick = onAdd) {
                Text(stringResource(R.string.routines_template_apply), fontSize = 13.sp)
            }
        }
    }
}

/** Eine Routine mit Ausloeser, Schritten, Verlauf und den Bedienknoepfen. */
@Composable
private fun RoutineCard(
    routine: RoutineInfo,
    busy: Boolean,
    onRun: () -> Unit,
    onToggle: () -> Unit,
    onDelete: () -> Unit,
    onEdit: () -> Unit,
) {
    var showHistory by remember { mutableStateOf(false) }
    val history = routine.recentHistory
    val conditions = routineConditionsText(routine.trigger.conditions)
    val nextRun = routineNextRunText(routine.nextRun)
    Surface(
        shape = RoundedCornerShape(30.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = routine.name,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = if (routine.enabled) {
                        stringResource(R.string.routines_on)
                    } else {
                        stringResource(R.string.routines_off)
                    },
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (routine.enabled) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.outline
                    },
                )
            }
            Text(
                text = routine.triggerText,
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (conditions.isNotEmpty()) {
                Text(
                    text = stringResource(R.string.routines_conditions_label, conditions),
                    fontSize = 12.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.outline,
                )
            }
            if (routine.actionTexts.isNotEmpty()) {
                Text(
                    text = stringResource(
                        R.string.routines_actions,
                        routine.actionTexts.joinToString(" · "),
                    ),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = if (routine.lastRun.isBlank()) {
                    stringResource(R.string.routines_never)
                } else {
                    stringResource(R.string.routines_last, routine.lastRun)
                },
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.outline,
            )
            if (nextRun.isNotEmpty()) {
                Text(
                    text = stringResource(R.string.routines_next, nextRun),
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.outline,
                )
            }
            // Verlauf: die letzten Laeufe, auf Wunsch aufgeklappt (max. 5).
            if (history.isNotEmpty()) {
                TextButton(
                    onClick = { showHistory = !showHistory },
                    contentPadding = PaddingValues(0.dp),
                ) {
                    Text(
                        text = stringResource(
                            if (showHistory) R.string.routines_history_hide else R.string.routines_history_show,
                            history.size,
                        ),
                        fontSize = 11.sp,
                    )
                }
                AnimatedVisibility(visible = showHistory) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        history.forEach { entry ->
                            Text(
                                text = listOf(entry.at, entry.text)
                                    .filter(String::isNotBlank)
                                    .joinToString(" · "),
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(
                    onClick = onRun,
                    enabled = !busy,
                    shape = RoundedCornerShape(12.dp),
                ) { Text(stringResource(R.string.routines_run), fontSize = 13.sp) }
                OutlinedButton(
                    onClick = onToggle,
                    enabled = !busy,
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Text(
                        text = if (routine.enabled) {
                            stringResource(R.string.routines_switch_off)
                        } else {
                            stringResource(R.string.routines_switch_on)
                        },
                        fontSize = 13.sp,
                    )
                }
                TextButton(onClick = onEdit, enabled = !busy) {
                    Text(stringResource(R.string.routines_edit), fontSize = 13.sp)
                }
                TextButton(onClick = onDelete, enabled = !busy) {
                    Text(
                        text = stringResource(R.string.routines_delete),
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }
}

/**
 * Formular fuer eine Routine: Ausloeser (Zeit/Manuell/Ereignis), optionale
 * Bedingungen, 1-3 Schritte mit Wartezeit und Pruefung vor dem Speichern.
 * Herunterfahren ist nur als letzter Schritt erlaubt (Agent-Vertrag).
 */
@Composable
private fun RoutineEditorDialog(
    initial: RoutineDraft,
    plugins: List<PluginInfo>,
    busy: Boolean,
    onDismiss: () -> Unit,
    onSave: (RoutineDraft) -> Unit,
) {
    var draft by remember { mutableStateOf(initial) }
    var error by remember { mutableStateOf<RoutineValidationError?>(null) }
    val heading = stringResource(
        if (initial.id.isBlank()) R.string.routines_title_new else R.string.routines_title_edit
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(heading) },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 440.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = draft.name,
                    onValueChange = { value ->
                        draft = draft.copy(name = value)
                        error = null
                    },
                    label = { Text(stringResource(R.string.routines_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                RoutineEditorLabel(stringResource(R.string.routines_trigger))
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf(
                        ROUTINE_TRIGGER_TIME to R.string.routines_trigger_time,
                        ROUTINE_TRIGGER_MANUAL to R.string.routines_trigger_manual,
                        ROUTINE_TRIGGER_EVENT to R.string.routines_trigger_event,
                    ).forEach { (type, label) ->
                        FilterChip(
                            selected = draft.triggerType == type,
                            onClick = {
                                draft = draft.copy(triggerType = type)
                                error = null
                            },
                            label = { Text(stringResource(label), fontSize = 11.sp) },
                        )
                    }
                }

                when (draft.triggerType) {
                    ROUTINE_TRIGGER_TIME -> {
                        OutlinedTextField(
                            value = draft.at,
                            onValueChange = { value ->
                                draft = draft.copy(at = value.take(5))
                                error = null
                            },
                            label = { Text(stringResource(R.string.routines_time)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        RoutineEditorLabel(stringResource(R.string.routines_days))
                        RoutineWeekdayPicker(selected = draft.days, enabled = !busy) { days ->
                            draft = draft.copy(days = days)
                        }
                    }

                    ROUTINE_TRIGGER_EVENT -> {
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            listOf(
                                ROUTINE_EVENT_GAME_STOPPED to R.string.routines_event_game,
                                ROUTINE_EVENT_DOWNLOAD_DONE to R.string.routines_event_download,
                                ROUTINE_EVENT_IDLE to R.string.routines_event_idle,
                            ).forEach { (event, label) ->
                                FilterChip(
                                    selected = draft.event == event,
                                    onClick = {
                                        draft = draft.copy(event = event)
                                        error = null
                                    },
                                    label = { Text(stringResource(label), fontSize = 11.sp) },
                                )
                            }
                        }
                        if (draft.event == ROUTINE_EVENT_IDLE) {
                            OutlinedTextField(
                                value = draft.idleMinutes,
                                onValueChange = { value ->
                                    draft = draft.copy(
                                        idleMinutes = value.filter(Char::isDigit).take(3)
                                    )
                                    error = null
                                },
                                label = { Text(stringResource(R.string.routines_idle_minutes)) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }

                RoutineEditorLabel(stringResource(R.string.routines_conditions))
                Text(
                    text = stringResource(R.string.routines_conditions_hint),
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.outline,
                )
                RoutineWeekdayPicker(
                    selected = draft.conditionDays,
                    enabled = !busy,
                ) { days -> draft = draft.copy(conditionDays = days) }
                RoutineSelectField(
                    label = stringResource(R.string.routines_conditions_plugin),
                    value = draft.conditionPlugin,
                    enabled = !busy,
                    options = listOf("" to stringResource(R.string.routines_any)) +
                        plugins.map { it.id to it.name.ifBlank { it.id } },
                ) { plugin ->
                    draft = draft.copy(conditionPlugin = plugin)
                    // Bei Plugin-Wechsel Event und Daten zuruecksetzen.
                    draft = draft.copy(conditionPluginEvent = "", conditionDataKey = "", conditionDataValue = "")
                }
                if (draft.conditionPlugin.isNotBlank()) {
                    OutlinedTextField(
                        value = draft.conditionPluginEvent,
                        onValueChange = { value ->
                            draft = draft.copy(conditionPluginEvent = value)
                            error = null
                        },
                        label = { Text(stringResource(R.string.routines_conditions_plugin_event)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = draft.conditionDataKey,
                        onValueChange = { value ->
                            draft = draft.copy(conditionDataKey = value)
                            error = null
                        },
                        label = { Text(stringResource(R.string.routines_conditions_data_key)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = draft.conditionDataValue,
                        onValueChange = { value ->
                            draft = draft.copy(conditionDataValue = value)
                            error = null
                        },
                        label = { Text(stringResource(R.string.routines_conditions_data_value)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                RoutineSelectField(
                    label = stringResource(R.string.routines_conditions_plan),
                    value = draft.conditionPowerPlan,
                    enabled = !busy,
                    options = listOf("" to stringResource(R.string.routines_any)) +
                        ROUTINE_PLAN_KEYS.map { it to stringResource(planLabelRes(it)) },
                ) { plan -> draft = draft.copy(conditionPowerPlan = plan) }

                RoutineEditorLabel(stringResource(R.string.routines_steps))
                draft.actions.forEachIndexed { index, step ->
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = stringResource(R.string.routines_step, index + 1),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f),
                            )
                            if (draft.actions.size > 1) {
                                TextButton(
                                    enabled = !busy,
                                    onClick = {
                                        draft = draft.copy(
                                            actions = draft.actions
                                                .filterIndexed { i, _ -> i != index }
                                        )
                                        error = null
                                    },
                                ) {
                                    Text(
                                        text = stringResource(R.string.routines_step_remove),
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                }
                            }
                        }
                        RoutineSelectField(
                            label = stringResource(R.string.routines_step_type),
                            value = step.type,
                            enabled = !busy,
                            options = ROUTINE_ACTION_TYPES.map { type ->
                                type to stringResource(routineActionTypeText(type))
                            },
                        ) { type ->
                            draft = updateRoutineStep(draft, index) { it.copy(type = type) }
                            error = null
                        }
                        when (step.type) {
                            ROUTINE_ACTION_POWER_PLAN -> RoutineSelectField(
                                label = stringResource(R.string.routines_step_plan),
                                value = step.plan,
                                enabled = !busy,
                                options = ROUTINE_PLAN_KEYS.map { it to stringResource(planLabelRes(it)) },
                            ) { plan ->
                                draft = updateRoutineStep(draft, index) { it.copy(plan = plan) }
                                error = null
                            }

                            ROUTINE_ACTION_SHUTDOWN -> OutlinedTextField(
                                value = step.delay,
                                onValueChange = { value ->
                                    draft = updateRoutineStep(draft, index) {
                                        it.copy(delay = value.filter(Char::isDigit).take(4))
                                    }
                                    error = null
                                },
                                label = { Text(stringResource(R.string.routines_step_delay)) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        OutlinedTextField(
                            value = step.wait,
                            onValueChange = { value ->
                                draft = updateRoutineStep(draft, index) {
                                    it.copy(wait = value.filter(Char::isDigit).take(3))
                                }
                                error = null
                            },
                            label = { Text(stringResource(R.string.routines_step_wait)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                if (draft.actions.size < MAX_ROUTINE_STEPS) {
                    OutlinedButton(
                        enabled = !busy,
                        onClick = {
                            draft = draft.copy(actions = withNewRoutineStep(draft.actions))
                            error = null
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.routines_step_add), fontSize = 13.sp)
                    }
                }

                if (error != null) {
                    Text(
                        text = stringResource(routineErrorText(error!!)),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy,
                onClick = {
                    val problem = routineValidationError(draft)
                    if (problem == null) onSave(draft) else error = problem
                },
            ) { Text(stringResource(R.string.routines_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.routines_cancel)) }
        },
    )
}

/** Kleine Abschnitts-Ueberschrift im Formular. */
@Composable
private fun RoutineEditorLabel(text: String) {
    Text(
        text = text,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.outline,
    )
}

/**
 * Wochentage 1-7 als schmale Knoepfe (Mo..So). Mehrfachauswahl; ohne Auswahl
 * gilt "taeglich" bzw. "Bedingung egal".
 */
@Composable
private fun RoutineWeekdayPicker(
    selected: List<Int>,
    enabled: Boolean = true,
    onChange: (List<Int>) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        ROUTINE_DAY_SHORT.forEachIndexed { index, label ->
            val day = index + 1
            val active = day in selected
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(8.dp))
                    .background(
                        if (active) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHighest
                        }
                    )
                    .clickable(enabled = enabled) { onChange(withRoutineDay(selected, day)) }
                    .padding(vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    fontSize = 11.sp,
                    color = if (active) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
        }
    }
}

/**
 * Auswahlfeld fuer Werte aus einer festen Liste (Plugin, Energieplan,
 * Schritt-Art). Der Dialog zeigt den Klartext, gespeichert wird der Schluessel.
 */
@Composable
private fun RoutineSelectField(
    label: String,
    value: String,
    options: List<Pair<String, String>>,
    enabled: Boolean = true,
    onSelect: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val current = options.firstOrNull { it.first == value }?.second
        ?: value.ifBlank { stringResource(R.string.routines_any) }
    Box(modifier = Modifier.fillMaxWidth()) {
        OutlinedButton(
            onClick = { expanded = true },
            enabled = enabled,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(label, fontSize = 10.sp, color = MaterialTheme.colorScheme.outline)
                Text(
                    text = current,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { (key, text) ->
                DropdownMenuItem(
                    text = { Text(text) },
                    onClick = {
                        expanded = false
                        onSelect(key)
                    },
                )
            }
        }
    }
}

/** Schluessel einer Schritt-Art -> Text im Formular. */
private fun routineActionTypeText(type: String): Int = when (type) {
    ROUTINE_ACTION_SHUTDOWN -> R.string.routines_action_shutdown
    ROUTINE_ACTION_HIBERNATE -> R.string.routines_action_hibernate
    else -> R.string.routines_action_power_plan
}

/** Beanstandung -> deutsche Meldung im Formular. */
private fun routineErrorText(error: RoutineValidationError): Int = when (error) {
    RoutineValidationError.NAME_MISSING -> R.string.routines_error_name
    RoutineValidationError.TIME_INVALID -> R.string.routines_error_time
    RoutineValidationError.EVENT_MISSING -> R.string.routines_error_event
    RoutineValidationError.IDLE_INVALID -> R.string.routines_error_idle
    RoutineValidationError.STEP_MISSING -> R.string.routines_error_step_missing
    RoutineValidationError.TOO_MANY_STEPS -> R.string.routines_error_step_count
    RoutineValidationError.SHUTDOWN_NOT_LAST -> R.string.routines_error_shutdown_last
    RoutineValidationError.PLAN_MISSING -> R.string.routines_error_plan
    RoutineValidationError.WAIT_INVALID -> R.string.routines_error_wait
    RoutineValidationError.DELAY_INVALID -> R.string.routines_error_delay
}

/**
 * Aktionsseite Verlauf (Phase F1/F2): Ereignisse aus `GET /events` mit
 * Filter-Chips, Textsuche und Zeitgruppen ("Heute/Gestern/Aelter") sowie das
 * Log des Agenten (`GET /log`). Nur lesend.
 *
 * - "Kopieren" legt wie bisher das Log in die Zwischenablage.
 * - "Exportieren" speichert den **gefilterten** Verlauf ueber den
 *   System-Dateidialog (`ActivityResultContracts.CreateDocument`).
 * - Filter, Suche, Gruppen und der Export-Text sind reine Funktionen in
 *   `History.kt` (Unit-Tests in `HistoryTest.kt`), kein Hintergrund-Takt.
 */
@Composable
private fun HistoryPage(
    events: List<AgentEvent>,
    logText: String,
    pcName: String,
    busy: Boolean,
    loading: Boolean,
    onRefresh: () -> Unit,
    onCopy: () -> Unit,
) {
    // F1: Filter, Suche und Zeitgruppen - alles reine Funktionen aus History.kt.
    var category by remember { mutableStateOf(HistoryCategory.ALL) }
    var query by remember { mutableStateOf("") }
    // 0 = keine Meldung, sonst die Ressourcen-ID des Hinweises unter den Knoepfen.
    var exportNotice by remember { mutableIntStateOf(0) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // Inhalt fuer den laufenden Export: der System-Dialog liefert nur die Uri zurueck.
    var pendingExport by remember { mutableStateOf("") }

    // F2: Speichern ueber den System-Dateidialog (SAF) - kein Speicher-Recht noetig.
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain"),
    ) { uri ->
        if (uri == null) {
            exportNotice = R.string.history_export_cancelled
        } else {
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
                exportNotice = if (written) {
                    R.string.history_export_done
                } else {
                    R.string.history_export_failed
                }
            }
        }
    }

    val filtered = remember(events, category, query) {
        filterHistoryEvents(events, category, query)
    }
    val sections = remember(filtered) {
        // Nur die neuesten Eintraege anzeigen; lange Listen rendern sonst traege.
        groupHistoryEvents(filtered.take(HISTORY_EVENT_LIMIT), LocalDate.now())
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Hero wie im Entwurf: Anzahl der Ereignisse gross, Filter darunter.
        ExpressiveFeature {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.history_events_title), style = MaterialTheme.typography.bodySmall)
                    Text(
                        text = if (events.isEmpty()) stringResource(R.string.tile_no_events) else stringResource(R.string.history_count, filtered.size, events.size),
                        style = MaterialTheme.typography.headlineLarge,
                        fontWeight = FontWeight.Bold,
                    )
                }
                ExpressiveRefreshButton(
                    loading = loading,
                    enabled = !busy,
                    onClick = onRefresh,
                    contentDescription = stringResource(R.string.history_refresh),
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                )
            }
            Text(pcName, style = MaterialTheme.typography.bodyMedium)
        }

        // Filter-Chips nach Kategorie (F1). Die Zuordnung macht historyCategory().
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            historyFilterChips.forEach { chip ->
                ExpressiveChip(
                    label = historyCategoryLabel(chip),
                    selected = category == chip,
                    onClick = { category = chip },
                )
            }
        }

        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text(stringResource(R.string.history_search)) },
            shape = RoundedCornerShape(20.dp),
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton(onClick = { query = "" }) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = stringResource(R.string.history_search_clear),
                        )
                    }
                }
            },
        )

        when {
            events.isEmpty() -> ExpressiveBox {
                if (loading) {
                    ExpressiveLoading(
                        text = stringResource(R.string.history_loading),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    Text(stringResource(R.string.history_empty), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            // Leerzustand je Filter (F1): Filter oder Suche ohne Treffer.
            sections.isEmpty() -> ExpressiveBox {
                Text(stringResource(R.string.history_empty_filter), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            else -> sections.forEach { section ->
                Text(
                    text = historyGroupLabel(section.group),
                    modifier = Modifier.padding(top = 6.dp, start = 4.dp),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                )
                section.events.forEach { event -> HistoryEventCard(event) }
            }
        }

        ExpressiveBox {
            Text(
                text = stringResource(R.string.history_log_title),
                style = MaterialTheme.typography.titleMedium,
            )
            if (loading && logText.isBlank()) {
                ExpressiveLoading(
                    text = stringResource(R.string.history_log_loading),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                SelectionContainer {
                    Text(
                        text = logText,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
                    )
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = onCopy,
                enabled = !busy,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                shape = RoundedCornerShape(24.dp),
            ) { Text(stringResource(R.string.history_copy)) }
            // F2: gefilterten Verlauf als Textdatei speichern (System-Dateidialog).
            OutlinedButton(
                onClick = {
                    pendingExport = historyExportText(
                        pcName = pcName,
                        exportedAt = historyExportTimestamp(LocalDateTime.now()),
                        events = filtered,
                    )
                    exportNotice = 0
                    exportLauncher.launch(historyExportFileName(LocalDate.now()))
                },
                enabled = !busy,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                shape = RoundedCornerShape(24.dp),
            ) { Text(stringResource(R.string.history_export)) }
        }
        if (exportNotice != 0) {
            Text(
                text = stringResource(exportNotice),
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.outline,
            )
        }
    }
}

/** Filter-Chips der Verlauf-Seite in fester Reihenfolge. */
private val historyFilterChips = listOf(
    HistoryCategory.ALL,
    HistoryCategory.CONTROL,
    HistoryCategory.ROUTINE,
    HistoryCategory.PLUGIN,
    HistoryCategory.ERROR,
)

/** Beschriftung eines Filter-Chips (Texte in `strings.xml`). */
@Composable
private fun historyCategoryLabel(category: HistoryCategory): String = when (category) {
    HistoryCategory.CONTROL -> stringResource(R.string.history_filter_control)
    HistoryCategory.ROUTINE -> stringResource(R.string.history_filter_routine)
    HistoryCategory.PLUGIN -> stringResource(R.string.history_filter_plugin)
    HistoryCategory.ERROR -> stringResource(R.string.history_filter_error)
    HistoryCategory.ALL, HistoryCategory.OTHER -> stringResource(R.string.history_filter_all)
}

/** Ueberschrift einer Zeitgruppe ("Heute", "Gestern", "Aelter"). */
@Composable
private fun historyGroupLabel(group: HistoryGroup): String = when (group) {
    HistoryGroup.TODAY -> stringResource(R.string.history_group_today)
    HistoryGroup.YESTERDAY -> stringResource(R.string.history_group_yesterday)
    HistoryGroup.OLDER -> stringResource(R.string.history_group_older)
}

/**
 * Eine Ereigniszeile im Verlauf. Fehler (`ok == false`) werden deutlich
 * hervorgehoben: Fehlerfarbe, Warnsymbol und das Kennzeichen "Fehler".
 */
@Composable
private fun HistoryEventCard(event: AgentEvent) {
    val failed = !event.ok
    val colors = MaterialTheme.colorScheme
    val dotColor = if (failed) colors.error else colors.primary
    val cardColor = if (failed) colors.errorContainer.copy(alpha = 0.55f) else colors.surfaceContainerHigh
    // Zeitstrahl wie im Entwurf: Punkt links, Karte rechts, Linie verbindet die Eintraege.
    Row(
        modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(
            modifier = Modifier.width(14.dp).fillMaxHeight(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(18.dp))
            Box(Modifier.size(12.dp).clip(RoundedCornerShape(50)).background(dotColor))
            Box(Modifier.width(2.dp).weight(1f).background(colors.outlineVariant.copy(alpha = 0.8f)))
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(bottom = 8.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(cardColor)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (failed) {
                    Icon(
                        imageVector = Icons.Default.Warning,
                        contentDescription = null,
                        tint = colors.error,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                }
                Text(
                    text = event.action.ifBlank { HISTORY_EXPORT_PLACEHOLDER },
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = if (failed) colors.error else colors.onSurface,
                    modifier = Modifier.weight(1f),
                )
            }
            if (event.detail.isNotBlank()) {
                Text(
                    text = event.detail,
                    fontSize = 13.sp,
                    color = colors.onSurfaceVariant,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = event.time,
                    fontSize = 11.sp,
                    color = colors.onSurfaceVariant,
                )
                if (failed) {
                    Text(
                        text = stringResource(R.string.history_filter_error),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.error,
                    )
                }
            }
        }
    }
}

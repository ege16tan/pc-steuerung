@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class,
    androidx.compose.material3.ExperimentalMaterial3Api::class,
)

package com.example.pcsteuerung

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import rikka.shizuku.Shizuku
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

private const val RELEASE_API =
    "https://api.github.com/repos/ege16tan/pc-steuerung/releases/latest"
private const val APK_ASSET = "app-release.apk"
private const val SHIZUKU_REQUEST_CODE = 4217

private data class AppRelease(
    val tag: String,
    val notes: String,
    val downloadUrl: String,
    val sha256: String?,
)

private object GithubReleases {
    fun latest(): AppRelease {
        val connection = (URL(RELEASE_API).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = 15_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "PC-Steuerung-Android-Updater")
        }
        try {
            if (connection.responseCode !in 200..299) {
                error("GitHub antwortet mit HTTP ${connection.responseCode}.")
            }
            val release = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
            val asset = release.getJSONArray("assets")
                .let { assets -> (0 until assets.length()).map(assets::getJSONObject) }
                .firstOrNull { it.optString("name") == APK_ASSET }
                ?: error("In diesem GitHub-Release fehlt app-release.apk.")
            return AppRelease(
                tag = release.getString("tag_name"),
                notes = release.optString("body").trim(),
                downloadUrl = asset.getString("browser_download_url"),
                sha256 = asset.optString("digest").removePrefix("sha256:")
                    .takeIf { it.length == 64 },
            )
        } finally {
            connection.disconnect()
        }
    }

    fun isNewer(remote: String, installed: String): Boolean =
        compareVersions(remote, installed) > 0

    private fun compareVersions(first: String, second: String): Int {
        fun parts(value: String): Pair<List<Int>, Boolean> {
            val clean = value.trim().removePrefix("v")
            val core = clean.substringBefore('-')
            val numbers = core.split('.').map { it.toIntOrNull() ?: 0 }
            return numbers to !clean.contains('-')
        }
        val (a, stableA) = parts(first)
        val (b, stableB) = parts(second)
        for (index in 0 until maxOf(a.size, b.size)) {
            val delta = (a.getOrElse(index) { 0 }).compareTo(b.getOrElse(index) { 0 })
            if (delta != 0) return delta
        }
        return stableA.compareTo(stableB)
    }

    fun download(context: Context, release: AppRelease, onProgress: (Float) -> Unit): File {
        val directory = File(context.cacheDir, "updates").apply { mkdirs() }
        val file = File(directory, "update.apk")
        val connection = (URL(release.downloadUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            setRequestProperty("User-Agent", "PC-Steuerung-Android-Updater")
            setRequestProperty("Accept", "application/octet-stream")
        }
        try {
            if (connection.responseCode !in 200..299) {
                error("APK-Download fehlgeschlagen (HTTP ${connection.responseCode}).")
            }
            val total = connection.contentLengthLong
            val digest = MessageDigest.getInstance("SHA-256")
            var received = 0L
            connection.inputStream.use { input ->
                file.outputStream().buffered().use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        digest.update(buffer, 0, count)
                        received += count
                        if (total > 0) onProgress((received.toFloat() / total).coerceIn(0f, 1f))
                    }
                }
            }
            val actualHash = digest.digest().joinToString("") { "%02x".format(it) }
            if (release.sha256 != null && !actualHash.equals(release.sha256, ignoreCase = true)) {
                file.delete()
                error("Die Prüfsumme der APK stimmt nicht mit GitHub überein.")
            }
            onProgress(1f)
            return file
        } finally {
            connection.disconnect()
        }
    }
}

private object ShizukuApkInstaller {
    private val mainHandler = Handler(Looper.getMainLooper())

    fun install(context: Context, apk: File, onResult: (String) -> Unit) {
        val externalDir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: error("Gemeinsamer Speicher ist nicht verfügbar.")
        if (!externalDir.exists()) externalDir.mkdirs()
        val shellReadableApk = File(externalDir, "pc-steuerung-update.apk")
        apk.inputStream().use { input ->
            shellReadableApk.outputStream().use(input::copyTo)
        }

        val args = Shizuku.UserServiceArgs(
            ComponentName(context, ShizukuInstallService::class.java)
        ).daemon(false).tag("pc-steuerung-updater").version(1)

        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                val installer =
                    IUpdateInstaller.Stub.asInterface(service)
                Thread {
                    val message = runCatching {
                        installer.install(shellReadableApk.absolutePath)
                    }.getOrElse { "Installation über Shizuku fehlgeschlagen: ${it.message}" }
                    runCatching { Shizuku.unbindUserService(args, this, true) }
                    mainHandler.post { onResult(message) }
                }.start()
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                mainHandler.post { onResult("Shizuku-Verbindung wurde beendet.") }
            }
        }
        Shizuku.bindUserService(args, connection)
    }
}

@Composable
internal fun AppUpdaterPanel(
    versionName: String,
    settings: AppSettings,
    onSettingsChange: (AppSettings) -> Unit,
    highlightKey: String? = null,
) {
    val context = LocalContext.current
    if (context.packageName.endsWith(".preview")) {
        SettingsCard(palette = settings.paletteMode) {
            SettingsInfoRow(
                title = stringResource(R.string.app_name),
                subtitle = stringResource(R.string.set_about_app_sub, versionName),
                icon = ExpressiveIcons.Info,
            )
            SettingsDivider()
            SettingsNote(
                text = stringResource(R.string.preview_update_hint),
                modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 14.dp),
            )
        }
        return
    }
    UpdaterActivePanel(
        versionName = versionName,
        settings = settings,
        onSettingsChange = onSettingsChange,
        highlightKey = highlightKey,
    )
}

@Composable
private fun UpdaterActivePanel(
    versionName: String,
    settings: AppSettings,
    onSettingsChange: (AppSettings) -> Unit,
    highlightKey: String?,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var release by remember { mutableStateOf<AppRelease?>(null) }
    var checkedOnce by remember { mutableStateOf(false) }
    var checking by remember { mutableStateOf(false) }
    var checkFailed by remember { mutableStateOf(false) }
    var downloading by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var apkFile by remember { mutableStateOf<File?>(null) }
    var installStatus by remember { mutableStateOf<String?>(null) }
    var installFailed by remember { mutableStateOf(false) }
    var permissionGranted by remember {
        mutableStateOf(
            runCatching {
                Shizuku.pingBinder() &&
                    Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
            }.getOrDefault(false),
        )
    }
    var waitingForShizukuPermission by remember { mutableStateOf(false) }
    var pendingShizukuApk by remember { mutableStateOf<File?>(null) }
    var showMethodSheet by remember { mutableStateOf(false) }
    var pendingInstall by remember { mutableStateOf<AppRelease?>(null) }
    var shizukuRunning by remember { mutableStateOf(false) }
    val methodSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    LaunchedEffect(settings.updateInstallMethod, showMethodSheet) {
        shizukuRunning = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
    }

    fun applyInstallResult(result: String) {
        val ok = result.contains("installiert", ignoreCase = true) &&
            !result.contains("fehlgeschlagen", ignoreCase = true)
        if (ok) {
            installFailed = false
            installStatus = result
            release = null
            checkedOnce = false
            apkFile = null
        } else {
            installFailed = true
            installStatus = null
        }
    }

    DisposableEffect(Unit) {
        val listener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
            if (requestCode == SHIZUKU_REQUEST_CODE) {
                permissionGranted = grantResult == PackageManager.PERMISSION_GRANTED
                if (permissionGranted) {
                    pendingShizukuApk?.let { file ->
                        waitingForShizukuPermission = false
                        installFailed = false
                        installStatus = context.getString(R.string.set_updates_installing_shizuku)
                        ShizukuApkInstaller.install(context, file) { result -> applyInstallResult(result) }
                    } ?: run {
                        waitingForShizukuPermission = false
                    }
                } else {
                    waitingForShizukuPermission = false
                    installFailed = true
                    installStatus = null
                }
            }
        }
        Shizuku.addRequestPermissionResultListener(listener)
        onDispose { Shizuku.removeRequestPermissionResultListener(listener) }
    }

    fun installWithSelectedMethod(file: File) {
        installFailed = false
        installStatus = null
        when (settings.updateInstallMethod) {
            UpdateInstallMethod.SYSTEM -> {
                try {
                    if (!context.packageManager.canRequestPackageInstalls()) {
                        context.startActivity(
                            Intent(
                                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                Uri.parse("package:${context.packageName}"),
                            ),
                        )
                        installStatus = "Bitte Installationen aus dieser Quelle erlauben und danach erneut tippen."
                        return
                    }
                    val uri = FileProvider.getUriForFile(
                        context,
                        "${context.packageName}.fileprovider",
                        file,
                    )
                    context.startActivity(
                        Intent(Intent.ACTION_VIEW).apply {
                            setDataAndType(uri, "application/vnd.android.package-archive")
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        },
                    )
                    installStatus = "Android-Installationsdialog wurde geöffnet."
                } catch (error: Exception) {
                    installFailed = true
                    installStatus = null
                }
            }

            UpdateInstallMethod.SHIZUKU -> {
                if (!Shizuku.pingBinder()) {
                    return
                }
                if (!permissionGranted) {
                    pendingShizukuApk = file
                    waitingForShizukuPermission = true
                    Shizuku.requestPermission(SHIZUKU_REQUEST_CODE)
                    return
                }
                installStatus = context.getString(R.string.set_updates_installing_shizuku)
                ShizukuApkInstaller.install(context, file) { result -> applyInstallResult(result) }
            }
        }
    }

    fun checkUpdates() {
        if (checking || downloading) return
        checking = true
        checkFailed = false
        checkedOnce = false
        release = null
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { GithubReleases.latest() } }
                .onSuccess { found ->
                    release = found
                    checkedOnce = true
                }
                .onFailure {
                    checkFailed = true
                    checkedOnce = true
                }
            checking = false
        }
    }

    fun beginInstall(found: AppRelease) {
        if (downloading || waitingForShizukuPermission) return
        val existing = apkFile
        if (existing != null) {
            installWithSelectedMethod(existing)
            return
        }
        downloading = true
        progress = 0f
        installFailed = false
        installStatus = null
        scope.launch {
            val file = runCatching {
                withContext(Dispatchers.IO) {
                    GithubReleases.download(context, found) { value ->
                        scope.launch { progress = value }
                    }
                }
            }.getOrNull()
            downloading = false
            if (file == null) {
                installFailed = true
                installStatus = null
            } else {
                apkFile = file
                installWithSelectedMethod(file)
            }
        }
    }

    val found = release
    val hasUpdate = found != null && GithubReleases.isNewer(found.tag, versionName)
    val hasStatus = checking || checkFailed || checkedOnce || downloading || installFailed ||
        installStatus != null

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        SettingsCard(palette = settings.paletteMode) {
            SettingsInfoRow(
                title = stringResource(R.string.app_name),
                subtitle = stringResource(R.string.set_about_app_sub, versionName),
                icon = ExpressiveIcons.Info,
            )
            SettingsDivider()
            if (hasStatus) {
                Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                    when {
                        checking -> Text(
                            text = stringResource(R.string.set_updates_checking),
                            fontSize = 14.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )

                        downloading -> {
                            Text(
                                text = stringResource(R.string.set_updates_downloading),
                                fontSize = 14.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            LinearWavyProgressIndicator(
                                progress = { progress },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }

                        checkFailed -> Text(
                            text = stringResource(R.string.set_updates_failed),
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )

                        hasUpdate && found != null -> Text(
                            text = stringResource(R.string.set_updates_available, found.tag),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.primary,
                        )

                        checkedOnce -> Text(
                            text = stringResource(R.string.set_updates_current),
                            fontSize = 14.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (installFailed) {
                        if (checking || downloading || checkFailed || checkedOnce) Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = stringResource(R.string.set_updates_install_failed),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.error,
                        )
                    } else if (installStatus != null) {
                        if (checking || downloading || checkFailed || checkedOnce) Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = installStatus!!,
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                SettingsDivider()
            }
            if (hasUpdate && found != null) {
                SettingsActionRow(
                    text = if (waitingForShizukuPermission) {
                        stringResource(R.string.set_updates_waiting_shizuku)
                    } else {
                        stringResource(R.string.set_updates_install)
                    },
                    icon = ExpressiveIcons.Download,
                    onClick = { pendingInstall = found },
                    enabled = !downloading && !waitingForShizukuPermission && !checking,
                    loading = downloading,
                )
            } else {
                SettingsActionRow(
                    text = stringResource(R.string.set_updates_check),
                    icon = Icons.Default.Refresh,
                    onClick = { checkUpdates() },
                    enabled = !checking && !downloading,
                    loading = checking,
                )
            }
        }

        SettingsCard(palette = settings.paletteMode) {
            SettingsNavRow(
                title = stringResource(R.string.set_updates_install_method),
                trailingText = stringResource(
                    if (settings.updateInstallMethod == UpdateInstallMethod.SHIZUKU) {
                        R.string.set_updates_method_shizuku
                    } else {
                        R.string.set_updates_method_system
                    },
                ),
                onClick = { showMethodSheet = true },
                highlighted = highlightKey == "install_method",
            )
            if (settings.updateInstallMethod == UpdateInstallMethod.SHIZUKU && !shizukuRunning) {
                SettingsDivider()
                Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {
                    Text(
                        text = stringResource(R.string.set_updates_shizuku_missing),
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(
                        onClick = {
                            onSettingsChange(settings.copy(updateInstallMethod = UpdateInstallMethod.SYSTEM))
                        },
                        modifier = Modifier.heightIn(min = 48.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp),
                    ) {
                        Text(stringResource(R.string.set_updates_use_system))
                    }
                }
            }
        }
    }

    pendingInstall?.let { target ->
        val methodLabel = stringResource(
            if (settings.updateInstallMethod == UpdateInstallMethod.SHIZUKU) {
                R.string.set_updates_method_shizuku
            } else {
                R.string.set_updates_method_system
            },
        )
        AlertDialog(
            onDismissRequest = { pendingInstall = null },
            title = { Text(stringResource(R.string.set_updates_confirm_title)) },
            text = {
                Text(stringResource(R.string.set_updates_confirm_text, target.tag, methodLabel))
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingInstall = null
                    beginInstall(target)
                }) {
                    Text(stringResource(R.string.set_updates_confirm_apply))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingInstall = null }) {
                    Text(stringResource(R.string.settings_reset_cancel))
                }
            },
        )
    }

    if (showMethodSheet) {
        ModalBottomSheet(
            onDismissRequest = { showMethodSheet = false },
            sheetState = methodSheetState,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
            ) {
                Text(
                    text = stringResource(R.string.set_updates_install_method),
                    fontSize = 20.sp,
                    lineHeight = 26.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(start = 12.dp, bottom = 8.dp),
                )
                SettingsRadioRow(
                    title = stringResource(R.string.set_updates_method_system),
                    subtitle = stringResource(R.string.set_updates_method_system_sub),
                    selected = settings.updateInstallMethod == UpdateInstallMethod.SYSTEM,
                    onClick = {
                        onSettingsChange(settings.copy(updateInstallMethod = UpdateInstallMethod.SYSTEM))
                        showMethodSheet = false
                    },
                )
                SettingsRadioRow(
                    title = stringResource(R.string.set_updates_method_shizuku),
                    subtitle = stringResource(R.string.set_updates_method_shizuku_sub),
                    selected = settings.updateInstallMethod == UpdateInstallMethod.SHIZUKU,
                    onClick = {
                        onSettingsChange(settings.copy(updateInstallMethod = UpdateInstallMethod.SHIZUKU))
                        showMethodSheet = false
                    },
                )
            }
        }
    }
}


/** Shizuku startet diese Binder-Klasse mit Shell- oder Root-Rechten. */
class ShizukuInstallService : IUpdateInstaller.Stub() {
    override fun install(apkPath: String): String {
        val process = ProcessBuilder("pm", "install", "-r", apkPath)
            .redirectErrorStream(true)
            .start()
        val output = process.inputStream.bufferedReader().use { it.readText() }.trim()
        val exitCode = process.waitFor()
        return if (exitCode == 0 && output.contains("Success", ignoreCase = true)) {
            "Update über Shizuku installiert. Öffne die App erneut."
        } else {
            "Shizuku-Installation fehlgeschlagen: ${output.ifBlank { "Exit-Code $exitCode" }}"
        }
    }
}

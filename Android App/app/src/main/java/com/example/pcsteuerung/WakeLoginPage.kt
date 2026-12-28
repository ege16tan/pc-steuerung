@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package com.example.pcsteuerung

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Aktionsseite "Wake & Login" (ADR-002), Material-3-Expressive-Aufbau:
 *  - grosse Farbflaeche oben: Geraet, Erreichbarkeit und "Jetzt wecken (WoL)".
 *  - Karte "Einmalige Anmeldung": Status, 3-Schritt-Zeitleiste, Zugangsdaten
 *    und die Vormerken/Aufheben-Aktionen.
 *  - Karte "Risiko": unveraenderter Hinweis zur Klartext-Uebertragung.
 *
 * Zwei bewusst getrennte Aktionen:
 *  - "Fuer naechsten Start vormerken" setzt den One-Shot-Auto-Login ueber
 *    `POST /auto-logon`; das geht nur, solange der PC laeuft und der Agent
 *    antwortet.
 *  - "Jetzt wecken" schickt nur das Magic Packet (WoL, `doWake`). Nach einem
 *    kalten Start ist der Agent erst erreichbar, wenn Windows bereits
 *    angemeldet ist - deshalb ist das Vormerken der erste Schritt.
 */
@Composable
fun WakeLoginPage(
    status: AutoLogonStatus?,
    loading: Boolean,
    busy: Boolean,
    user: String,
    onUserChange: (String) -> Unit,
    password: String,
    onPasswordChange: (String) -> Unit,
    remember: Boolean,
    onRememberChange: (Boolean) -> Unit,
    allowInsecure: Boolean,
    onAllowInsecureChange: (Boolean) -> Unit,
    onRefresh: () -> Unit,
    onArm: () -> Unit,
    onDisarm: () -> Unit,
    onWake: () -> Unit,
) {
    var showPassword by remember { mutableStateOf(false) }
    val armed = status?.enabled == true
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current

    // Geraetename nur lesend aus dem aktiven Profil; ein fehlendes Profil oder
    // ein Keystore-Problem darf die Seite nicht aufhalten. Das Entschluesseln
    // laeuft im IO-Kontext und wird bei Status-/Ladeaenderungen neu gelesen,
    // damit der Name nach Profilwechsel oder Umbenennung nicht veraltet.
    var deviceName by remember { mutableStateOf("") }
    LaunchedEffect(status, loading) {
        deviceName = withContext(Dispatchers.IO) {
            runCatching { ProfileStore.active(context)?.name }.getOrNull().orEmpty().trim()
        }
    }
    // Der Auto-Login-Status kommt nur von einem erreichbaren Agenten; bleibt er
    // aus, gilt der PC als offline (waehrend des ersten Ladens: noch offen).
    val pcOnline = status != null
    val pcStatusText = when {
        pcOnline -> "PC ist an"
        loading -> stringResource(R.string.autologon_state_loading)
        else -> "PC ist offline"
    }

    fun stepState(index: Int): WakeStepState = when {
        armed && index == 0 -> WakeStepState.DONE
        index == if (armed) 1 else 0 -> WakeStepState.CURRENT
        else -> WakeStepState.PENDING
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // ---------------- Farbflaeche: Geraet + Wecken ----------------
        ExpressiveFeature(
            color = colors.primaryContainer,
            contentColor = colors.onPrimaryContainer,
        ) {
            Text(
                text = "Wake-on-LAN",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = deviceName.ifEmpty { "Mein PC" },
                style = MaterialTheme.typography.headlineLarge,
                fontWeight = FontWeight.Bold,
            )
            Row(
                modifier = Modifier.padding(top = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(
                            if (pcOnline) colors.primary
                            else colors.onPrimaryContainer.copy(alpha = 0.45f),
                        ),
                )
                Text(
                    text = pcStatusText,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = onWake,
                enabled = !busy,
                shape = RoundedCornerShape(28.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.primary,
                    contentColor = colors.onPrimary,
                ),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp),
            ) {
                Text(
                    text = stringResource(R.string.autologon_wake),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Text(
                text = stringResource(R.string.autologon_wake_hint),
                style = MaterialTheme.typography.bodySmall,
            )
        }

        // ---------------- Einmalige Anmeldung ----------------
        ExpressiveHeading(text = "Einmalige Anmeldung")
        ExpressiveBox {
            // Statuszeile: Zustand + Pruefen/Laden
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = when {
                        loading && status == null ->
                            stringResource(R.string.autologon_state_loading)
                        status == null ->
                            stringResource(R.string.autologon_state_unknown)
                        armed -> stringResource(R.string.autologon_state_armed)
                        else -> stringResource(R.string.autologon_state_off)
                    },
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = if (armed) colors.primary else colors.onSurface,
                    modifier = Modifier.weight(1f),
                )
                if (loading) {
                    LoadingIndicator(
                        modifier = Modifier.size(30.dp),
                        color = colors.primary,
                    )
                } else {
                    TextButton(
                        onClick = onRefresh,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(stringResource(R.string.check_now))
                    }
                }
            }
            if (status != null || !loading) {
                Text(
                    text = when {
                        status == null -> stringResource(R.string.autologon_not_supported)
                        armed -> stringResource(R.string.autologon_sub_armed)
                        else -> stringResource(R.string.autologon_sub_off)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                )
            }
            if (status != null) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = colors.secondaryContainer,
                    contentColor = colors.onSecondaryContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.autologon_user_label) + ": " +
                                status.user.ifBlank { "—" },
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = stringResource(
                                R.string.autologon_count,
                                status.count?.toString()
                                    ?: stringResource(R.string.autologon_count_none),
                            ),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
            if (status?.taskReady == false) {
                // Wichtiger Admin-Hinweis, tonal statt schreiend rot: der
                // naechste konkrete Schritt steht als eigene Zeile davor.
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = colors.tertiaryContainer,
                    contentColor = colors.onTertiaryContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.autologon_next_step),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = stringResource(R.string.autologon_task_missing),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }

            // Ablauf: 3 Schritte, senkrecht verbunden
            Text(
                text = stringResource(R.string.autologon_flow),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp),
            )
            Column(modifier = Modifier.fillMaxWidth()) {
                WakeTimelineStep(
                    number = 1,
                    title = "Am PC vormerken",
                    caption = "Solange der PC läuft und der Agent antwortet.",
                    state = stepState(0),
                    last = false,
                )
                WakeTimelineStep(
                    number = 2,
                    title = "PC herunterfahren",
                    caption = "Windows beendet die Sitzung.",
                    state = stepState(1),
                    last = false,
                )
                WakeTimelineStep(
                    number = 3,
                    title = "Mit dem Handy wecken",
                    caption = "Windows meldet sich einmalig selbst an.",
                    state = stepState(2),
                    last = true,
                )
            }

            HorizontalDivider(color = colors.outlineVariant)

            // Zugangsdaten (unveraenderte Eingaben und Schalter)
            Text(
                text = "Zugangsdaten",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.onSurface,
            )
            OutlinedTextField(
                value = user,
                onValueChange = onUserChange,
                label = { Text(stringResource(R.string.autologon_user_label)) },
                placeholder = { Text(stringResource(R.string.autologon_user_hint)) },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = password,
                onValueChange = onPasswordChange,
                label = { Text(stringResource(R.string.autologon_password_label)) },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                visualTransformation = if (showPassword) {
                    VisualTransformation.None
                } else {
                    PasswordVisualTransformation()
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                trailingIcon = {
                    TextButton(
                        onClick = { showPassword = !showPassword },
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(
                            text = if (showPassword) {
                                stringResource(R.string.password_hide)
                            } else {
                                stringResource(R.string.password_show)
                            },
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )

            SwitchRow(
                checked = remember,
                onCheckedChange = onRememberChange,
                title = stringResource(R.string.autologon_remember),
                hint = stringResource(R.string.autologon_remember_hint),
            )
            SwitchRow(
                checked = allowInsecure,
                onCheckedChange = onAllowInsecureChange,
                title = stringResource(R.string.autologon_allow_insecure),
                hint = stringResource(R.string.autologon_warning),
            )

            Button(
                onClick = onArm,
                enabled = !busy && allowInsecure,
                shape = RoundedCornerShape(28.dp),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp),
            ) {
                Text(
                    text = stringResource(R.string.autologon_arm),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            OutlinedButton(
                onClick = onDisarm,
                enabled = !busy && armed,
                shape = RoundedCornerShape(28.dp),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp),
            ) {
                Text(
                    text = stringResource(R.string.autologon_disarm),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }

        // ---------------- Risiko ----------------
        ExpressiveHeading(text = "Risiko")
        ExpressiveBox {
            Text(
                text = stringResource(R.string.autologon_warning),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
        }
    }
}

/** Zustand eines Schritts in der Wake-Zeitleiste. */
private enum class WakeStepState { DONE, CURRENT, PENDING }

/**
 * Ein Schritt der senkrechten Zeitleiste: Nummer/Check im Kreis, darunter der
 * Verbinder zum naechsten Schritt. Der Verbinder fuellt die Zeilenhoehe, damit
 * die Linie auch bei umgebrochener Beschreibung bis zum naechsten Kreis reicht.
 */
@Composable
private fun WakeTimelineStep(
    number: Int,
    title: String,
    caption: String,
    state: WakeStepState,
    last: Boolean,
) {
    val colors = MaterialTheme.colorScheme
    val active = state != WakeStepState.PENDING
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min),
    ) {
        Column(
            modifier = Modifier
                .width(32.dp)
                .fillMaxHeight(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(if (active) colors.primary else colors.surfaceContainerHigh)
                    .border(
                        width = if (active) 0.dp else 1.5.dp,
                        color = if (active) colors.primary else colors.outline,
                        shape = CircleShape,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                if (state == WakeStepState.DONE) {
                    Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = null,
                        tint = colors.onPrimary,
                        modifier = Modifier.size(18.dp),
                    )
                } else {
                    Text(
                        text = number.toString(),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = if (active) colors.onPrimary else colors.onSurfaceVariant,
                    )
                }
            }
            if (!last) {
                Box(
                    modifier = Modifier
                        .width(2.dp)
                        .weight(1f)
                        .padding(vertical = 4.dp)
                        .background(colors.outlineVariant),
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(top = 3.dp, bottom = if (last) 0.dp else 16.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                color = if (active) colors.onSurface else colors.onSurfaceVariant,
            )
            Text(
                text = caption,
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
        }
    }
}

/** Schalter mit Titel und erklaerendem Hinweis; die ganze Zeile ist die Touch-Flaeche. */
@Composable
private fun SwitchRow(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    title: String,
    hint: String,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .toggleable(
                value = checked,
                role = Role.Switch,
                onValueChange = onCheckedChange,
            )
            .padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = hint,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(12.dp))
        // Semantik/Aktion liegen auf der Zeile (toggleable), nicht doppelt auf dem Switch.
        Switch(checked = checked, onCheckedChange = null)
    }
}

package com.example.pcsteuerung

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Aktionsseite "Wake & Login" (ADR-002).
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
    simulate: Boolean?,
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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(
            text = stringResource(R.string.page_wake_login_title),
            fontSize = 30.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground,
        )

        // ---------------- Status ----------------
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = stringResource(R.string.autologon_section_status),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.outline,
                )
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = when {
                                loading && status == null ->
                                    stringResource(R.string.autologon_state_loading)
                                status == null ->
                                    stringResource(R.string.autologon_state_unknown)
                                armed -> stringResource(R.string.autologon_state_armed)
                                else -> stringResource(R.string.autologon_state_off)
                            },
                            fontSize = 24.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (armed) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                        )
                        Text(
                            text = when {
                                status == null -> stringResource(R.string.autologon_not_supported)
                                armed -> stringResource(R.string.autologon_sub_armed)
                                else -> stringResource(R.string.autologon_sub_off)
                            },
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.outline,
                        )
                    }
                    if (loading) {
                        CircularProgressIndicator(
                            modifier = Modifier.width(22.dp).height(22.dp),
                            strokeWidth = 2.dp,
                        )
                    } else {
                        TextButton(onClick = onRefresh) {
                            Text(stringResource(R.string.check_now), fontSize = 12.sp)
                        }
                    }
                }
                if (status != null) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = stringResource(R.string.autologon_user_label) + ": " +
                            status.user.ifBlank { "—" },
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = stringResource(
                            R.string.autologon_count,
                            status.count?.toString()
                                ?: stringResource(R.string.autologon_count_none),
                        ),
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (status?.taskReady == false) {
                    Spacer(Modifier.height(10.dp))
                    // Wichtiger Admin-Hinweis, aber tonal statt schreiend rot:
                    // der naechste konkrete Schritt steht als eigene Zeile davor.
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.autologon_next_step),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.75f),
                            )
                            Text(
                                text = stringResource(R.string.autologon_task_missing),
                                fontSize = 13.sp,
                                lineHeight = 18.sp,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                        }
                    }
                }
                if (simulate == true) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.autologon_simulated),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }

        // ---------------- Vormerken ----------------
        Text(
            text = stringResource(R.string.autologon_section_arm),
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.outline,
            modifier = Modifier.padding(start = 4.dp),
        )
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = stringResource(R.string.autologon_flow),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = user,
                    onValueChange = onUserChange,
                    label = { Text(stringResource(R.string.autologon_user_label)) },
                    placeholder = { Text(stringResource(R.string.autologon_user_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = onPasswordChange,
                    label = { Text(stringResource(R.string.autologon_password_label)) },
                    singleLine = true,
                    visualTransformation = if (showPassword) {
                        VisualTransformation.None
                    } else {
                        PasswordVisualTransformation()
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    trailingIcon = {
                        TextButton(onClick = { showPassword = !showPassword }) {
                            Text(
                                text = if (showPassword) {
                                    stringResource(R.string.password_hide)
                                } else {
                                    stringResource(R.string.password_show)
                                },
                                fontSize = 12.sp,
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
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = stringResource(R.string.autologon_arm),
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                OutlinedButton(
                    onClick = onDisarm,
                    enabled = !busy && armed,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.autologon_disarm))
                }
            }
        }

        // ---------------- Wecken ----------------
        Text(
            text = stringResource(R.string.autologon_section_wake),
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.outline,
            modifier = Modifier.padding(start = 4.dp),
        )
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Button(
                    onClick = onWake,
                    enabled = !busy,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = stringResource(R.string.autologon_wake),
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Text(
                    text = stringResource(R.string.autologon_wake_hint),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // ---------------- Risiko ----------------
        Text(
            text = stringResource(R.string.autologon_section_risk),
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.outline,
            modifier = Modifier.padding(start = 4.dp),
        )
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = stringResource(R.string.autologon_warning),
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp),
            )
        }
    }
}

/**: Schalter mit Titel und erklaerendem Hinweis darunter. */
@Composable
private fun SwitchRow(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    title: String,
    hint: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
) {
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.padding(top = 2.dp),
        )
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = hint,
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.outline,
            )
        }
    }
}

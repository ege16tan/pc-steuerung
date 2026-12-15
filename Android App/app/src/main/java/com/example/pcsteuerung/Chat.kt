package com.example.pcsteuerung

import androidx.compose.foundation.background
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Chat mit dem DSH-Assistenten (DeepSeek Harness) auf dem PC - nur lesend.
 *
 * Vertrag (Kurzform):
 *  GET /chat/sessions
 *    {"sessions":[{"id":"session-...","workspace":"--D-...","updated_at":1797368282878,"title":"..."}]}
 *  GET /chat/messages?session=<id>&limit=80
 *    {"session":{"id":"...","workspace":"...","cwd":"D:\\...","title":"...","updated_at":...},
 *     "messages":[{"role":"user"|"assistant","text":"...","time":<ms>,"seq":N}],"total":43}
 *
 * Die Parser lesen tolerant (opt*): fehlende Felder werden zu leeren Strings bzw.
 * 0, kaputtes JSON oder eine HTTP-Fehlerantwort ("HTTP 404: ...") ergibt eine
 * leere Liste bzw. null. Senden ist bewusst nicht Teil dieser Ansicht.
 */

/** Eine DSH-Sitzung aus `GET /chat/sessions`. */
data class ChatSession(
    val id: String = "",
    val workspace: String = "",
    val updatedAt: Long = 0L,
    val title: String = "",
)

/** Eine Nachricht aus `GET /chat/messages`. */
data class ChatMessage(
    val role: String = "",
    val text: String = "",
    val time: Long = 0L,
    val seq: Long = 0L,
)

/** Antwort von `GET /chat/messages` (Sitzungskopf + letzte Nachrichten). */
data class ChatMessages(
    val sessionId: String = "",
    val title: String = "",
    val cwd: String = "",
    val updatedAt: Long = 0L,
    val messages: List<ChatMessage> = emptyList(),
    val total: Int = 0,
)

/** Text tolerant lesen: fehlend, null oder kein String ergibt "". */
private fun JSONObject.chatText(name: String): String {
    if (!has(name) || isNull(name)) return ""
    return runCatching { optString(name, "") }.getOrDefault("").trim()
}

/** Zahl tolerant lesen (Long, auch als String); alles andere ergibt 0. */
private fun JSONObject.chatLong(name: String): Long = when (val raw = opt(name)) {
    is Number -> raw.toLong()
    is String -> raw.trim().toLongOrNull() ?: 0L
    else -> 0L
}

/** Zahl tolerant lesen (Int, auch als String); sonst [fallback]. */
private fun JSONObject.chatInt(name: String, fallback: Int): Int = when (val raw = opt(name)) {
    is Number -> raw.toInt()
    is String -> raw.trim().toIntOrNull() ?: fallback
    else -> fallback
}

/**
 * Wertet `GET /chat/sessions` aus. Fehlt die Route (HTTP 404), ist die Antwort
 * leer oder unlesbar, kommt eine leere Liste zurueck. Sitzungen ohne ID werden
 * verworfen, weil sie nicht abgefragt werden koennen. Die Reihenfolge des
 * Agenten (neueste zuerst) bleibt erhalten.
 */
fun parseChatSessions(body: String): List<ChatSession> {
    val text = body.trim()
    if (text.isEmpty() || text.startsWith("HTTP ")) return emptyList()
    val json = runCatching { JSONObject(text) }.getOrNull() ?: return emptyList()
    return runCatching {
        val array = json.opt("sessions") as? JSONArray ?: return@runCatching emptyList<ChatSession>()
        val out = ArrayList<ChatSession>(array.length())
        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index) ?: continue
            val id = item.chatText("id")
            if (id.isBlank()) continue
            out.add(
                ChatSession(
                    id = id,
                    workspace = item.chatText("workspace"),
                    updatedAt = item.chatLong("updated_at"),
                    title = item.chatText("title"),
                )
            )
        }
        out
    }.getOrDefault(emptyList())
}

/**
 * Wertet `GET /chat/messages` aus. HTTP-Fehler und kaputtes JSON ergeben null
 * (die Oberflaeche zeigt dann "nicht verfuegbar"). Fehlende Felder sind leer
 * bzw. 0; Eintraege ohne Text werden verworfen. Die Reihenfolge des Agenten
 * bleibt erhalten (die Oberflaeche zeigt die letzte Nachricht unten an).
 */
fun parseChatMessages(body: String): ChatMessages? {
    val text = body.trim()
    if (text.isEmpty() || text.startsWith("HTTP ")) return null
    val json = runCatching { JSONObject(text) }.getOrNull() ?: return null
    return runCatching {
        val session = json.opt("session") as? JSONObject
        val array = json.opt("messages") as? JSONArray
        val messages = ArrayList<ChatMessage>(array?.length() ?: 0)
        if (array != null) {
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val rawText = item.opt("text") as? String ?: continue
                if (rawText.isBlank()) continue
                messages.add(
                    ChatMessage(
                        role = item.chatText("role").lowercase(Locale.ROOT),
                        text = rawText,
                        time = item.chatLong("time"),
                        seq = item.chatLong("seq"),
                    )
                )
            }
        }
        ChatMessages(
            sessionId = session?.chatText("id").orEmpty(),
            title = session?.chatText("title").orEmpty(),
            cwd = session?.chatText("cwd").orEmpty(),
            updatedAt = session?.chatLong("updated_at") ?: 0L,
            messages = messages,
            total = json.chatInt("total", messages.size),
        )
    }.getOrNull()
}

/** Zeitstempel als "HH:mm" in der Geraetezeitzone; 0 oder negativ ergibt "". */
fun chatTimeText(timeMs: Long): String {
    if (timeMs <= 0L) return ""
    return SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(timeMs))
}

/** Ergebnis eines Abfragezyklus, damit die IO-Arbeit gebuendelt bleibt. */
private data class ChatPoll(
    val sessions: List<ChatSession>?,
    val detail: ChatMessages?,
    val unavailable: Boolean,
)

private const val CHAT_POLL_MS = 2000L
private const val CHAT_LIMIT = 80

/**
 * Live-Ansicht der DSH-Unterhaltung. Fragt nur nach, solange die Ansicht
 * sichtbar ist (LaunchedEffect + repeatOnLifecycle(STARTED)): alle 2 s werden
 * die Sitzungen und die Nachrichten der gewaehlten Sitzung gelesen. Beim
 * Verlassen der Seite bricht der Effekt die Schleife ab.
 *
 * [baseUrl] und [authHeader] werden vom Aufrufer aus dem aktiven Profil
 * geliefert; der blockierende [httpCall] laeuft auf Dispatchers.IO.
 */
@Composable
fun ChatScreen(baseUrl: String, authHeader: () -> AuthHeader?) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentAuth by rememberUpdatedState(authHeader)

    var sessions by remember(baseUrl) { mutableStateOf<List<ChatSession>>(emptyList()) }
    // null = Default: die erste (neueste) Sitzung aus /chat/sessions.
    var selectedId by remember(baseUrl) { mutableStateOf<String?>(null) }
    var detail by remember(baseUrl) { mutableStateOf<ChatMessages?>(null) }
    var loading by remember(baseUrl) { mutableStateOf(true) }
    var unavailable by remember(baseUrl) { mutableStateOf(false) }
    var live by remember(baseUrl) { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }

    val current = sessions.firstOrNull { it.id == selectedId } ?: sessions.firstOrNull()
    // Nur Nachrichten anzeigen, die zur sichtbaren Sitzung gehoeren (kein
    // kurzes Aufblitzen der alten Unterhaltung nach einem Sitzungswechsel).
    val shownDetail = detail?.takeIf { loaded ->
        current != null && (loaded.sessionId.isBlank() || loaded.sessionId == current.id)
    }
    val messages = shownDetail?.messages.orEmpty()

    LaunchedEffect(baseUrl, selectedId, lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                val auth = currentAuth()
                val wanted = selectedId
                val result = withContext(Dispatchers.IO) {
                    val sessionsBody = try {
                        httpCall(baseUrl, "/chat/sessions", auth)
                    } catch (e: Exception) {
                        null
                    }
                    if (sessionsBody == null || sessionsBody.startsWith("HTTP ")) {
                        return@withContext ChatPoll(sessions = null, detail = null, unavailable = true)
                    }
                    val loaded = parseChatSessions(sessionsBody)
                    if (loaded.isEmpty()) {
                        return@withContext ChatPoll(sessions = loaded, detail = null, unavailable = false)
                    }
                    val effective = loaded.firstOrNull { it.id == wanted } ?: loaded.first()
                    val path = "/chat/messages?session=" +
                        URLEncoder.encode(effective.id, "UTF-8") + "&limit=$CHAT_LIMIT"
                    val body = try {
                        httpCall(baseUrl, path, auth)
                    } catch (e: Exception) {
                        null
                    }
                    val parsed = if (body == null) null else parseChatMessages(body)
                    ChatPoll(sessions = loaded, detail = parsed, unavailable = parsed == null)
                }
                sessions = result.sessions ?: sessions
                if (result.unavailable) {
                    // Fehler: alte Nachrichten nicht faelschlich als aktuell zeigen.
                    detail = null
                    unavailable = true
                    live = false
                } else {
                    detail = result.detail
                    unavailable = false
                    live = result.detail != null
                }
                loading = false
                delay(CHAT_POLL_MS)
            }
        }
    }

    // Bei neuen Nachrichten (auch beim ersten Laden) zur letzten Nachricht scrollen.
    val listState = rememberLazyListState()
    val lastMessage = messages.lastOrNull()
    LaunchedEffect(current?.id, messages.size, lastMessage?.seq, lastMessage?.text) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.lastIndex)
        }
    }
    // Sanft atmender Live-Punkt, solange die Abfrage erfolgreich ist.
    val livePulse by rememberInfiniteTransition(label = "chatLivePulse").animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "chatLivePulseAlpha",
    )

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        // Dezenter Live-Hinweis: Punkt farbig, solange die letzte Abfrage geklappt hat.
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(
                        if (live) MaterialTheme.colorScheme.primary.copy(alpha = livePulse)
                        else MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
                    )
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = stringResource(R.string.chat_live),
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.outline,
            )
        }

        // Sitzungswahl: Titel der aktuellen Sitzung als Knopf, Menue mit allen Sitzungen.
        Box(modifier = Modifier.fillMaxWidth().padding(top = 2.dp)) {
            val currentTitle = current?.let { sessionLabel(it) } ?: stringResource(R.string.chat_title)
            TextButton(
                onClick = { menuOpen = true },
                enabled = sessions.isNotEmpty(),
                contentPadding = PaddingValues(horizontal = 0.dp, vertical = 4.dp),
            ) {
                Text(
                    text = currentTitle,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Icon(
                    imageVector = Icons.Default.ArrowDropDown,
                    contentDescription = stringResource(R.string.chat_sessions),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                sessions.forEach { session ->
                    DropdownMenuItem(
                        text = {
                            Column {
                                Text(
                                    text = sessionLabel(session),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (session.workspace.isNotBlank()) {
                                    Text(
                                        text = session.workspace,
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.outline,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        },
                        onClick = {
                            menuOpen = false
                            // Sofort neu laden; alte Nachrichten bis zur Antwort ausblenden.
                            selectedId = session.id
                            detail = null
                            loading = true
                        },
                    )
                }
            }
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when {
                loading && detail == null && !unavailable -> {
                    Column(
                        modifier = Modifier.align(Alignment.Center),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 3.dp)
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = stringResource(R.string.chat_loading),
                            color = MaterialTheme.colorScheme.outline,
                            fontSize = 13.sp,
                        )
                    }
                }

                unavailable -> {
                    Text(
                        text = stringResource(R.string.chat_unavailable),
                        modifier = Modifier.align(Alignment.Center).padding(horizontal = 16.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 14.sp,
                        textAlign = TextAlign.Center,
                    )
                }

                sessions.isEmpty() || messages.isEmpty() -> {
                    Text(
                        text = stringResource(
                            if (sessions.isEmpty()) R.string.chat_no_sessions else R.string.chat_empty
                        ),
                        modifier = Modifier.align(Alignment.Center).padding(horizontal = 24.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 14.sp,
                        textAlign = TextAlign.Center,
                    )
                }

                else -> {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(top = 6.dp, bottom = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(
                            items = messages,
                            key = { message -> "${message.seq}:${message.role}:${message.time}" },
                        ) { message ->
                            ChatBubble(message, Modifier.animateItem())
                        }
                    }
                }
            }
        }

        // Bewusst kein Eingabefeld: Senden an den Assistenten folgt spaeter.
        Text(
            text = stringResource(R.string.chat_readonly_hint),
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            color = MaterialTheme.colorScheme.outline,
            fontSize = 11.sp,
            textAlign = TextAlign.Center,
        )
    }
}

/** Titel einer Sitzung; ohne Titel ein kurzer Fallback aus der ID. */
@Composable
private fun sessionLabel(session: ChatSession): String {
    if (session.title.isNotBlank()) return session.title
    val short = if (session.id.length > 8) session.id.takeLast(8) else session.id
    return stringResource(R.string.chat_session_fallback, short)
}

/** Eine Nachricht als Blase: `user` rechts, `assistant` links. */
@Composable
private fun ChatBubble(message: ChatMessage, modifier: Modifier = Modifier) {
    val fromUser = message.role == "user"
    val bubbleColor = if (fromUser) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val textColor = if (fromUser) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    val shape = if (fromUser) {
        RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 18.dp, bottomEnd = 6.dp)
    } else {
        RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 6.dp, bottomEnd = 18.dp)
    }
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = if (fromUser) Arrangement.End else Arrangement.Start,
    ) {
        Surface(
            modifier = Modifier.weight(0.86f, fill = false),
            shape = shape,
            color = bubbleColor,
            contentColor = textColor,
        ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                SelectionContainer {
                    Text(text = message.text, fontSize = 14.sp, color = textColor)
                }
                val time = chatTimeText(message.time)
                if (time.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = time,
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.align(Alignment.End),
                    )
                }
            }
        }
    }
}

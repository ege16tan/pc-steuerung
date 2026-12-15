package com.example.pcsteuerung

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Chat mit dem DSH-Assistenten (DeepSeek Harness) auf dem PC - lesen und senden.
 *
 * Vertrag (Kurzform):
 *  GET /chat/sessions
 *    {"sessions":[{"id":"session-...","workspace":"--D-...","updated_at":1797368282878,"title":"..."}]}
 *  GET /chat/messages?session=<id>&limit=80
 *    {"session":{"id":"...","workspace":"...","cwd":"D:\\...","title":"...","updated_at":...},
 *     "messages":[{"role":"user"|"assistant","text":"...","time":<ms>,"seq":N}],"total":43}
 *  POST /chat/send (nur admin)
 *    Body {"sessionId":"...","text":"..."} -> {"ok":true}; Fehler {"detail":"..."}
 *    (400 ungueltig, 502 Bruecke lehnt ab, 503 Bruecke nicht erreichbar).
 *
 * Die Parser lesen tolerant (opt*): fehlende Felder werden zu leeren Strings bzw.
 * 0, kaputtes JSON oder eine HTTP-Fehlerantwort ("HTTP 404: ...") ergibt eine
 * leere Liste bzw. null.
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
    val working: Boolean = false,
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
            working = json.optBoolean("working", false),
        )
    }.getOrNull()
}

/** Zeitstempel als "HH:mm" in der Geraetezeitzone; 0 oder negativ ergibt "". */
fun chatTimeText(timeMs: Long): String {
    if (timeMs <= 0L) return ""
    return SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(timeMs))
}

/**
 * Extrahiert die Fehlermeldung aus einer Antwort von `httpCall` fuer
 * `POST /chat/send`: `HTTP <code>: {"detail":"..."}` ergibt das getrimmte
 * `detail` (einzeilig, max. 300 Zeichen). Alles andere (kein JSON, fehlendes
 * oder leeres `detail`, reiner HTTP-Text) ergibt "", damit die Oberflaeche
 * einen knappen Standardtext zeigt. Wirft nie.
 */
fun parseChatSendError(body: String): String {
    val text = body.trim()
    if (text.isEmpty()) return ""
    val payload = if (text.startsWith("HTTP ")) {
        val colon = text.indexOf(':')
        if (colon < 0) return ""
        text.substring(colon + 1).trim()
    } else {
        text
    }
    if (!payload.startsWith("{")) return ""
    val json = runCatching { JSONObject(payload) }.getOrNull() ?: return ""
    val raw = when (val detail = json.opt("detail")) {
        is String -> detail
        is Number, is Boolean -> detail.toString()
        else -> return ""
    }
    val cleaned = raw.map { if (it.isISOControl()) ' ' else it }.joinToString("")
        .split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
    return cleaned.take(300)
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
 * Live-Ansicht der DSH-Unterhaltung im Stil moderner Chat-Apps:
 * Assistent links mit Avatar und Markdown-Darstellung, Nutzer rechts als
 * farbige Blase, oben Sitzungswahl + Live-Anzeige, unten ein ruhiger
 * Hinweis oder eine Eingabezeile zum Senden an den Assistenten. Fragt nur
 * nach, solange die Ansicht sichtbar ist, und bricht beim Verlassen ab.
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
    var input by remember(baseUrl) { mutableStateOf("") }
    var sending by remember(baseUrl) { mutableStateOf(false) }
    var sendError by remember(baseUrl) { mutableStateOf<String?>(null) }
    // Erhoehen loest den LaunchedEffect neu aus: sofortiges Nachladen nach dem Senden.
    var refreshKey by remember(baseUrl) { mutableStateOf(0) }
    val scope = rememberCoroutineScope()
    val sendFailedText = stringResource(R.string.chat_send_failed)

    val current = sessions.firstOrNull { it.id == selectedId } ?: sessions.firstOrNull()
    val shownDetail = detail?.takeIf { loaded ->
        current != null && (loaded.sessionId.isBlank() || loaded.sessionId == current.id)
    }
    val messages = shownDetail?.messages.orEmpty()
    val title = shownDetail?.title?.takeIf { it.isNotBlank() }
        ?: current?.title?.takeIf { it.isNotBlank() }
        ?: current?.let { sessionFallback(it) }
        ?: stringResource(R.string.chat_title)

    LaunchedEffect(baseUrl, selectedId, refreshKey, lifecycleOwner) {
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

    val listState = rememberLazyListState()
    val lastMessage = messages.lastOrNull()
    val working = shownDetail?.working == true
    var lastScrolledSession by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(current?.id, messages.size, lastMessage?.seq, lastMessage?.text, shownDetail?.working) {
        if (messages.isNotEmpty()) {
            // Nur automatisch ans Ende springen, wenn der Nutzer unten liest -
            // wer gerade weiter oben scrollt, soll nicht weggerissen werden.
            // Beim ersten Laden einer Sitzung immer ans Ende springen.
            val info = listState.layoutInfo
            val firstVisible = info.visibleItemsInfo.firstOrNull()?.index ?: 0
            val sessionChanged = lastScrolledSession != current?.id
            val atBottom = sessionChanged || info.visibleItemsInfo.isEmpty() ||
                firstVisible + info.visibleItemsInfo.size >= messages.size - 2
            if (atBottom) listState.animateScrollToItem(if (working) messages.size else messages.lastIndex)
            lastScrolledSession = current?.id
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

    val canSend = input.isNotBlank() && !sending && current != null
    val sendLabel = stringResource(R.string.chat_send)
    val sendingLabel = stringResource(R.string.chat_sending)
    fun sendMessage() {
        val target = current?.id ?: return
        val text = input
        if (text.isBlank() || sending) return
        sending = true
        sendError = null
        val auth = currentAuth()
        scope.launch {
            val response = withContext(Dispatchers.IO) {
                try {
                    val body = JSONObject().put("sessionId", target).put("text", text).toString()
                    httpCall(baseUrl, "/chat/send", auth, "POST", body)
                } catch (e: Exception) {
                    null
                }
            }
            sending = false
            if (response != null && !response.startsWith("HTTP ")) {
                input = ""
                sendError = null
                // Sitzung festhalten und sofort neu laden (Nachricht + Antwort).
                selectedId = target
                refreshKey += 1
            } else {
                sendError = response?.let { parseChatSendError(it) }.orEmpty().ifBlank { sendFailedText }
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize().imePadding()) {
        // Kopf: Sitzungswahl als ruhige Pille + Live-Anzeige.
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(modifier = Modifier.weight(1f)) {
                Surface(
                    onClick = { menuOpen = true },
                    enabled = sessions.isNotEmpty(),
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = androidx.compose.foundation.BorderStroke(
                        1.dp,
                        MaterialTheme.colorScheme.outline.copy(alpha = 0.14f),
                    ),
                ) {
                    Row(
                        modifier = Modifier.padding(start = 12.dp, end = 6.dp, top = 7.dp, bottom = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = title,
                            fontSize = 13.sp,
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
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    sessions.forEach { session ->
                        DropdownMenuItem(
                            text = {
                                Column {
                                    Text(
                                        text = session.title.ifBlank { sessionFallback(session) },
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
                                selectedId = session.id
                                detail = null
                                loading = true
                                sendError = null
                            },
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
            Surface(
                shape = RoundedCornerShape(50),
                color = if (live) MaterialTheme.colorScheme.primaryContainer
                else MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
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
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(
                            if (working) R.string.chat_live_working else R.string.chat_live_short
                        ),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (live) MaterialTheme.colorScheme.onPrimaryContainer
                        else MaterialTheme.colorScheme.onSurfaceVariant,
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
                        Spacer(modifier = Modifier.height(10.dp))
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
                        modifier = Modifier.align(Alignment.Center).padding(horizontal = 28.dp),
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
                        modifier = Modifier.align(Alignment.Center).padding(horizontal = 28.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 14.sp,
                        textAlign = TextAlign.Center,
                    )
                }

                else -> {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(18.dp),
                    ) {
                        itemsIndexed(
                            items = messages,
                            key = { _, message -> "${message.seq}:${message.role}:${message.time}" },
                        ) { _, message ->
                            ChatMessageRow(message, Modifier.animateItem())
                        }
                        if (working) {
                            item(key = "chat-working") {
                                ChatWorkingIndicator(Modifier.animateItem())
                            }
                        }
                    }
                }
            }
        }

        // Sende-Fehler direkt ueber der Eingabezeile, dezent in Fehlerfarbe.
        sendError?.let { message ->
            Text(
                text = message,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 2.dp),
                color = MaterialTheme.colorScheme.error,
                fontSize = 12.sp,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }

        // Eingabezeile im One-UI-Stil: runde Pille, Senden-Knopf rechts.
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = androidx.compose.foundation.BorderStroke(
                1.dp,
                MaterialTheme.colorScheme.outline.copy(alpha = 0.14f),
            ),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 6.dp, end = 4.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                OutlinedTextField(
                    value = input,
                    onValueChange = {
                        input = it
                        if (sendError != null) sendError = null
                    },
                    modifier = Modifier.weight(1f).padding(vertical = 4.dp),
                    enabled = !sending,
                    placeholder = {
                        Text(
                            text = stringResource(R.string.chat_input_hint),
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    textStyle = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
                    maxLines = 4,
                    shape = RoundedCornerShape(20.dp),
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Sentences,
                        imeAction = ImeAction.Send,
                    ),
                    keyboardActions = KeyboardActions(onSend = { if (canSend) sendMessage() }),
                )
                if (sending) {
                    Box(
                        modifier = Modifier.size(48.dp).padding(bottom = 2.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier
                                .size(20.dp)
                                .semantics { contentDescription = sendingLabel },
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                } else {
                    IconButton(
                        onClick = { sendMessage() },
                        enabled = canSend,
                        modifier = Modifier.padding(bottom = 2.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Send,
                            contentDescription = sendLabel,
                            tint = if (canSend) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                        )
                    }
                }
            }
        }
    }
}

/** Dezenter Indikator fuer einen laufenden Assistenten-Turn. */
@Composable
private fun ChatWorkingIndicator(modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "chatWorking")
    val phase = transition.animateFloat(
        initialValue = 0f,
        targetValue = 3f,
        animationSpec = infiniteRepeatable(
            animation = tween(700, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "chatWorkingPhase",
    )
    Row(modifier = modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Box(
            modifier = Modifier
                .size(30.dp)
                .clip(CircleShape)
                .background(
                    Brush.linearGradient(
                        listOf(
                            MaterialTheme.colorScheme.primary,
                            MaterialTheme.colorScheme.tertiary,
                        )
                    )
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Default.Star,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(16.dp),
            )
        }
        Spacer(modifier = Modifier.width(10.dp))
        Row(
            modifier = Modifier.weight(1f).padding(top = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.chat_assistant_working),
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.width(6.dp))
            repeat(3) { index ->
                Box(
                    modifier = Modifier
                        .padding(horizontal = 1.5.dp)
                        .size(5.dp)
                        .graphicsLayer {
                            // Gestaffelt: jeder Punkt ist 1/3 der 700ms-Periode versetzt.
                            val local = ((phase.value - index) % 3f + 3f) % 3f
                            val pulse = if (local < 1f) kotlin.math.sin(local * Math.PI).toFloat() else 0f
                            scaleX = 0.7f + 0.3f * pulse
                            scaleY = 0.7f + 0.3f * pulse
                            alpha = 0.3f + 0.7f * pulse
                        }
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.onSurfaceVariant)
                )
            }
        }
    }
}

/** Kurzer Fallback fuer Sitzungen ohne Titel (letzte 8 Zeichen der ID). */
private fun sessionFallback(session: ChatSession): String =
    session.id.takeLast(8).ifBlank { "?" }

/** Eine Nachricht: Nutzer rechts als farbige Blase, Assistent links mit Avatar. */
@Composable
private fun ChatMessageRow(message: ChatMessage, modifier: Modifier = Modifier) {
    if (message.role == "user") {
        Row(
            modifier = modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            val bubble = MaterialTheme.colorScheme.primary
            val onBubble = MaterialTheme.colorScheme.onPrimary
            Surface(
                modifier = Modifier.weight(0.82f, fill = false),
                shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 6.dp),
                color = bubble,
                contentColor = onBubble,
            ) {
                Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                    SelectionContainer {
                        MarkdownText(
                            text = message.text,
                            color = onBubble,
                            codeColor = onBubble,
                            codeBackground = onBubble.copy(alpha = 0.16f),
                            linkColor = onBubble,
                        )
                    }
                    val time = chatTimeText(message.time)
                    if (time.isNotBlank()) {
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = time,
                            fontSize = 10.sp,
                            color = onBubble.copy(alpha = 0.7f),
                            modifier = Modifier.align(Alignment.End),
                        )
                    }
                }
            }
        }
    } else {
        Row(modifier = modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            // Assistenten-Avatar: kleiner Farbverlauf-Kreis.
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(
                        Brush.linearGradient(
                            listOf(
                                MaterialTheme.colorScheme.primary,
                                MaterialTheme.colorScheme.tertiary,
                            )
                        )
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Default.Star,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(16.dp),
                )
            }
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                val time = chatTimeText(message.time)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(R.string.chat_assistant_name),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    if (time.isNotBlank()) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = time,
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.outline,
                        )
                    }
                }
                Spacer(modifier = Modifier.height(4.dp))
                SelectionContainer {
                    MarkdownText(
                        text = message.text,
                        color = MaterialTheme.colorScheme.onSurface,
                        codeColor = MaterialTheme.colorScheme.primary,
                        codeBackground = MaterialTheme.colorScheme.surfaceContainerHigh,
                        linkColor = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Markdown-Darstellung (bewusst leichtgewichtig, ohne neue Abhaengigkeit)
// ---------------------------------------------------------------------------

/** Block einer Chat-Nachricht: normaler Text oder Codeblock. */
internal data class ChatMarkdownBlock(val code: Boolean, val text: String)

/** Zerlegt Markdown in Text- und Codebloecke (```-Zaeune). */
internal fun parseChatMarkdownBlocks(text: String): List<ChatMarkdownBlock> {
    val blocks = ArrayList<ChatMarkdownBlock>()
    val current = StringBuilder()
    val code = StringBuilder()
    var inCode = false
    fun flushText() {
        val raw = current.toString().trim('\n')
        if (raw.isNotBlank()) blocks.add(ChatMarkdownBlock(code = false, text = raw))
        current.setLength(0)
    }
    fun flushCode() {
        val raw = code.toString().trimEnd('\n')
        if (raw.isNotBlank()) blocks.add(ChatMarkdownBlock(code = true, text = raw))
        code.setLength(0)
    }
    text.replace("\r\n", "\n").split('\n').forEach { line ->
        if (line.trimStart().startsWith("```")) {
            if (inCode) {
                flushCode()
                inCode = false
            } else {
                flushText()
                inCode = true
            }
        } else if (inCode) {
            code.append(line).append('\n')
        } else {
            current.append(line).append('\n')
        }
    }
    if (inCode) flushCode() else flushText()
    return blocks
}

/** Einfache Inline-Auszeichnung: **fett**, `code`, [Text](URL), # Ueberschriften, Listen. */
internal fun buildChatMarkdown(text: String, codeColor: Color, codeBackground: Color?, linkColor: Color): AnnotatedString {
    val builder = AnnotatedString.Builder()
    fun appendInline(raw: String) {
        var i = 0
        while (i < raw.length) {
            when {
                raw.startsWith("**", i) -> {
                    val end = raw.indexOf("**", i + 2)
                    if (end > i + 2) {
                        builder.withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                            append(raw.substring(i + 2, end))
                        }
                        i = end + 2
                    } else {
                        builder.append("**")
                        i += 2
                    }
                }
                raw[i] == '`' -> {
                    val end = raw.indexOf('`', i + 1)
                    if (end > i + 1) {
                        builder.withStyle(
                            SpanStyle(
                                fontFamily = FontFamily.Monospace,
                                color = codeColor,
                                background = codeBackground ?: Color.Transparent,
                            )
                        ) {
                            append(raw.substring(i + 1, end))
                        }
                        i = end + 1
                    } else {
                        builder.append('`')
                        i++
                    }
                }
                raw.startsWith("[", i) -> {
                    val closeLabel = raw.indexOf("](", i + 1)
                    val closeUrl = if (closeLabel > 0) raw.indexOf(')', closeLabel + 2) else -1
                    if (closeLabel > 0 && closeUrl > closeLabel) {
                        builder.withStyle(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)) {
                            append(raw.substring(i + 1, closeLabel))
                        }
                        i = closeUrl + 1
                    } else {
                        builder.append('[')
                        i++
                    }
                }
                else -> {
                    builder.append(raw[i])
                    i++
                }
            }
        }
    }
    val headingRegex = Regex("^(#{1,4})\\s+")
    text.split('\n').forEachIndexed { index, line ->
        if (index > 0) builder.append('\n')
        val heading = headingRegex.find(line)
        val trimmed = line.trimStart()
        when {
            heading != null -> {
                val content = line.substring(heading.range.last + 1)
                builder.withStyle(SpanStyle(fontWeight = FontWeight.Bold, fontSize = 15.5.sp)) {
                    appendInline(content)
                }
            }
            trimmed.startsWith("- ") || trimmed.startsWith("* ") -> {
                builder.append("•  ")
                appendInline(line.substring(line.indexOf('-') + 2).let { if (trimmed.startsWith("* ")) line.substring(line.indexOf('*') + 2) else it })
            }
            trimmed == "---" || trimmed == "***" -> builder.append("────────")
            else -> appendInline(line)
        }
    }
    return builder.toAnnotatedString()
}

/** Rendert eine Nachricht mit Markdown-Bloecken passend zum Theme. */
@Composable
private fun MarkdownText(
    text: String,
    color: Color,
    codeColor: Color,
    codeBackground: Color?,
    linkColor: Color,
) {
    val blocks = remember(text) { parseChatMarkdownBlocks(text) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        blocks.forEach { block ->
            if (block.code) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = block.text,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier
                            .horizontalScroll(rememberScrollState())
                            .padding(12.dp),
                    )
                }
            } else {
                val styled = remember(block.text, codeColor, codeBackground, linkColor) {
                    buildChatMarkdown(block.text, codeColor, codeBackground, linkColor)
                }
                Text(
                    text = styled,
                    style = TextStyle(
                        color = color,
                        fontSize = 14.5.sp,
                        lineHeight = 22.sp,
                    ),
                )
            }
        }
    }
}

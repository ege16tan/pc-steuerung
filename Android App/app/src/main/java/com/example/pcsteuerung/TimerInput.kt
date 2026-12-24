package com.example.pcsteuerung

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/*
 * Reine Rechenlogik fuer die freie Dauerwahl des Ausschalt-Timers
 * (docs/design/android/funktionsseiten.html, Abschnitt Ausschalt-Timer).
 * Bewusst ohne Compose/Android, damit die Grenzwerte als JVM-Test pruefbar sind.
 */

const val TIMER_MIN_SECONDS = 0
const val TIMER_MAX_SECONDS = 24 * 60 * 60
const val TIMER_MAX_HOURS = 24
const val TIMER_MAX_MINUTES = 59
const val TIMER_MAX_SECONDS_FIELD = 59

/** Schnellwahl in Sekunden: 30 Minuten, 1 Stunde, 2 Stunden, 4 Stunden. */
val TIMER_PRESETS = listOf(1800, 3600, 7200, 14400)


/** Wickelt einen Zahlenrad-Schritt innerhalb des inklusiven Bereichs. */
fun stepTimerWheelValue(value: Int, delta: Int, maximum: Int): Int =
    (value + delta + maximum + 1) % (maximum + 1)

/**
 * Wandelt einen Wisch auf einem Zahlenrad in Schritte um. Negativer Weg
 * (Wischen nach oben) erhoeht den Wert, positiver verringert ihn. Liefert
 * den neuen Wert und den Restweg fuer die naechste Bewegung.
 */
fun stepTimerWheelDrag(value: Int, dragDistance: Float, threshold: Float, maximum: Int): Pair<Int, Float> {
    if (threshold <= 0f) return value to 0f
    var next = value
    var rest = dragDistance
    while (kotlin.math.abs(rest) >= threshold) {
        val direction = if (rest < 0f) 1 else -1
        next = stepTimerWheelValue(next, direction, maximum)
        rest += direction * threshold
    }
    return next to rest
}

enum class TimerRange { TOO_SHORT, OK, TOO_LONG }

/** Haelt ein Zahlenfeld im erlaubten Bereich; leere Eingabe bleibt leer (= 0). */
fun timerFieldValue(raw: String, max: Int): String {
    // Ein eingefuegtes Minus darf nicht als positive Zahl enden ("-5" -> 0).
    if (raw.trimStart().startsWith("-")) return "0"
    val digits = raw.filter(Char::isDigit).take(3)
    if (digits.isEmpty()) return ""
    val value = (digits.toIntOrNull() ?: 0).coerceIn(0, max)
    return value.toString()
}

/** Dauer aus den drei Feldern; jede Eingabe wird fuer sich auf ihren Hoechstwert begrenzt. */
fun timerTotalSeconds(hours: String, minutes: String, seconds: String): Int {
    val h = (hours.toIntOrNull() ?: 0).coerceIn(0, TIMER_MAX_HOURS)
    val m = (minutes.toIntOrNull() ?: 0).coerceIn(0, TIMER_MAX_MINUTES)
    val s = (seconds.toIntOrNull() ?: 0).coerceIn(0, TIMER_MAX_SECONDS_FIELD)
    return h * 3600 + m * 60 + s
}

fun timerRange(totalSeconds: Int): TimerRange = when {
    totalSeconds < TIMER_MIN_SECONDS -> TimerRange.TOO_SHORT
    totalSeconds > TIMER_MAX_SECONDS -> TimerRange.TOO_LONG
    else -> TimerRange.OK
}

/** "1 Std. 30 Min." / "10 Sek." / "0 Sek." wie in der Designvorschau. */
fun formatTimerDuration(totalSeconds: Int): String {
    val s = totalSeconds.coerceAtLeast(0)
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    val parts = buildList {
        if (h > 0) add("$h Std.")
        if (m > 0) add("$m Min.")
        if (sec > 0) add("$sec Sek.")
    }
    return parts.joinToString(" ").ifEmpty { "0 Sek." }
}

/** Dauer im Uhrzeitformat fuer die Schnellwahl: "00:30:00", "01:56:00". */
fun formatTimerClock(totalSeconds: Int): String {
    val s = totalSeconds.coerceAtLeast(0)
    return "%02d:%02d:%02d".format(Locale.ROOT, s / 3600, (s % 3600) / 60, s % 60)
}

/**
 * Geschaetzte Ablaufzeit als Text: "Heute um 19:56", "Morgen um 00:15" oder
 * "am 24.12.2026 um 08:00". [nowMillis] ist injizierbar fuer Tests.
 */
fun timerEndText(
    totalSeconds: Int,
    nowMillis: Long,
    zone: ZoneId = ZoneId.systemDefault(),
    locale: Locale = Locale.GERMANY,
): String {
    val now = Instant.ofEpochMilli(nowMillis).atZone(zone)
    val end = Instant.ofEpochMilli(nowMillis).plusSeconds(totalSeconds.toLong().coerceAtLeast(0)).atZone(zone)
    val clock = end.format(DateTimeFormatter.ofPattern("HH:mm", locale))
    val days = ChronoUnit.DAYS.between(now.toLocalDate(), end.toLocalDate())
    return when (days) {
        0L -> "Heute um $clock"
        1L -> "Morgen um $clock"
        else -> "am " + end.format(DateTimeFormatter.ofPattern("dd.MM.yyyy", locale)) + " um $clock"
    }
}

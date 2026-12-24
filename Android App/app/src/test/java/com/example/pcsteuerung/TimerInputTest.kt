package com.example.pcsteuerung

import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Test

/** Grenzwerte und Anzeige der freien Dauerwahl (Ausschalt-Timer). */
class TimerInputTest {

    private val zone = ZoneId.of("Europe/Berlin")
    private fun millis(year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int = 0): Long =
        ZonedDateTime.of(year, month, day, hour, minute, second, 0, zone).toInstant().toEpochMilli()

    @Test
    fun fields_clampEachPartToItsRange() {
        assertEquals("24", timerFieldValue("25", TIMER_MAX_HOURS))
        assertEquals("59", timerFieldValue("75", TIMER_MAX_MINUTES))
        assertEquals("59", timerFieldValue("99", TIMER_MAX_SECONDS_FIELD))
        assertEquals("0", timerFieldValue("-5", TIMER_MAX_HOURS))
        assertEquals("12", timerFieldValue("1a2", TIMER_MAX_HOURS))
        assertEquals("", timerFieldValue("abc", TIMER_MAX_HOURS))
    }

    @Test
    fun total_combinesHoursMinutesSeconds() {
        assertEquals(3600, timerTotalSeconds("1", "0", "0"))
        assertEquals(1800, timerTotalSeconds("0", "30", "0"))
        assertEquals(90, timerTotalSeconds("0", "1", "30"))
        assertEquals(86400, timerTotalSeconds("24", "0", "0"))
        assertEquals(89999, timerTotalSeconds("25", "75", "99"))
        assertEquals(0, timerTotalSeconds("", "", ""))
    }

    @Test
    fun wheelStepsWrapAtBothEnds() {
        assertEquals(0, stepTimerWheelValue(59, 1, 59))
        assertEquals(59, stepTimerWheelValue(0, -1, 59))
        assertEquals(2, stepTimerWheelValue(0, 2, 59))
        assertEquals(23, stepTimerWheelValue(0, -1, 23))
    }

    @Test
    fun wheelDragStepsUpAndDownAndKeepsRest() {
        assertEquals(11 to 0f, stepTimerWheelDrag(10, -28f, 28f, 59))
        assertEquals(0 to -2f, stepTimerWheelDrag(59, -30f, 28f, 59))
        assertEquals(59 to 2f, stepTimerWheelDrag(0, 30f, 28f, 59))
        // Grosser Wisch nach oben: zehn Schritte, kein Endlos-Lauf.
        assertEquals(10 to 0f, stepTimerWheelDrag(0, -280f, 28f, 59))
    }

    @Test
    fun range_allowsZeroUpTo24Hours() {
        assertEquals(TimerRange.OK, timerRange(0))
        assertEquals(TimerRange.OK, timerRange(9))
        assertEquals(TimerRange.OK, timerRange(10))
        assertEquals(TimerRange.OK, timerRange(86400))
        assertEquals(TimerRange.TOO_LONG, timerRange(86401))
        assertEquals(TimerRange.TOO_LONG, timerRange(timerTotalSeconds("24", "0", "1")))
        assertEquals(TimerRange.TOO_LONG, timerRange(timerTotalSeconds("24", "30", "0")))
    }

    @Test
    fun presets_areTheFourQuickChoices() {
        assertEquals(listOf(1800, 3600, 7200, 14400), TIMER_PRESETS)
        assertEquals("30 Min.", formatTimerDuration(1800))
        assertEquals("1 Std.", formatTimerDuration(3600))
        assertEquals("2 Std.", formatTimerDuration(7200))
        assertEquals("4 Std.", formatTimerDuration(14400))
    }

    @Test
    fun clockText_formatsHoursMinutesSeconds() {
        assertEquals("00:00:00", formatTimerClock(0))
        assertEquals("00:30:00", formatTimerClock(1800))
        assertEquals("01:56:00", formatTimerClock(3600 + 56 * 60))
        assertEquals("24:00:00", formatTimerClock(86400))
    }

    @Test
    fun durationText_showsAllNonZeroParts() {
        assertEquals("0 Sek.", formatTimerDuration(0))
        assertEquals("10 Sek.", formatTimerDuration(10))
        assertEquals("1 Min. 30 Sek.", formatTimerDuration(90))
        assertEquals("1 Std. 2 Min. 3 Sek.", formatTimerDuration(3723))
        assertEquals("24 Std.", formatTimerDuration(86400))
    }

    @Test
    fun endText_isTodayTomorrowOrDate() {
        val now = millis(2026, 12, 22, 18, 30)
        assertEquals("Heute um 19:00", timerEndText(1800, now, zone))
        assertEquals("Morgen um 18:30", timerEndText(86400, now, zone))
        assertEquals("Morgen um 00:15", timerEndText(5 * 3600 + 45 * 60, now, zone))
        assertEquals("am 24.12.2026 um 08:00", timerEndText(37 * 3600 + 30 * 60, millis(2026, 12, 22, 18, 30), zone))
    }
}

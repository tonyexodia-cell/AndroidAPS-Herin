package app.aaps.plugins.aps.herin

import kotlinx.datetime.TimeZone
import kotlin.math.exp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HerinPeaksTest {

    private val zone = TimeZone.UTC
    private val dayMs = 24 * 3_600_000L
    private val startHour = 6
    private val todayStart = 20_000L * dayMs + startHour * 3_600_000L

    private fun hump(minute: Int, center: Int, height: Double): Double {
        val x = (minute - center) / 60.0
        return height * exp(-x * x)
    }

    /** [days] past days, a reading every 15 minutes, humps at 8:00 (+100), 13:00 (+120) and 20:00 (+80) over 100. */
    private fun history(days: Int, flat: Boolean = false): List<HerinGlucose> {
        val list = mutableListOf<HerinGlucose>()
        for (d in 1..days) for (slot in 0 until HerinPeaks.SLOTS) {
            val m = slot * 15
            val v = if (flat) 100.0 else 100.0 + hump(m, 120, 100.0) + hump(m, 420, 120.0) + hump(m, 840, 80.0)
            list += HerinGlucose(todayStart - d * dayMs + m * 60_000L, v)
        }
        return list
    }

    @Test fun dayPositionStartsAtTheDayStartHour() {
        assertEquals(0, HerinPeaks.dayPosition(todayStart, startHour, zone).second)
        assertEquals(23 * 60 + 59, HerinPeaks.dayPosition(todayStart - 60_000L, startHour, zone).second.let { it })
        assertEquals(120, HerinPeaks.dayPosition(todayStart + 2 * 3_600_000L, startHour, zone).second)
    }

    @Test fun findsTheThreeHighestPeaks() {
        val peaks = HerinPeaks.dayPeaks(history(10), todayStart, startHour, HerinMode.ALL_DAYS, 3, zone)
        assertEquals(listOf(8, 28, 56), peaks)
    }

    @Test fun takesOnlyTheHighestWhenFewerAreAsked() {
        val peaks = HerinPeaks.dayPeaks(history(10), todayStart, startHour, HerinMode.ALL_DAYS, 2, zone)
        assertEquals(listOf(8, 28), peaks)
    }

    @Test fun aFlatCurveStillGivesPeaksTwoHoursThirtyApart() {
        val peaks = HerinPeaks.dayPeaks(history(10, flat = true), todayStart, startHour, HerinMode.ALL_DAYS, 3, zone)
        assertEquals(3, peaks.size)
        assertTrue(peaks.zipWithNext().all { (a, b) -> b - a >= HerinPeaks.MIN_GAP_SLOTS })
    }

    @Test fun peaksTwoHoursThirtyApartAreBothKeptButNotCloserOnes() {
        // Slots of 15 minutes: 10 slots = 2 h 30. Two small sommets 10 slots apart are both kept; 9 slots apart only the higher one is.
        assertEquals(10, HerinPeaks.MIN_GAP_SLOTS)
        val curve = DoubleArray(HerinPeaks.SLOTS) { 100.0 }
        curve[10] = 150.0; curve[20] = 140.0; curve[60] = 120.0
        assertEquals(listOf(10, 20), HerinPeaks.peaks(curve, 2))
        val close = DoubleArray(HerinPeaks.SLOTS) { 100.0 }
        close[10] = 150.0; close[19] = 145.0; close[60] = 120.0
        assertEquals(listOf(10, 60), HerinPeaks.peaks(close, 2))
    }

    @Test fun tooFewDaysForTheWeekdayModeGivesNoPeak() {
        assertTrue(HerinPeaks.dayPeaks(history(10), todayStart, startHour, HerinMode.SAME_WEEKDAY, 3, zone).isEmpty())
    }

    @Test fun noHistoryGivesNoPeak() {
        assertTrue(HerinPeaks.dayPeaks(emptyList(), todayStart, startHour, HerinMode.ALL_DAYS, 3, zone).isEmpty())
    }

    @Test fun windowRunsFromOneHourBeforeToThreeHoursAfterAPeak() {
        val peaks = listOf(8, 28)   // 8:00 and 13:00 after the day start of 6:00, that is minutes 120 and 420
        fun near(minute: Int, p: List<Int> = peaks) = HerinPeaks.isNearPeak(todayStart + minute * 60_000L, p, startHour, zone)
        assertTrue(near(60))      // one hour before the first peak
        assertFalse(near(59))
        assertTrue(near(120))     // at the peak
        assertTrue(near(300))     // three hours after
        assertFalse(near(301))
        assertTrue(near(360))     // one hour before the second peak
        assertTrue(near(600))     // three hours after the second peak
        assertFalse(near(601))
        assertFalse(near(90, emptyList()))
    }

    @Test fun theDayIsACircleForTheWindow() {
        // A peak at the end of the day (slot 95, minute 1425) also reaches into the start of the next day, up to 3 h after.
        fun near(minute: Int) = HerinPeaks.isNearPeak(todayStart + minute * 60_000L, listOf(95), startHour, zone)
        assertTrue(near(10))
        assertTrue(near(165))
        assertFalse(near(166))
        // And one hour before a peak at the start of the day, the end of the previous day is inside the window.
        assertTrue(HerinPeaks.isNearPeak(todayStart + 1_400 * 60_000L, listOf(0), startHour, zone))
    }

    @Test fun labelCountsFromTheDayStart() {
        assertEquals("08:00", HerinPeaks.label(8, startHour))
        assertEquals("19:00", HerinPeaks.label(52, startHour))
        assertEquals("02:00", HerinPeaks.label(80, startHour))
    }
}

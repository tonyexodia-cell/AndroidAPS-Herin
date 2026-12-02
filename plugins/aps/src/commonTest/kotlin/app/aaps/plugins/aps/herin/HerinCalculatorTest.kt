package app.aaps.plugins.aps.herin

import app.aaps.core.data.model.TrendArrow
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class HerinCalculatorTest {

    private val utc = TimeZone.UTC
    private val week = 7L * 24 * 60 * 60 * 1000
    private val day = 24L * 60 * 60 * 1000
    private val min = 60L * 1000
    private val now = 1_800_000_000_000L // arbitrary, fixed

    /** A reading [weeks] weeks before C, shifted by [offsetMin] minutes. C = now + 3 h. */
    private fun at(weeks: Int, mgdl: Double, offsetMin: Long = 0) =
        HerinGlucose(now + 3 * 60 * min - weeks * week + offsetMin * min, mgdl)

    /** The same value on the last three weeks: enough data for D. */
    private fun steady(mgdl: Double) = listOf(at(1, mgdl), at(2, mgdl), at(3, mgdl))

    private fun current(mgdl: Double = 150.0, ageMin: Long = 2) = HerinGlucose(now - ageMin * min, mgdl)

    @Test fun `D is the median of the same weekday over 8 weeks`() {
        // sorted: 105, 110, 118, 125, 132 -> middle value 118
        val history = listOf(at(1, 125.0), at(2, 118.0, -2), at(3, 110.0, 5), at(4, 132.0), at(5, 105.0, -5))
        assertEquals(118.0, HerinCalculator.computeD(now, history, HerinMode.SAME_WEEKDAY, utc), 1e-9)
    }

    @Test fun `other weekdays are ignored`() {
        // Readings 1 to 6 days before C-1week are other weekdays: only the weekly ones count.
        val history = steady(130.0) + listOf(
            HerinGlucose(now + 3 * 60 * min - week + day, 60.0),
            HerinGlucose(now + 3 * 60 * min - 2 * week + 2 * day, 300.0)
        )
        assertEquals(130.0, HerinCalculator.computeD(now, history, HerinMode.SAME_WEEKDAY, utc), 1e-9)
    }

    @Test fun `one extreme week does not move the median`() {
        // average would be 142, the median stays at 110
        val history = listOf(at(1, 100.0), at(2, 110.0), at(3, 120.0), at(4, 110.0), at(5, 270.0))
        assertEquals(110.0, HerinCalculator.computeD(now, history, HerinMode.SAME_WEEKDAY, utc), 1e-9)
    }

    @Test fun `with an even number of values D is the average of the two middle ones`() {
        // sorted: 100, 110, 130, 140 -> (110 + 130) / 2 = 120
        val history = listOf(at(1, 140.0), at(2, 100.0), at(3, 130.0), at(4, 110.0))
        assertEquals(120.0, HerinCalculator.computeD(now, history, HerinMode.SAME_WEEKDAY, utc), 1e-9)
    }

    @Test fun `weeks without data are left out`() {
        // Weeks 1, 4 and 8 have a reading: median of 100, 120, 140 = 120.
        assertEquals(120.0, HerinCalculator.computeD(now, listOf(at(1, 100.0), at(4, 120.0), at(8, 140.0)), HerinMode.SAME_WEEKDAY, utc), 1e-9)
    }

    @Test fun `fewer than 3 values gives D = 0`() {
        assertEquals(0.0, HerinCalculator.computeD(now, listOf(at(1, 130.0), at(2, 140.0)), HerinMode.SAME_WEEKDAY, utc))
        assertEquals(0.0, HerinCalculator.computeD(now, emptyList(), HerinMode.SAME_WEEKDAY, utc))
    }

    @Test fun `older than 8 weeks is ignored`() {
        assertEquals(0.0, HerinCalculator.computeD(now, listOf(at(9, 130.0), at(10, 130.0), at(11, 130.0)), HerinMode.SAME_WEEKDAY, utc))
    }

    @Test fun `one value per week - the closest, not the lowest`() {
        val history = listOf(at(1, 90.0, 9), at(1, 140.0, 1), at(2, 140.0), at(3, 140.0))
        assertEquals(140.0, HerinCalculator.computeD(now, history, HerinMode.SAME_WEEKDAY, utc), 1e-9)
    }

    @Test fun `readings outside plus or minus 10 minutes are ignored`() {
        assertEquals(0.0, HerinCalculator.computeD(now, listOf(at(1, 80.0, 11), at(2, 80.0, -11), at(3, 80.0, 12)), HerinMode.SAME_WEEKDAY, utc))
    }

    // ---- mode: all days (median over the last 30 days) ----

    private fun atDay(days: Int, mgdl: Double, offsetMin: Long = 0) =
        HerinGlucose(now + 3 * 60 * min - days * day + offsetMin * min, mgdl)

    @Test fun `all days - median of the daily values`() {
        // sorted: 105, 110, 118, 125, 132 -> 118
        val history = listOf(atDay(1, 125.0), atDay(2, 118.0, -2), atDay(3, 110.0, 5), atDay(4, 132.0), atDay(5, 105.0, -5))
        assertEquals(118.0, HerinCalculator.computeD(now, history, HerinMode.ALL_DAYS, utc), 1e-9)
    }

    @Test fun `all days - one value is enough, no day is a weekday filter`() {
        assertEquals(130.0, HerinCalculator.computeD(now, listOf(atDay(3, 130.0)), HerinMode.ALL_DAYS, utc), 1e-9)
        // The same reading is not enough for the weekday mode (not on a weekly date, and fewer than 3 values).
        assertEquals(0.0, HerinCalculator.computeD(now, listOf(atDay(3, 130.0)), HerinMode.SAME_WEEKDAY, utc))
    }

    @Test fun `all days - nothing in 30 days gives D = 0, older than 30 days is ignored`() {
        assertEquals(0.0, HerinCalculator.computeD(now, emptyList(), HerinMode.ALL_DAYS, utc))
        assertEquals(0.0, HerinCalculator.computeD(now, listOf(atDay(31, 130.0)), HerinMode.ALL_DAYS, utc))
    }

    @Test fun `both modes - D is the average of the two medians`() {
        // all days: the weekly readings are also daily readings (7, 14, 21 days back) -> median of 100, 110, 120, 140
        val history = listOf(
            atDay(7, 100.0), atDay(14, 110.0), atDay(21, 120.0), atDay(2, 140.0)
        )
        val allDays = HerinCalculator.computeD(now, history, HerinMode.ALL_DAYS, utc)
        val weekday = HerinCalculator.computeD(now, history, HerinMode.SAME_WEEKDAY, utc)
        assertEquals(115.0, allDays, 1e-9)
        assertEquals(110.0, weekday, 1e-9)
        assertEquals((allDays + weekday) / 2.0, HerinCalculator.computeD(now, history, HerinMode.BOTH, utc), 1e-9)
    }

    @Test fun `both modes - a mode without enough values is left out`() {
        // one daily value: all days gives it, the weekday mode has too few
        assertEquals(130.0, HerinCalculator.computeD(now, listOf(atDay(3, 130.0)), HerinMode.BOTH, utc), 1e-9)
        // three weekly values: both modes find the same three, same result
        assertEquals(130.0, HerinCalculator.computeD(now, steady(130.0), HerinMode.BOTH, utc), 1e-9)
        assertEquals(0.0, HerinCalculator.computeD(now, emptyList(), HerinMode.BOTH, utc))
    }

    @Test fun `both modes - the history is loaded for the longest`() {
        assertEquals(56L, HerinCalculator.historyDays(HerinMode.BOTH))
        assertEquals(HerinMode.BOTH, HerinMode.fromId("both"))
    }

    @Test fun `mode ids round trip, unknown falls back to all days`() {
        assertEquals(HerinMode.SAME_WEEKDAY, HerinMode.fromId(HerinMode.SAME_WEEKDAY.id))
        assertEquals(HerinMode.ALL_DAYS, HerinMode.fromId("???"))
        assertEquals(HerinMode.ALL_DAYS, HerinMode.fromId(null))
    }

    private fun calc(
        trend: TrendArrow = TrendArrow.FLAT,
        iob: Double = 0.0,
        glucose: HerinGlucose? = current(),
        d: Double = 130.0,
        target: Double = 100.0,
        isf: Double = 50.0,
        minBg: Double = 120.0,
        pct: Double = 100.0
    ) = HerinCalculator.compute(now, glucose, trend, steady(d), target, isf, iob, HerinMode.SAME_WEEKDAY, utc, minBg, dosePercent = pct)

    @Test fun `formula - flat trend, no IOB - H is the whole G`() {
        // D=130, target 100 -> E=30, ISF 50 -> G=0.6, H=G (no division)
        assertEquals(0.6, calc().units, 1e-9)
    }

    @Test fun `IOB is taken off G`() {
        assertEquals(0.4, calc(iob = 0.2).units, 1e-9)
        assertEquals(0.0, calc(iob = 0.6).units, 1e-9)
        assertEquals(0.0, calc(iob = 1.5).units, 1e-9)
    }

    @Test fun `negative IOB counts as zero, never raises H above G`() {
        assertEquals(0.6, calc(iob = -1.0).units, 1e-9)
    }

    @Test fun `E negative becomes zero`() {
        assertFalse(calc(d = 90.0).deliver)
    }

    @Test fun `rising trends add a share of G`() {
        assertEquals(0.6, calc(trend = TrendArrow.FLAT).units, 1e-9)
        assertEquals(0.8, calc(trend = TrendArrow.FORTY_FIVE_UP).units, 1e-9)
        for (t in listOf(TrendArrow.SINGLE_UP, TrendArrow.DOUBLE_UP, TrendArrow.TRIPLE_UP))
            assertEquals(1.0, calc(trend = t).units, 1e-9)
        // the IA of Hérin is taken off after the share is added: 0.6 + 0.4 - 0.3
        assertEquals(0.7, calc(trend = TrendArrow.SINGLE_UP, iob = 0.3).units, 1e-9)
    }

    @Test fun `falling trends take a share of G off`() {
        assertEquals(0.4, calc(trend = TrendArrow.FORTY_FIVE_DOWN).units, 1e-9)
        assertEquals(0.3, calc(trend = TrendArrow.FORTY_FIVE_DOWN, iob = 0.1).units, 1e-9)
        assertEquals(0.2, calc(trend = TrendArrow.SINGLE_DOWN).units, 1e-9)
        assertEquals(0.0, calc(trend = TrendArrow.SINGLE_DOWN, iob = 0.2).units, 1e-9)
        assertEquals(0.0, calc(trend = TrendArrow.DOUBLE_DOWN).units)
        assertEquals(0.0, calc(trend = TrendArrow.TRIPLE_DOWN).units)
    }

    @Test fun `trend coefficients`() {
        assertEquals(0.0, HerinCalculator.trendCoefficient(TrendArrow.FLAT), 1e-9)
        assertEquals(-1.0, HerinCalculator.trendCoefficient(TrendArrow.DOUBLE_DOWN), 1e-9)
        assertEquals(2.0 / 3.0, HerinCalculator.trendCoefficient(TrendArrow.DOUBLE_UP), 1e-9)
    }

    @Test fun `worked example - D 300, target 80, ISF 33`() {
        val r = calc(d = 300.0, target = 80.0, isf = 33.0)
        assertEquals(220.0 / 33.0, r.g, 1e-9)
        assertEquals(220.0 / 33.0, r.units, 1e-9)
        assertEquals(6.65, HerinCalculator.roundNearest(r.units, 0.05), 1e-9)
        assertEquals(220.0 / 33.0 - 2.0, calc(d = 300.0, target = 80.0, isf = 33.0, iob = 2.0).units, 1e-9)
        assertEquals(0.0, calc(d = 300.0, target = 80.0, isf = 33.0, iob = 6.7).units)
    }

    @Test fun `data of 10 minutes or more is stale and does not use up the cycle`() {
        assertFalse(calc(glucose = current(ageMin = 10)).deliver)
        assertEquals(true, calc(glucose = current(ageMin = 10)).dataIssue)
        assertEquals(true, calc(glucose = current(ageMin = 9)).deliver)
    }

    @Test fun `current glucose below 120 gives zero but the cycle is used`() {
        assertFalse(calc(glucose = current(119.0)).deliver)
        assertFalse(calc(glucose = current(119.0)).dataIssue)
        assertEquals(true, calc(glucose = current(120.0)).deliver)
    }

    @Test fun `horizon - C can be now plus 2, 3 or 4 hours, 3 by default`() {
        val hour = 60 * min
        fun at(hours: Int) = listOf(1, 2, 3).map { w -> HerinGlucose(now + hours * hour - w * week, 140.0) }
        // readings placed around now + 4 h
        val h4 = at(4)
        assertEquals(140.0, HerinCalculator.computeD(now, h4, HerinMode.SAME_WEEKDAY, utc, 240))
        assertEquals(0.0, HerinCalculator.computeD(now, h4, HerinMode.SAME_WEEKDAY, utc, 180))
        assertEquals(0.0, HerinCalculator.computeD(now, h4, HerinMode.SAME_WEEKDAY, utc, 120))
        assertEquals(140.0, HerinCalculator.computeD(now, at(2), HerinMode.SAME_WEEKDAY, utc, 120))
        // default is 3
        assertEquals(140.0, HerinCalculator.computeD(now, at(3), HerinMode.SAME_WEEKDAY, utc))
    }

    @Test fun `horizon - 2 h 45 looks at now plus 165 minutes`() {
        val h = listOf(1, 2, 3).map { w -> HerinGlucose(now + 165 * min - w * week, 150.0) }
        assertEquals(150.0, HerinCalculator.computeD(now, h, HerinMode.SAME_WEEKDAY, utc, 165))
        assertEquals(0.0, HerinCalculator.computeD(now, h, HerinMode.SAME_WEEKDAY, utc, 180))
    }

    @Test fun `horizon setting - 2 h, 2 h 45, 3 h or 4 h, default 3 h`() {
        assertEquals(listOf("2", "2.75", "3", "4"), HerinHorizon.OPTIONS.keys.toList())
        assertEquals(180, HerinHorizon.minutes(null))
        assertEquals(180, HerinHorizon.minutes("abc"))
        assertEquals(180, HerinHorizon.minutes("1"))
        assertEquals(180, HerinHorizon.minutes("5"))
        assertEquals(120, HerinHorizon.minutes("2"))
        assertEquals(165, HerinHorizon.minutes("2.75"))
        assertEquals(180, HerinHorizon.minutes("3"))
        assertEquals(240, HerinHorizon.minutes("4"))
    }

    @Test fun `minimum glucose is a setting from 80 to 160`() {
        assertEquals(true, calc(glucose = current(100.0), minBg = 80.0).deliver)
        assertFalse(calc(glucose = current(79.0), minBg = 80.0).deliver)
        assertFalse(calc(glucose = current(150.0), minBg = 160.0).deliver)
        assertEquals(true, calc(glucose = current(160.0), minBg = 160.0).deliver)
        // the default of the function is the old fixed 120
        assertFalse(HerinCalculator.compute(now, current(119.0), TrendArrow.FLAT, steady(130.0), 100.0, 50.0, 0.0, HerinMode.SAME_WEEKDAY, utc).deliver)
    }

    @Test fun `minimum glucose setting - 80 to 160 by 10, default 120`() {
        assertEquals((80..160 step 10).toList(), HerinMinBg.OPTIONS)
        assertEquals(120.0, HerinMinBg.mgdl(null))
        assertEquals(120.0, HerinMinBg.mgdl("abc"))
        assertEquals(120.0, HerinMinBg.mgdl("75"))
        assertEquals(120.0, HerinMinBg.mgdl("170"))
        assertEquals(120.0, HerinMinBg.mgdl("125"))
        assertEquals(80.0, HerinMinBg.mgdl("80"))
        assertEquals(160.0, HerinMinBg.mgdl("160"))
    }

    @Test fun `missing glucose or unknown trend gives zero`() {
        assertFalse(calc(glucose = null).deliver)
        assertEquals(true, calc(glucose = null).dataIssue)
        assertFalse(calc(trend = TrendArrow.NONE).deliver)
    }

    @Test fun `frequency - only the listed values, default 20`() {
        assertEquals(20, HerinFrequency.minutes(null))
        assertEquals(20, HerinFrequency.minutes("abc"))
        assertEquals(20, HerinFrequency.minutes("0"))
        assertEquals(20, HerinFrequency.minutes("1"))
        assertEquals(5, HerinFrequency.minutes("5"))
        assertEquals(60, HerinFrequency.minutes("60"))
        assertEquals(20 * 60_000L, HerinFrequency.ms("20"))
        // the dose cycle has no 5 minutes: an old saved 5 goes back to 20
        assertEquals(20 * 60_000L, HerinFrequency.ms("5"))
        assertEquals(10 * 60_000L, HerinFrequency.ms("10"))
    }

    @Test fun `rounding is to the nearest pump step`() {
        assertEquals(0.20, HerinCalculator.roundNearest(0.19, 0.05), 1e-9)
        assertEquals(0.05, HerinCalculator.roundNearest(0.04, 0.05), 1e-9)
        assertEquals(0.05, HerinCalculator.roundNearest(0.03, 0.05), 1e-9)
        assertEquals(0.0, HerinCalculator.roundNearest(0.02, 0.05), 1e-9)
        assertEquals(0.0, HerinCalculator.roundNearest(0.0, 0.05), 1e-9)
        assertEquals(0.0, HerinCalculator.roundNearest(0.5, 0.0), 1e-9)
    }

    @Test fun `dose percentage is applied on G before trend and IOB`() {
        assertEquals(0.6, calc(pct = 100.0).units, 1e-9)
        assertEquals(0.3, calc(pct = 50.0).units, 1e-9)
        assertEquals(1.8, calc(pct = 300.0).units, 1e-9)
        assertEquals(0.0, calc(pct = 0.0).units, 1e-9)
        assertFalse(calc(pct = 0.0).deliver)
        // 0.3 + 1/3 x 0.3 - 0.1
        assertEquals(0.3, calc(pct = 50.0, trend = TrendArrow.FORTY_FIVE_UP, iob = 0.1).units, 1e-9)
    }

    @Test fun `dose percentage text is read, clamped to the range or falls back to 100`() {
        assertEquals(50.0, HerinDosePercent.percent("50"), 1e-9)
        assertEquals(62.5, HerinDosePercent.percent("62,5"), 1e-9)
        assertEquals(0.0, HerinDosePercent.percent("0"), 1e-9)
        assertEquals(300.0, HerinDosePercent.percent(" 300 "), 1e-9)
        assertEquals(100.0, HerinDosePercent.percent("301"))
        assertEquals(100.0, HerinDosePercent.percent("-5"))
        assertEquals(100.0, HerinDosePercent.percent("abc"))
        assertEquals(100.0, HerinDosePercent.percent(""))
        assertEquals(100.0, HerinDosePercent.percent(null))
    }
}

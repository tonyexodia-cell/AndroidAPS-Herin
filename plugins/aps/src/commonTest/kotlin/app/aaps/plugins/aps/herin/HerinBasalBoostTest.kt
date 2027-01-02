package app.aaps.plugins.aps.herin

import app.aaps.core.data.model.TrendArrow
import kotlin.test.Test
import kotlin.test.assertEquals

class HerinBasalBoostTest {

    private val now = 1_000_000_000L

    private fun factor(
        glucoseAgeMs: Long = 60_000L,
        glucose: Double = 150.0,
        trend: TrendArrow = TrendArrow.FORTY_FIVE_UP,
        minBg: Double = 120.0,
        horizon: Int = 180
    ) = HerinBasalBoost.factor(now, now - glucoseAgeMs, glucose, trend, minBg, horizon)

    @Test fun `factor is the duration of the insulin in hours`() {
        assertEquals(2.0, factor(horizon = 120), 1e-9)
        assertEquals(2.75, factor(horizon = 165), 1e-9)
        assertEquals(3.0, factor(horizon = 180), 1e-9)
        assertEquals(4.0, factor(horizon = 240), 1e-9)
    }

    @Test fun `only the rising arrows give the factor`() {
        val rising = setOf(TrendArrow.FORTY_FIVE_UP, TrendArrow.SINGLE_UP, TrendArrow.DOUBLE_UP, TrendArrow.TRIPLE_UP)
        for (t in TrendArrow.entries) {
            val expected = if (t in rising) 3.0 else 1.0
            assertEquals(expected, factor(trend = t), 1e-9, "arrow $t")
        }
    }

    @Test fun `glucose under the minimum or stale gives 1`() {
        assertEquals(1.0, factor(glucose = 119.0), 1e-9)
        assertEquals(3.0, factor(glucose = 120.0), 1e-9)
        assertEquals(1.0, factor(glucoseAgeMs = 10 * 60_000L), 1e-9)
        assertEquals(3.0, factor(glucoseAgeMs = 9 * 60_000L), 1e-9)
    }

    @Test fun `the smb prediction is not needed`() {
        assertEquals(3.0, factor(), 1e-9)
    }

    private val min = 60_000L

    @Test fun `runs per hour follow the duration of the insulin`() {
        assertEquals(6, HerinBasalLimiter.maxRuns(2.0))
        assertEquals(4, HerinBasalLimiter.maxRuns(2.75))
        assertEquals(4, HerinBasalLimiter.maxRuns(3.0))
        assertEquals(3, HerinBasalLimiter.maxRuns(4.0))
    }

    @Test fun `humalog gets 20 minutes then waits for the hour to pass`() {
        val l = HerinBasalLimiter()
        for (m in listOf(0, 5, 10, 15)) assertEquals(true, l.allow(now + m * min, true, 3.0), "minute $m")
        for (m in listOf(20, 25, 30, 35, 40, 45, 50, 55)) assertEquals(false, l.allow(now + m * min, true, 3.0), "minute $m")
        assertEquals(true, l.allow(now + 60 * min, true, 3.0))
        assertEquals(true, l.allow(now + 65 * min, true, 3.0))
    }

    @Test fun `actrapid gets 15 minutes per hour`() {
        val l = HerinBasalLimiter()
        for (m in listOf(0, 5, 10)) assertEquals(true, l.allow(now + m * min, true, 4.0), "minute $m")
        assertEquals(false, l.allow(now + 15 * min, true, 4.0))
    }

    @Test fun `oscillating arrow does not give more than the budget`() {
        val l = HerinBasalLimiter()
        // 10 minutes on, 5 off, 10 on, 5 off ...: only 4 runs get the factor in the hour
        var allowed = 0
        for (i in 0 until 12) {
            val wanted = i % 3 != 2
            if (l.allow(now + i * 5 * min, wanted, 3.0)) allowed++
        }
        assertEquals(4, allowed)
    }

    @Test fun `a refresh close to the last run costs nothing`() {
        val l = HerinBasalLimiter()
        assertEquals(true, l.allow(now, true, 3.0))
        assertEquals(true, l.allow(now + 60_000L, true, 3.0))
        for (m in listOf(5, 10, 15)) assertEquals(true, l.allow(now + m * min, true, 3.0), "minute $m")
        assertEquals(false, l.allow(now + 20 * min, true, 3.0))
    }

    @Test fun `nothing wanted or no factor never allows`() {
        val l = HerinBasalLimiter()
        assertEquals(false, l.allow(now, false, 3.0))
        assertEquals(false, l.allow(now, true, 1.0))
    }

    @Test fun `basal ceiling setting`() {
        assertEquals(0.0, HerinBasalCeiling.value(null), 1e-9)
        assertEquals(0.0, HerinBasalCeiling.value("0"), 1e-9)
        assertEquals(0.0, HerinBasalCeiling.value("abc"), 1e-9)
        assertEquals(0.0, HerinBasalCeiling.value("99"), 1e-9)
        assertEquals(0.0, HerinBasalCeiling.value("17"), 1e-9)
        assertEquals(0.0, HerinBasalCeiling.value("30"), 1e-9)
        // The old values under 6 are gone: they were not above the ceiling of AAPS anyway, and now mean "off".
        assertEquals(0.0, HerinBasalCeiling.value("3.5"), 1e-9)
        assertEquals(0.0, HerinBasalCeiling.value("5"), 1e-9)
        assertEquals(6.0, HerinBasalCeiling.value("6"), 1e-9)
        assertEquals(10.0, HerinBasalCeiling.value("10"), 1e-9)
        assertEquals(16.0, HerinBasalCeiling.value("16"), 1e-9)
        assertEquals(25.0, HerinBasalCeiling.value("25"), 1e-9)
        assertEquals(listOf("0", "6", "7", "8", "9", "10", "11", "12", "13", "14", "15", "16", "18", "20", "25"), HerinBasalCeiling.OPTION_IDS)
        assertEquals("0", HerinBasalCeiling.DEFAULT)
    }

    @Test fun `d must be above the high target at c`() {
        assertEquals(true, HerinBasalBoost.dAboveTarget(160.0, 140.0))
        assertEquals(false, HerinBasalBoost.dAboveTarget(140.0, 140.0))
        assertEquals(false, HerinBasalBoost.dAboveTarget(120.0, 140.0))
        assertEquals(false, HerinBasalBoost.dAboveTarget(0.0, -1.0)) // no D (not enough history)
        assertEquals(false, HerinBasalBoost.dAboveTarget(Double.NaN, 140.0))
    }

    @Test fun `outside the window the factor is two thirds and never under one`() {
        assertEquals(2.0, HerinBasalBoost.outsideWindow(3.0), 1e-9)
        assertEquals(4.0 / 3.0, HerinBasalBoost.outsideWindow(2.0), 1e-9)
        assertEquals(2.75 * 2.0 / 3.0, HerinBasalBoost.outsideWindow(2.75), 1e-9)
        assertEquals(8.0 / 3.0, HerinBasalBoost.outsideWindow(4.0), 1e-9)
        assertEquals(1.0, HerinBasalBoost.outsideWindow(1.0), 1e-9)
    }

    @Test fun `full and reduced factor share the same time budget`() {
        val l = HerinBasalLimiter()
        // Humalog: 4 runs of 5 minutes per hour in all, whatever the mix of x3 (in the window) and x2 (outside).
        assertEquals(true, l.allow(now, true, 3.0, 3.0))
        assertEquals(true, l.allow(now + 5 * min, true, 2.0, 3.0))
        assertEquals(true, l.allow(now + 10 * min, true, 3.0, 3.0))
        assertEquals(true, l.allow(now + 15 * min, true, 2.0, 3.0))
        assertEquals(false, l.allow(now + 20 * min, true, 2.0, 3.0))
        assertEquals(false, l.allow(now + 25 * min, true, 3.0, 3.0))
        assertEquals(true, l.allow(now + 60 * min, true, 2.0, 3.0))
    }
}

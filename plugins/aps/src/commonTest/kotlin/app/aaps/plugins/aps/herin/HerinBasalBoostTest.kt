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
        eventual: Double? = 160.0,
        eventualAgeMs: Long = 120_000L,
        target: Double = 100.0,
        horizon: Int = 180
    ) = HerinBasalBoost.factor(now, now - glucoseAgeMs, glucose, trend, minBg, eventual, now - eventualAgeMs, target, horizon)

    @Test fun `factor is the duration of the insulin in hours`() {
        assertEquals(2.0, factor(horizon = 120), 1e-9)
        assertEquals(2.75, factor(horizon = 165), 1e-9)
        assertEquals(3.0, factor(horizon = 180), 1e-9)
        assertEquals(4.0, factor(horizon = 240), 1e-9)
    }

    @Test fun `only the slight rise arrow gives the factor`() {
        for (t in TrendArrow.entries) {
            val expected = if (t == TrendArrow.FORTY_FIVE_UP) 3.0 else 1.0
            assertEquals(expected, factor(trend = t), 1e-9, "arrow $t")
        }
    }

    @Test fun `glucose under the minimum or stale gives 1`() {
        assertEquals(1.0, factor(glucose = 119.0), 1e-9)
        assertEquals(3.0, factor(glucose = 120.0), 1e-9)
        assertEquals(1.0, factor(glucoseAgeMs = 10 * 60_000L), 1e-9)
        assertEquals(3.0, factor(glucoseAgeMs = 9 * 60_000L), 1e-9)
    }

    @Test fun `smb prediction must be above the target and recent`() {
        assertEquals(1.0, factor(eventual = null), 1e-9)
        assertEquals(1.0, factor(eventual = 100.0, target = 100.0), 1e-9)
        assertEquals(1.0, factor(eventual = 90.0, target = 100.0), 1e-9)
        assertEquals(3.0, factor(eventual = 100.5, target = 100.0), 1e-9)
        assertEquals(1.0, factor(eventualAgeMs = 11 * 60_000L), 1e-9)
    }
}

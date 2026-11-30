package app.aaps.plugins.aps.herin

import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class HerinHypoTest {

    private val utc = TimeZone.UTC
    private val day = 24L * 60 * 60 * 1000
    private val now = 1_800_000_000_000L

    /** A reading at C of [daysAgo] days back (C = now + 3 h) with the given value. */
    private fun at(daysAgo: Int, mgdl: Double, offsetMin: Int = 0) =
        HerinGlucose(now + 3L * 60 * 60 * 1000 - daysAgo * day + offsetMin * 60_000L, mgdl)

    private fun run(history: List<HerinGlucose>, target: Double = 100.0, mode: HerinMode = HerinMode.ALL_DAYS, cap: Double = 180.0, threshold: Double = 80.0) =
        HerinHypo.compute(now, history, target, mode, cap, utc, thresholdMgdl = threshold)

    @Test fun `one hypo - Y is 80 minus it`() {
        val r = assertNotNull(run(listOf(at(1, 62.0), at(2, 90.0))))
        assertEquals(62.0, r.z)
        assertEquals(18.0, r.y)
        assertEquals(118.0, r.x)
        assertEquals(1, r.count)
    }

    @Test fun `two hypos - Y is the sum of both gaps`() {
        val r = assertNotNull(run(listOf(at(1, 74.0), at(2, 62.0), at(3, 90.0))))
        assertEquals(62.0, r.z)
        assertEquals(24.0, r.y)
        assertEquals(124.0, r.x)
        assertEquals(2, r.count)
    }

    @Test fun `three hypos - Y is the sum of three gaps`() {
        val r = assertNotNull(run(listOf(at(1, 70.0), at(2, 60.0), at(3, 75.0), at(4, 100.0))))
        assertEquals(35.0, r.y)
        assertEquals(135.0, r.x)
        assertEquals(3, r.count)
    }

    @Test fun `threshold setting - 80 to 100, default 80`() {
        assertEquals(80.0, HerinHypo.threshold(null))
        assertEquals(80.0, HerinHypo.threshold("abc"))
        assertEquals(80.0, HerinHypo.threshold("75"))
        assertEquals(85.0, HerinHypo.threshold("85"))
        assertEquals(100.0, HerinHypo.threshold("100"))
    }

    @Test fun `a higher threshold counts more values as hypos and raises Y`() {
        val h = listOf(at(1, 85.0), at(2, 70.0))
        // threshold 80: only 70 -> Y = 10
        assertEquals(10.0, assertNotNull(run(h)).y)
        // threshold 90: 85 and 70 -> Y = 5 + 20 = 25
        val r = assertNotNull(run(h, threshold = 90.0))
        assertEquals(25.0, r.y)
        assertEquals(2, r.count)
        // 85 is not a hypo at 80, a hypo at 85 is a value strictly under it
        assertNull(run(listOf(at(1, 85.0)), threshold = 85.0))
        assertEquals(1.0, assertNotNull(run(listOf(at(1, 84.0)), threshold = 85.0)).y)
    }

    @Test fun `both modes - Y is the average of the two modes, a mode without hypo is left out`() {
        // weekday mode: 3 weekly values (70, 70, 70): Y = 30
        // all days mode sees the same 7/14/21-day readings plus a day-2 hypo at 60 -> Y = 10 + 10 + 10 + 20 = 50
        val h = listOf(at(7, 70.0), at(14, 70.0), at(21, 70.0), at(2, 60.0))
        val all = assertNotNull(run(h, mode = HerinMode.ALL_DAYS))
        val weekly = assertNotNull(run(h, mode = HerinMode.SAME_WEEKDAY))
        val both = assertNotNull(run(h, mode = HerinMode.BOTH))
        assertEquals(50.0, all.y)
        assertEquals(30.0, weekly.y)
        assertEquals(40.0, both.y)
        assertEquals(60.0, both.z)
        // only the all days mode finds a hypo: its Y alone
        assertEquals(20.0, assertNotNull(run(listOf(at(2, 60.0)), mode = HerinMode.BOTH)).y)
        assertNull(run(listOf(at(2, 95.0)), mode = HerinMode.BOTH))
    }

    @Test fun `no hypo does nothing`() {
        assertNull(run(listOf(at(1, 95.0), at(2, 110.0))))
        assertNull(run(emptyList()))
    }

    @Test fun `cap setting - 160, 170 or 180, default 180`() {
        assertEquals(180.0, HerinHypo.maxTarget(null))
        assertEquals(180.0, HerinHypo.maxTarget("abc"))
        assertEquals(180.0, HerinHypo.maxTarget("150"))
        assertEquals(160.0, HerinHypo.maxTarget("160"))
        assertEquals(170.0, HerinHypo.maxTarget("170"))
        assertEquals(180.0, HerinHypo.maxTarget("180"))
    }

    @Test fun `X is capped at the chosen cap`() {
        val h = listOf(at(1, 45.0), at(2, 50.0))
        assertEquals(180.0, assertNotNull(run(h, target = 150.0)).x)
        assertEquals(170.0, assertNotNull(run(h, target = 150.0, cap = 170.0)).x)
        assertEquals(160.0, assertNotNull(run(h, target = 150.0, cap = 160.0)).x)
        assertEquals(65.0, assertNotNull(run(h, target = 150.0)).y)
    }

    @Test fun `a target already at or above the cap is never lowered`() {
        assertNull(run(listOf(at(1, 45.0), at(2, 50.0)), target = 180.0))
        assertNull(run(listOf(at(1, 45.0), at(2, 50.0)), target = 190.0))
        assertNull(run(listOf(at(1, 45.0)), target = 165.0, cap = 160.0))
    }

    @Test fun `80 itself is not a hypo, 79 is`() {
        assertNull(run(listOf(at(1, 80.0), at(2, 85.0))))
        assertEquals(1.0, assertNotNull(run(listOf(at(1, 79.0), at(2, 85.0)))).y)
    }

    @Test fun `one value per day, the closest to C, within 10 minutes`() {
        // day 1: a hypo 5 min away and a normal value closer: the closest (normal) is the day's value
        val h = listOf(at(1, 70.0, 5), at(1, 100.0, 1), at(2, 60.0), at(3, 65.0))
        val r = assertNotNull(run(h))
        assertEquals(60.0, r.z)
        assertEquals(2, r.count)
        // a hypo 11 minutes from C is not counted
        assertNull(run(listOf(at(1, 60.0, 11))))
    }

    @Test fun `same weekday mode looks at weeks`() {
        val week = 7 * day
        val h = listOf(
            HerinGlucose(now + 3L * 60 * 60 * 1000 - week, 70.0),
            HerinGlucose(now + 3L * 60 * 60 * 1000 - 2 * week, 65.0),
            at(1, 40.0) // another weekday: ignored in this mode
        )
        val r = assertNotNull(run(h, mode = HerinMode.SAME_WEEKDAY))
        assertEquals(65.0, r.z)
        assertEquals(2, r.count)
    }

    @Test fun `hypo search follows the horizon setting`() {
        val four = 4L * 60 * 60 * 1000
        val h = listOf(1, 2).map { HerinGlucose(now + four - it * day, 60.0) }
        assertNotNull(HerinHypo.compute(now, h, 100.0, HerinMode.ALL_DAYS, 180.0, utc, horizonHours = 4))
        assertNull(HerinHypo.compute(now, h, 100.0, HerinMode.ALL_DAYS, 180.0, utc, horizonHours = 3))
    }

    @Test fun `window text round trip`() {
        val w = HerinHypoWindow(end = 1_800_000_000_000L, x = 118.0, ownTimestamp = 1_799_999_000_000L)
        assertEquals(w, HerinHypo.parse(HerinHypo.format(w)))
        assertNull(HerinHypo.parse(""))
        assertNull(HerinHypo.parse("1,2"))
        assertNull(HerinHypo.parse("a,b,c"))
        assertEquals("", HerinHypo.format(null))
    }

    @Test fun `hypo frequency has its own default and the same list`() {
        assertEquals(10, HerinFrequency.minutes(null, HerinFrequency.HYPO_DEFAULT_MIN))
        assertEquals(10 * 60_000L, HerinFrequency.hypoMs("x"))
        assertEquals(15 * 60_000L, HerinFrequency.hypoMs("15"))
        assertEquals(10 * 60_000L, HerinFrequency.hypoMs("1"))
    }
}

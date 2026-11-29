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

    private fun run(history: List<HerinGlucose>, target: Double = 100.0, mode: HerinMode = HerinMode.ALL_DAYS, min: Int = 2) =
        HerinHypo.compute(now, history, target, mode, min, utc)

    @Test fun `lowest hypo is Z - example target 100, hypos 74 and 62`() {
        val r = assertNotNull(run(listOf(at(1, 74.0), at(2, 62.0), at(3, 90.0))))
        assertEquals(62.0, r.z)
        assertEquals(18.0, r.y)
        assertEquals(118.0, r.x)
        assertEquals(2, r.count)
    }

    @Test fun `fewer than two hypos does nothing`() {
        assertNull(run(listOf(at(1, 60.0), at(2, 95.0), at(3, 110.0))))
        assertNull(run(emptyList()))
    }

    @Test fun `minimum of hypos is a setting from 1 to 3`() {
        val one = listOf(at(1, 60.0), at(2, 95.0))
        val two = listOf(at(1, 60.0), at(2, 70.0))
        assertNotNull(run(one, min = 1))
        assertNull(run(one, min = 2))
        assertNotNull(run(two, min = 2))
        assertNull(run(two, min = 3))
        assertNotNull(run(two + at(3, 75.0), min = 3))
    }

    @Test fun `minimum setting - only 1, 2 or 3, default 2`() {
        assertEquals(2, HerinHypo.minValues(null))
        assertEquals(2, HerinHypo.minValues("abc"))
        assertEquals(2, HerinHypo.minValues("0"))
        assertEquals(2, HerinHypo.minValues("4"))
        assertEquals(1, HerinHypo.minValues("1"))
        assertEquals(3, HerinHypo.minValues("3"))
    }

    @Test fun `80 itself is not a hypo, 79 is`() {
        assertNull(run(listOf(at(1, 80.0), at(2, 79.0))))
        assertNotNull(run(listOf(at(1, 79.0), at(2, 70.0))))
    }

    @Test fun `X is capped at 180`() {
        val r = assertNotNull(run(listOf(at(1, 45.0), at(2, 50.0)), target = 150.0))
        assertEquals(35.0, r.y)
        assertEquals(180.0, r.x)
    }

    @Test fun `a target already at or above the cap is never lowered`() {
        assertNull(run(listOf(at(1, 45.0), at(2, 50.0)), target = 180.0))
        assertNull(run(listOf(at(1, 45.0), at(2, 50.0)), target = 190.0))
    }

    @Test fun `one value per day, the closest to C, within 10 minutes`() {
        // day 1: a hypo 5 min away and a normal value closer: the closest (normal) is the day's value
        val h = listOf(at(1, 70.0, 5), at(1, 100.0, 1), at(2, 60.0), at(3, 65.0))
        val r = assertNotNull(run(h))
        assertEquals(60.0, r.z)
        assertEquals(2, r.count)
        // a hypo 11 minutes from C is not counted
        assertNull(run(listOf(at(1, 60.0, 11), at(2, 60.0))))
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
        assertNotNull(HerinHypo.compute(now, h, 100.0, HerinMode.ALL_DAYS, 2, utc, horizonHours = 4))
        assertNull(HerinHypo.compute(now, h, 100.0, HerinMode.ALL_DAYS, 2, utc, horizonHours = 3))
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

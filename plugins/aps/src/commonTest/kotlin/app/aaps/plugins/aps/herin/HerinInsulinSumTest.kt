package app.aaps.plugins.aps.herin

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HerinInsulinSumTest {

    private val h = 3_600_000L

    @Test fun hoursFollowThePatientAge() {
        assertEquals(2, HerinInsulinSum.hours(isChild = true, isTeenage = false))
        assertEquals(3, HerinInsulinSum.hours(isChild = false, isTeenage = true))
        assertEquals(4, HerinInsulinSum.hours(isChild = false, isTeenage = false))
    }

    @Test fun onlyTheBolusesOfThePeriodCount() {
        val now = 100 * h
        val list = listOf(now - 5 * h to 5.0, now - 3 * h to 2.0, now - 1 * h to 3.0)
        assertEquals(5.0, HerinInsulinSum.total(list, now, 4), 1e-9)
        assertEquals(3.0, HerinInsulinSum.total(list, now, 2), 1e-9)
    }

    @Test fun blockedAtTheMealShareAndFreeAgainWhenTheOldOnesLeave() {
        val now = 100 * h
        val list = listOf(now - 3 * h to 6.0, now - 1 * h to 4.0)
        assertTrue(HerinInsulinSum.blocked(HerinInsulinSum.total(list, now, 4), 10.0))
        // two hours later the first bolus is out of the 4 h period
        assertFalse(HerinInsulinSum.blocked(HerinInsulinSum.total(list, now + 2 * h, 4), 10.0))
    }

    @Test fun belowTheShareIsFreeAndNoShareNeverBlocks() {
        assertFalse(HerinInsulinSum.blocked(9.8, 10.0))
        assertFalse(HerinInsulinSum.blocked(50.0, null))
        assertFalse(HerinInsulinSum.blocked(50.0, 0.0))
    }
}

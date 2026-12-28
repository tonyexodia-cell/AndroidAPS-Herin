package app.aaps.plugins.aps.herin

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class HerinMealTest {

    @Test fun dtqMixesMeanAndYesterday() {
        // mean of 7 = 40, yesterday 50 -> 45
        assertEquals(45.0, HerinMeal.dtq(listOf(40.0, 40.0, 40.0, 40.0, 30.0, 40.0, 50.0))!!, 1e-9)
    }

    @Test fun dtqKeepsOnlyLastSevenAndSkipsEmptyDays() {
        assertEquals(40.0, HerinMeal.dtq(listOf(100.0, 0.0, 40.0, 40.0, 40.0, 40.0, 40.0, 40.0, 40.0))!!, 1e-9)
    }

    @Test fun dtqWithFewDaysAndWithNone() {
        assertEquals(30.0, HerinMeal.dtq(listOf(30.0))!!, 1e-9)
        assertNull(HerinMeal.dtq(emptyList()))
        assertNull(HerinMeal.dtq(listOf(0.0)))
    }

    @Test fun incompleteDaysAreLeftOut() {
        // 12 and 5 are under half of 50: left out. mean of 50, 40, 48 = 46, last valid 48 -> 47
        assertEquals(47.0, HerinMeal.dtq(listOf(12.0, 50.0, 5.0, 40.0, 48.0))!!, 1e-9)
        // yesterday incomplete: the last valid day is used for the "yesterday" part
        assertEquals(42.5, HerinMeal.dtq(listOf(50.0, 40.0, 10.0))!!, 1e-9)
    }

    @Test fun a2NeverNegative() {
        assertEquals(18.0, HerinMeal.a2(34.8, 16.8), 1e-9)
        assertEquals(0.0, HerinMeal.a2(10.0, 16.8), 1e-9)
    }

    @Test fun basalElapsedOnlyCountsElapsedHours() {
        val h = 3_600_000L
        assertEquals(5.6, HerinMeal.basalBetween(6 * h, 14 * h) { 0.70 }, 1e-9)
        assertEquals(0.0, HerinMeal.basalBetween(10 * h, 10 * h) { 0.70 }, 1e-9)
        // 7 minutes: one 5 minute step and one of 2 minutes
        assertEquals(1.2 * 7 / 60.0, HerinMeal.basalBetween(0, 7 * 60_000L) { 1.2 }, 1e-9)
    }

    @Test fun firstMealGivesC2MinusIob() {
        // A2 = 18, 3 meals -> C2 = 6, IOB 1 -> 5
        assertEquals(5.0, HerinMeal.dose(18.0, 3, 1, 0.0, 0.0, 1.0, 0.5), 1e-9)
    }

    @Test fun secondMealCatchesUp() {
        // meal 1 gave 5 (plus 0 basal over the margin): meal 2 target 12 - 5 - IOB 0 = 7, capped at 1.5 x 6 = 9 -> 7
        assertEquals(7.0, HerinMeal.dose(18.0, 3, 2, 5.0, 0.0, 0.0, 0.5), 1e-9)
    }

    @Test fun capAtOneAndHalfShare() {
        // nothing given and a big deficit at meal 3 : 18 - 0 = 18 but cap 9
        assertEquals(9.0, HerinMeal.dose(18.0, 3, 3, 0.0, 0.0, 0.0, 0.5), 1e-9)
    }

    @Test fun nothingLeftGivesZero() {
        assertEquals(0.0, HerinMeal.dose(18.0, 3, 4, 18.0, 0.0, 0.0, 0.5), 1e-9)
        assertEquals(0.0, HerinMeal.dose(18.0, 3, 1, 25.0, 0.0, 0.0, 0.5), 1e-9)
    }

    @Test fun fourthClickGivesTheRemainder() {
        // 16 given, 18 allowed: 4th click gives the 2 that are left
        assertEquals(2.0, HerinMeal.dose(18.0, 3, 4, 16.0, 0.0, 0.0, 0.5), 1e-9)
    }

    @Test fun basalIsNotCountedAsMealInsulin() {
        // 14 U delivered of which 5.6 basal: D = 8.4 ; meal 2 target 12 -> 3.6 -> 3.5
        assertEquals(3.5, HerinMeal.dose(18.0, 3, 2, 14.0, 5.6, 0.0, 0.5), 1e-9)
    }

    @Test fun negativeIobRaisesTheDose() {
        assertEquals(6.5, HerinMeal.dose(18.0, 3, 1, 0.0, 0.0, -0.5, 0.5), 1e-9)
    }

    @Test fun noA2NoDose() {
        assertEquals(0.0, HerinMeal.dose(0.0, 3, 1, 0.0, 0.0, 0.0, 0.5), 1e-9)
    }

    @Test fun factorByInsulin() {
        assertEquals(3.0 / 4.0, HerinMeal.factor(240), 1e-9)
        assertEquals(2.0 / 4.0, HerinMeal.factor(180), 1e-9)
        assertEquals(2.0 / 4.0, HerinMeal.factor(165), 1e-9)
        assertEquals(1.0 / 4.0, HerinMeal.factor(120), 1e-9)
    }

    @Test fun twoThirdsOfTheShareAtTheFirstMeal() {
        // C2 = 9, Humalog, IOB 1 : 6 - 1 = 5
        assertEquals(5.0, HerinMeal.dose(27.0, 3, 1, 0.0, 0.0, 1.0, 0.5, 2.0 / 3.0), 1e-9)
    }

    @Test fun shortfallIsAddedAtTheNextMeal() {
        // 6 given at meal 1, nothing else: meal 2 = 3 (shortfall) + 6 = 9
        assertEquals(9.0, HerinMeal.dose(27.0, 3, 2, 6.0, 0.0, 0.0, 0.5, 2.0 / 3.0), 1e-9)
        // SMB or Hérin gave 1 more in between: 2 + 6 = 8
        assertEquals(8.0, HerinMeal.dose(27.0, 3, 2, 7.0, 0.0, 0.0, 0.5, 2.0 / 3.0), 1e-9)
    }

    @Test fun apidraGivesOneThird() {
        assertEquals(2.0, HerinMeal.dose(27.0, 3, 1, 0.0, 0.0, 1.0, 0.5, 1.0 / 3.0), 1e-9)
    }

    @Test fun capStaysOnTheWholeShare() {
        // big shortfall (nothing given by meal 3): 18 + 6 = 24 but cap 1.5 x 9 = 13.5
        assertEquals(13.5, HerinMeal.dose(27.0, 3, 3, 0.0, 0.0, 0.0, 0.5, 2.0 / 3.0), 1e-9)
    }
}

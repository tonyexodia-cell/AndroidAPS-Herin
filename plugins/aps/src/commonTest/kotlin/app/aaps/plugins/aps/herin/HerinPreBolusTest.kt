package app.aaps.plugins.aps.herin

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HerinPreBolusTest {

    private val min = 60_000L
    private val h = 60 * min

    @Test fun peakTimesCoverTodayAndTheNextDay() {
        val times = HerinPreBolus.peakTimes(1_000 * h, 1_024 * h, listOf(8, 28))   // 2 h and 7 h after the day start
        assertEquals(listOf(1_002 * h, 1_007 * h, 1_026 * h, 1_031 * h), times)
    }

    @Test fun windowRunsFromPeakMinusLeadToThePeak() {
        val peak = 100 * h
        val lead = 3 * h
        assertNull(HerinPreBolus.activePeak(peak - lead - 1, listOf(peak), lead))
        assertEquals(peak, HerinPreBolus.activePeak(peak - lead, listOf(peak), lead))
        assertEquals(peak, HerinPreBolus.activePeak(peak, listOf(peak), lead))
        assertNull(HerinPreBolus.activePeak(peak + 1, listOf(peak), lead))
    }

    @Test fun overlappingWindowsTakeTheNearestPeak() {
        val first = 100 * h
        val second = first + 150 * min
        assertEquals(first, HerinPreBolus.activePeak(first - h, listOf(first, second), 3 * h))
        assertEquals(second, HerinPreBolus.activePeak(first + 10 * min, listOf(first, second), 3 * h))
    }

    @Test fun predictionIsTheNearestPointWithinTheTolerance() {
        val points = listOf(0L to 150.0, 5 * min to 140.0, 10 * min to 130.0)
        assertEquals(140.0, HerinPreBolus.predictionAt(points, 4 * min))
        assertEquals(130.0, HerinPreBolus.predictionAt(points, 20 * min))
        assertNull(HerinPreBolus.predictionAt(points, 40 * min))
        assertNull(HerinPreBolus.predictionAt(emptyList(), 0))
    }

    @Test fun fullDoseIsAQuarterOfTheShare() {
        val r = HerinPreBolus.dose(share = 20.0, state = null, predictionAtPeak = 140.0, targetMgdl = 110.0, isfMgdl = 50.0)
        assertEquals(5.0, r.dose, 1e-9)
        assertEquals(5.0, r.budget, 1e-9)
    }

    @Test fun predictionAtTheTargetGivesTheFullDose() {
        assertEquals(5.0, HerinPreBolus.dose(20.0, null, 110.0, 110.0, 50.0).dose, 1e-9)
    }

    @Test fun predictionUnderTheTargetReducesTheDoseByTheMissingUnits() {
        // 50 mg/dL under the target with an ISF of 50 = 1 U less
        assertEquals(4.0, HerinPreBolus.dose(20.0, null, 60.0, 110.0, 50.0).dose, 1e-9)
    }

    @Test fun predictionFarUnderTheTargetGivesNothing() {
        assertEquals(0.0, HerinPreBolus.dose(20.0, null, -200.0, 110.0, 50.0).dose, 1e-9)
    }

    @Test fun withoutPredictionNothingIsSent() {
        assertEquals(0.0, HerinPreBolus.dose(20.0, null, null, 110.0, 50.0).dose, 1e-9)
        val state = HerinPreBolus.State(100 * h, 5.0, 2.0)
        assertEquals(0.0, HerinPreBolus.dose(20.0, state, null, 110.0, 50.0).dose, 1e-9)
    }

    @Test fun nothingMoreIsSentWhenTheBudgetIsSent() {
        val state = HerinPreBolus.State(peak = 100 * h, budget = 5.0, sent = 5.0)
        assertEquals(0.0, HerinPreBolus.dose(20.0, state, 140.0, 110.0, 50.0).dose, 1e-9)
    }

    @Test fun theMissingPartIsSentWhenThePredictionRises() {
        // First: prediction 50 mg/dL under the target (1 U less): 4 U sent out of a budget of 5.
        val state = HerinPreBolus.State(100 * h, 5.0, 4.0)
        // Later the prediction is at the target: the missing 1 U is sent, never above the budget.
        assertEquals(1.0, HerinPreBolus.dose(20.0, state, 110.0, 110.0, 50.0).dose, 1e-9)
        assertEquals(1.0, HerinPreBolus.dose(20.0, state, 200.0, 110.0, 50.0).dose, 1e-9)
    }

    @Test fun stateIsWrittenAndReadBack() {
        val state = HerinPreBolus.State(1_234_567L, 4.5, 2.25)
        assertEquals(state, HerinPreBolus.parse(HerinPreBolus.format(state)))
        assertNull(HerinPreBolus.parse(""))
        assertNull(HerinPreBolus.parse("abc"))
        assertNull(HerinPreBolus.parse(HerinPreBolus.format(null)))
        assertNotNull(HerinPreBolus.parse("1;2;3"))
        assertTrue(HerinPreBolus.format(null).isEmpty())
    }

    @Test fun theAlertIsPutOffForTwentyMinutes() {
        val now = 1_000 * h
        val until = HerinPreBolus.snoozeUntil(now)
        assertEquals(now + 20 * min, until)
        assertEquals(false, HerinPreBolus.alertAllowed(now, until))
        assertEquals(false, HerinPreBolus.alertAllowed(now + 20 * min - 1, until))
        assertEquals(true, HerinPreBolus.alertAllowed(now + 20 * min, until))
        assertEquals(true, HerinPreBolus.alertAllowed(now, 0L))
    }

    @Test fun whatWasNotInjectedIsInTheNextDoseWithoutBeingCountedTwice() {
        // Nothing injected after the first alert: the next dose is the same budget, not twice.
        assertEquals(5.0, HerinPreBolus.dose(20.0, null, 140.0, 110.0, 50.0).dose, 1e-9)
        // Part injected (4 U of 5): the next alert holds the rest only.
        assertEquals(1.0, HerinPreBolus.dose(20.0, HerinPreBolus.State(100 * h, 5.0, 4.0), 140.0, 110.0, 50.0).dose, 1e-9)
    }
}

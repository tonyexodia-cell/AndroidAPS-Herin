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

    @Test fun fullDoseIsAQuarterOfTheShareMinusTheHerinIob() {
        val r = HerinPreBolus.dose(share = 20.0, iobH = 1.0, state = null, predictionAtPeak = 140.0, targetMgdl = 110.0, isfMgdl = 50.0)
        assertEquals(4.0, r.dose, 1e-9)
        assertEquals(4.0, r.budget, 1e-9)
    }

    @Test fun noDoseWhenTheHerinIobIsAlreadyAtAQuarter() {
        assertEquals(0.0, HerinPreBolus.dose(20.0, 5.0, null, 140.0, 110.0, 50.0).dose, 1e-9)
        assertEquals(0.0, HerinPreBolus.dose(20.0, 7.0, null, 140.0, 110.0, 50.0).dose, 1e-9)
    }

    @Test fun predictionUnderTheTargetReducesTheDoseByTheMissingUnits() {
        // 50 mg/dL under the target with an ISF of 50 = 1 U less: budget 5, dose 4
        assertEquals(4.0, HerinPreBolus.dose(20.0, 0.0, null, 60.0, 110.0, 50.0).dose, 1e-9)
    }

    @Test fun predictionFarUnderTheTargetGivesNothing() {
        assertEquals(0.0, HerinPreBolus.dose(20.0, 0.0, null, -200.0, 110.0, 50.0).dose, 1e-9)
    }

    @Test fun withoutPredictionNothingIsSent() {
        assertEquals(0.0, HerinPreBolus.dose(20.0, 0.0, null, null, 110.0, 50.0).dose, 1e-9)
        val state = HerinPreBolus.State(100 * h, 5.0, 2.0)
        assertEquals(0.0, HerinPreBolus.dose(20.0, 0.0, state, null, 110.0, 50.0).dose, 1e-9)
    }

    @Test fun nothingMoreIsSentWhenTheBudgetIsSent() {
        val state = HerinPreBolus.State(peak = 100 * h, budget = 5.0, sent = 5.0)
        assertEquals(0.0, HerinPreBolus.dose(20.0, 4.0, state, 140.0, 110.0, 50.0).dose, 1e-9)
    }

    @Test fun theBudgetOfThePeakIsKeptWhileTheHerinIobChanges() {
        // The budget noted at the first delivery (5 U) holds, whatever the IA-H is now.
        val state = HerinPreBolus.State(100 * h, 5.0, 4.0)
        assertEquals(1.0, HerinPreBolus.dose(20.0, 4.5, state, 140.0, 110.0, 50.0).dose, 1e-9)
    }

    @Test fun theTotalPredictionAlreadyHoldsWhatWasSent() {
        // 4 U of 5 sent; the total prediction fell 50 mg/dL under the target (1 U): the smaller of 5-4 and 5-1 is 1.
        val state = HerinPreBolus.State(100 * h, 5.0, 4.0)
        assertEquals(1.0, HerinPreBolus.dose(20.0, 0.0, state, 60.0, 110.0, 50.0).dose, 1e-9)
        // 3 U sent; the prediction is 100 mg/dL under the target (2 U): 5-3 = 2 and 5-2 = 3, so 2.
        assertEquals(2.0, HerinPreBolus.dose(20.0, 0.0, HerinPreBolus.State(100 * h, 5.0, 3.0), 10.0, 110.0, 50.0).dose, 1e-9)
        // 1 U sent; the prediction is 200 mg/dL under the target (4 U): 5-1 = 4 and 5-4 = 1, so 1.
        assertEquals(1.0, HerinPreBolus.dose(20.0, 0.0, HerinPreBolus.State(100 * h, 5.0, 1.0), -90.0, 110.0, 50.0).dose, 1e-9)
    }

    @Test fun totalPredictionTakesOffTheEffectOfHerinInsulinStillToAct() {
        // The IA-H is 2 U now and 1 U in 30 min: 1 U will act by then, 50 mg/dL with an ISF of 50.
        val iobH = { t: Long -> if (t <= 0L) 2.0 else if (t <= 30 * min) 1.0 else 0.0 }
        val points = listOf(0L to 150.0, 30 * min to 140.0, 60 * min to 130.0)
        val total = HerinPreBolus.totalPrediction(points, 50.0, 0L, iobH)
        assertEquals(150.0, total[0].second, 1e-9)
        assertEquals(90.0, total[1].second, 1e-9)
        assertEquals(30.0, total[2].second, 1e-9)
        assertTrue(HerinPreBolus.totalPrediction(emptyList(), 50.0, 0L, iobH).isEmpty())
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
}

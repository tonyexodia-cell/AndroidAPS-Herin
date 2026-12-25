package app.aaps.plugins.aps.herin

import kotlin.test.Test
import kotlin.test.assertEquals

class HerinIobForecastTest {

    private val min = 60_000L
    private val dia = 180 * min

    // Straight line decay over 3 hours, easy to check by hand.
    private fun fraction(age: Long): Double = if (age < 0) 0.0 else (1.0 - age.toDouble() / dia).coerceIn(0.0, 1.0)

    @Test fun noDeliveryBelowMinimumGlucoseJustDecaysTheExistingIob() {
        // existing 2 U now, gone after 3 h: at C (3 h) nothing is left. Glucose always under the minimum.
        val v = HerinIobForecast.iobAtC(0, 180, { 2.0 * fraction(it) }, ::fraction, { 200.0 }, { 100.0 }, 100.0, 50.0, 120.0, 0.05)
        assertEquals(0.0, v, 1e-9)
    }

    @Test fun existingIobDecaysToC() {
        val v = HerinIobForecast.iobAtC(0, 90, { 2.0 * fraction(it) }, ::fraction, { 200.0 }, { 100.0 }, 100.0, 50.0, 120.0, 0.05)
        assertEquals(1.0, v, 1e-9)
    }

    @Test fun deliveryWhenGlucoseIsAboveTheMinimum() {
        // D 200, target 100, ISF 50 -> G = 2 U. First cycle delivers 2 U (IOB-H 0); later cycles deliver only what the decay freed.
        val v = HerinIobForecast.iobAtC(0, 180, { 0.0 }, ::fraction, { 200.0 }, { 150.0 }, 100.0, 50.0, 120.0, 0.05)
        // the first dose is fully decayed at C, the later ones keep the IOB near G but never above it
        assert(v > 0.0 && v <= 2.0 + 1e-9) { "iob at C = $v" }
    }

    @Test fun neverAboveG() {
        val v = HerinIobForecast.iobAtC(0, 180, { 1.5 * fraction(it) }, ::fraction, { 200.0 }, { 150.0 }, 100.0, 50.0, 120.0, 0.05)
        assert(v <= 2.0 + 1e-9) { "iob at C = $v" }
    }

    @Test fun invalidIsfDeliversNothing() {
        val v = HerinIobForecast.iobAtC(0, 90, { 2.0 * fraction(it) }, ::fraction, { 200.0 }, { 150.0 }, 100.0, 0.0, 120.0, 0.05)
        assertEquals(1.0, v, 1e-9)
    }

    @Test fun dAtOrBelowTargetDeliversNothing() {
        val v = HerinIobForecast.iobAtC(0, 90, { 0.0 }, ::fraction, { 90.0 }, { 150.0 }, 100.0, 50.0, 120.0, 0.05)
        assertEquals(0.0, v, 1e-9)
    }

    @Test fun maxIobIsShareMinusForecastAndNeverNegative() {
        assertEquals(5.5, HerinIobForecast.maxIob(9.5, 4.0), 1e-9)
        assertEquals(0.0, HerinIobForecast.maxIob(3.0, 4.0), 1e-9)
    }
}

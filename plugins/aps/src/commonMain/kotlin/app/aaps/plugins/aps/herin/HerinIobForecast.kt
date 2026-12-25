package app.aaps.plugins.aps.herin

import kotlin.math.max

/**
 * Forecast of Hérin's own IOB at the hour C, used by the dynamic IOB max of the SMB (experimental).
 *
 * Hérin does not depend on the live glucose but on the glucose of the past days (D), so what it will deliver until C can be
 * played ahead: at each dose cycle between now and C the same formula is run (H = G - IOB-H, with D of that moment).
 * It delivers when the usual glucose of that moment (median of the past days) is at or above the minimum glucose to deliver,
 * and not otherwise. Each simulated dose then decays with the insulin curve, like a real one.
 */
object HerinIobForecast {

    /**
     * @param now the moment of the first cycle (the current one)
     * @param horizonMinutes C = now + this
     * @param existingIob IOB-H of the boluses Hérin already delivered, at the given time (decay included)
     * @param doseFraction share of a dose still active after the given age in ms (1 at age 0, 0 when the insulin is gone)
     * @param dAt D (glucose at C) of a delivery made at the given time
     * @param glucoseAt the glucose Hérin would see at the given time: the real one now, the usual (median) one later
     * @param targetMgdl target in mg/dL, [isfMgdl] sensitivity in mg/dL per unit
     * @param minBgMgdl under this glucose nothing is delivered
     * @param step pump bolus step, doses are rounded to it
     * @return IOB-H at C, existing boluses and simulated doses together
     */
    fun iobAtC(
        now: Long,
        horizonMinutes: Int,
        existingIob: (Long) -> Double,
        doseFraction: (Long) -> Double,
        dAt: (Long) -> Double,
        glucoseAt: (Long) -> Double,
        targetMgdl: Double,
        isfMgdl: Double,
        minBgMgdl: Double,
        step: Double,
        cycleMs: Long = HerinFrequency.DOSE_CYCLE_MS
    ): Double {
        val c = now + horizonMinutes * 60_000L
        val doses = mutableListOf<Pair<Long, Double>>()
        fun iobAt(t: Long): Double = existingIob(t) + doses.sumOf { (time, units) -> units * doseFraction(t - time) }
        if (isfMgdl > 0.0 && isfMgdl.isFinite()) {
            var t = now
            while (t < c) {
                if (glucoseAt(t) >= minBgMgdl) {
                    val g = max(0.0, dAt(t) - targetMgdl) / isfMgdl
                    val h = max(0.0, g - max(0.0, iobAt(t)))
                    val dose = HerinCalculator.roundNearest(h, step)
                    if (dose > 0.0) doses += t to dose
                }
                t += cycleMs
            }
        }
        return max(0.0, iobAt(c))
    }

    /** The dynamic IOB max: the share of one meal minus the IOB-H forecast at C. Never negative. */
    fun maxIob(mealShare: Double, iobHAtC: Double): Double = max(0.0, mealShare - iobHAtC)
}

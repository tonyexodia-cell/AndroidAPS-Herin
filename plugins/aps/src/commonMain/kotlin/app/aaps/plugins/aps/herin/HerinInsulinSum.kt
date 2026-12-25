package app.aaps.plugins.aps.herin

/**
 * Safety "sum of insulin outside the basal": the insulin given by bolus (manual, meal, SMB, Hérin) during the period
 * of the patient age must not reach the share of one meal. Past that, no SMB and no Hérin dose until the oldest
 * boluses leave the period. Everything or nothing: no dose is shortened. The basal is not affected.
 */
object HerinInsulinSum {

    const val CHILD_HOURS = 4
    const val TEENAGE_HOURS = 5
    const val ADULT_HOURS = 6

    /** The period in hours for the age of the patient setting of AAPS (child 4, teenager 5, others 6). */
    fun hours(isChild: Boolean, isTeenage: Boolean): Int = when {
        isChild    -> CHILD_HOURS
        isTeenage  -> TEENAGE_HOURS
        else       -> ADULT_HOURS
    }

    /** The boluses (time, units) inside the period that ends now. */
    fun total(boluses: List<Pair<Long, Double>>, now: Long, hours: Int): Double {
        val from = now - hours * 3_600_000L
        return boluses.filter { it.first in from..now }.sumOf { it.second }
    }

    /** True when the sum has reached the share of one meal. Never true without a share. */
    fun blocked(total: Double, mealShare: Double?): Boolean = mealShare != null && mealShare > 0.0 && total >= mealShare - 1e-9
}

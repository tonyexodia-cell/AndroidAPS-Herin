package app.aaps.plugins.aps.herin

import kotlin.math.max
import kotlin.math.min

/**
 * The arithmetic of the meal estimate (experimental), without any data access.
 *
 * DTQ = 50 % mean of the last 7 whole days + 50 % yesterday (days under half of the biggest day are left out). A2 = DTQ minus the profile basal over 24 h (never negative).
 * C2 = A2 / meals per day. At meal n, the dose is what the first n meals should have received (n x C2, never more than A2),
 * minus what was already given beyond the basal today (D), minus the IOB. It is capped at 1.5 x C2 and at what is left
 * of A2, and never negative. A negative IOB is not cut: it raises the dose and the surplus is taken off next time through D.
 */
object HerinMeal {

    const val NOTE = "Repas Hérin"
    const val DEFAULT_MEALS = "3"
    const val DEFAULT_DAY_START = "6"
    const val MAX_FACTOR = 1.5
    const val STEP_MS = 5 * 60 * 1000L

    val MEALS_OPTIONS = listOf(2, 3, 4, 5, 6)
    val DAY_START_OPTIONS = (0..12).toList()

    fun meals(id: String?): Int = id?.toIntOrNull()?.takeIf { it in MEALS_OPTIONS } ?: DEFAULT_MEALS.toInt()
    fun dayStartHour(id: String?): Int = id?.toIntOrNull()?.takeIf { it in DAY_START_OPTIONS } ?: DEFAULT_DAY_START.toInt()

    /**
     * Daily dose used. [days] are the totals of the whole days, oldest first, yesterday last; days without data (0 or less)
     * are left out. Fewer than 7: those that exist are averaged. Null when there is no day.
     */
    fun dtq(days: List<Double>): Double? {
        val last7 = days.filter { it > 0.0 }.takeLast(7)
        if (last7.isEmpty()) return null
        // A day under half of the biggest day of the week is an incomplete day (data missing): left out of both parts.
        val biggest = last7.max()
        val valid = last7.filter { it >= biggest / 2.0 }
        val mean = valid.average()
        return 0.5 * mean + 0.5 * valid.last()
    }

    fun a2(dtq: Double, basal24h: Double): Double = max(0.0, dtq - basal24h)

    /**
     * Profile basal (U) between [start] and [end]: each 5 minute step uses the rate in force at its start
     * ([ratePerHour] gets the time of the step), the last step is counted for the minutes that are left.
     */
    inline fun basalBetween(start: Long, end: Long, ratePerHour: (Long) -> Double): Double {
        if (end <= start) return 0.0
        var total = 0.0
        var t = start
        while (t < end) {
            val len = min(STEP_MS, end - t)
            total += ratePerHour(t) * len / 3_600_000.0
            t += len
        }
        return total
    }

    /**
     * Share of the meal given at once, by insulin (the duration set in the Hérin settings): regular insulin (4 h) three quarters of the share,
     * NovoRapid / Humalog / Aspart / Lyumjev / Fiasp (2 h 45 and 3 h) two quarters, Apidra (2 h) one quarter.
     * The last quarter is given ahead by the pre-bolus; if it could not be given it stays in the shortfall.
     * What is not given stays in the shortfall and is added at the next meal.
     */
    fun factor(horizonMinutes: Int): Double = when {
        horizonMinutes >= 240 -> 3.0 / 4.0
        horizonMinutes <= 120 -> 1.0 / 4.0
        else                  -> 2.0 / 4.0
    }

    fun insulinLabel(horizonMinutes: Int): String = when {
        horizonMinutes >= 240 -> "Umuline / Actrapid"
        horizonMinutes <= 120 -> "Apidra"
        horizonMinutes <= 165 -> "Lyumjev / Fiasp"
        else                  -> "NovoRapid / Humalog / Aspart"
    }

    /**
     * Dose = shortfall of the earlier meals ((meal - 1) x C2 - what was given) + [factor] x C2 - IOB, never above 1.5 x the whole share
     * and the rest of the day's budget. [meal] is the number of the meal (1 for the first of the day). [step] is the pump bolus step.
     */
    fun dose(a2: Double, meals: Int, meal: Int, delivered: Double, basalElapsed: Double, iob: Double, step: Double, factor: Double = 1.0): Double {
        if (meals <= 0 || a2 <= 0.0) return 0.0
        val c2 = a2 / meals
        val d = delivered - basalElapsed
        val target = min((meal - 1) * c2 + factor * c2, a2)
        val raw = min(min(target - d - iob, MAX_FACTOR * c2), a2 - d)
        return HerinCalculator.roundNearest(max(0.0, raw), step)
    }
}

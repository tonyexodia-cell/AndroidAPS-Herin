package app.aaps.plugins.aps.herin

import app.aaps.core.data.model.TrendArrow
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.time.Instant

/** How D is calculated: one answer in the Hérin settings, one of the two modes or both (the average of the two). */
enum class HerinMode(val id: String) {

    /** Median of the closest value to C on each of the last 30 days. */
    ALL_DAYS("all_days"),

    /** Median of the closest value to C on the same weekday, over the last 8 weeks. */
    SAME_WEEKDAY("same_weekday"),

    /** Both modes are calculated apart and the average is used. A mode without enough values is left out. */
    BOTH("both");

    companion object {

        /** Unknown or empty stored value: the 30 days mode. */
        fun fromId(id: String?): HerinMode = entries.firstOrNull { it.id == id } ?: ALL_DAYS
    }
}

/** A glucose reading in mg/dL. [timestamp] is epoch milliseconds. */
data class HerinGlucose(val timestamp: Long, val mgdl: Double)

/**
 * Outcome of one Hérin cycle. [units] is H before rounding to the pump step; it is 0.0 whenever [reason]
 * explains why nothing is to be delivered.
 */
data class HerinResult(
    val units: Double,
    val reason: String,
    val d: Double = 0.0,
    val e: Double = 0.0,
    val g: Double = 0.0,
    val iob: Double = 0.0,
    /** True when the data is missing or too old: the cycle is not used up, it is tried again as soon as data is there. */
    val dataIssue: Boolean = false
) {

    val deliver: Boolean get() = units > 0.0
}

/**
 * How far ahead Hérin looks: C = now + N minutes. Used for D and for the hypo prevention. The setting is named after the
 * insulin: Apidra 2 h, Lyumjev / Fiasp 2 h 45, NovoRapid / Humalog / Aspart 3 h (default), regular insulin 4 h.
 * The ids are the ones stored since the setting was in hours ("2", "3", "4"), plus "2.75".
 */
object HerinHorizon {

    val OPTIONS: Map<String, Int> = linkedMapOf("2" to 120, "2.75" to 165, "3" to 180, "4" to 240)
    const val DEFAULT_MINUTES = 180

    fun minutes(id: String?): Int = OPTIONS[id?.trim()] ?: DEFAULT_MINUTES
}

/** The glucose under which Hérin delivers nothing: a setting from 80 to 160 mg/dL by 10, 120 by default. */
object HerinMinBg {

    val OPTIONS = (80..160 step 10).toList()
    const val DEFAULT_MGDL = 120

    fun mgdl(id: String?): Double = (id?.toIntOrNull()?.takeIf { it in OPTIONS } ?: DEFAULT_MGDL).toDouble()
}

/** Percentage of the dose Hérin delivers: a free number from 0 to 300, 100 by default. Anything else falls back to 100. */
object HerinDosePercent {

    const val MIN = 0.0
    const val MAX = 300.0
    const val DEFAULT = 100.0

    fun percent(text: String?): Double {
        val v = text?.trim()?.replace(',', '.')?.toDoubleOrNull() ?: return DEFAULT
        return if (v.isFinite() && v in MIN..MAX) v else DEFAULT
    }
}

/** How often a Hérin cycle runs. One answer in the settings, from a fixed list (never 0 or 1 minute). */
object HerinFrequency {

    /** The hypo prevention search: 5 minutes is fine there, it does not send anything to the pump. */
    val OPTIONS = listOf(5, 10, 15, 20, 30, 60)

    /** The dose cycle: no 5 minutes, it would send a command to the pump for amounts too small to matter. */
    val DOSE_OPTIONS = listOf(10, 15, 20, 30, 60)
    const val DEFAULT_MIN = 20

    /** The hypo prevention is looked at more often than the dose: its own default. */
    const val HYPO_DEFAULT_MIN = 10

    fun minutes(id: String?, default: Int = DEFAULT_MIN): Int = id?.toIntOrNull()?.takeIf { it in OPTIONS } ?: default
    fun ms(id: String?): Long = (id?.toIntOrNull()?.takeIf { it in DOSE_OPTIONS } ?: DEFAULT_MIN) * 60_000L
    fun hypoMs(id: String?): Long = minutes(id, HYPO_DEFAULT_MIN) * 60_000L
}

/**
 * Pure Hérin formula. No limit of the base algorithm (IOB max, SMB max) is read here: Hérin has its own
 * safety rules, all of which are in [compute]:
 *  - glucose and trend older than 10 minutes, or missing: no delivery, nothing is estimated
 *  - current glucose below the minimum of the settings ([MIN_BG_MGDL], 120 mg/dL, unless changed): no delivery
 *  - trend: H = G - IA-H + k x G, k = 0 flat, +1/3 ↗, +2/3 ↑ ⇈, -1/3 ↘, -2/3 ↓, -3/3 two or three arrows down (H = 0)
 *  - Hérin's own IOB (the boluses it delivered, never counted below 0) is taken off G: Hérin only delivers what
 *    is still missing, so it can never pile up on its own insulin. The IOB of the base algorithm is not read
 *
 * A = base AAPS algorithm (not touched). B = now. C = B + N h (N = 2, 3 or 4 in the settings, 3 by default).
 * D = median of the glucose values closest to C (±10 min), one per period, in the mode chosen in the settings:
 * the last 30 days, or the same weekday over the last 8 weeks. Too few values: D is 0, nothing is delivered.
 * E = max(0, D - target). F = 1 / ISF. G = F * E (trend rule). H = max(0, G - IOB-H).
 */
object HerinCalculator {

    const val FRESH_MS = 10L * 60 * 1000
    const val WINDOW_MS = 10L * 60 * 1000
    const val DAYS = 30
    const val WEEKS = 8

    /** Fewest daily values accepted. The weekday mode has few values, so it asks for more. */
    private const val MIN_VALUES_ALL_DAYS = 1
    private const val MIN_VALUES_WEEKDAY = 3

    /** How far back the readings must be loaded for [mode]. */
    fun historyDays(mode: HerinMode): Long = when (mode) {
        HerinMode.ALL_DAYS    -> DAYS.toLong()
        HerinMode.SAME_WEEKDAY -> WEEKS * 7L
        HerinMode.BOTH         -> max(DAYS.toLong(), WEEKS * 7L)
    }
    const val MIN_BG_MGDL = 120.0

    /**
     * D. C is now + N hours (3 by default). For each past period the reading closest to C (same local clock time, ±10 min) is kept:
     *  - [HerinMode.ALL_DAYS]: each of the last [DAYS] days;
     *  - [HerinMode.SAME_WEEKDAY]: the same weekday of each of the last [WEEKS] weeks.
     * A period without a reading is skipped. D is the median of the kept values: the middle one when their
     * number is odd, the average of the two middle ones when it is even. 0.0 when there are too few values
     * (none for all days, fewer than 3 for the weekday mode). [history] must hold valid readings only.
     */
    /**
     * One glucose value per period (day, or same weekday of a week), the one closest to C = now + N hours (3 by default), within
     * ±10 min. A period without a reading is left out. Used by D and by the hypo prevention.
     */
    fun periodValues(
        now: Long,
        history: List<HerinGlucose>,
        mode: HerinMode,
        zone: TimeZone = TimeZone.currentSystemDefault(),
        horizonMinutes: Int = HerinHorizon.DEFAULT_MINUTES
    ): List<Double> {
        // Both modes: the values of the two, one after the other. D and the hypo prevention do not use this: they calculate each mode apart.
        if (mode == HerinMode.BOTH) return periodValues(now, history, HerinMode.ALL_DAYS, zone, horizonMinutes) + periodValues(now, history, HerinMode.SAME_WEEKDAY, zone, horizonMinutes)
        return periodSamples(now, history, mode, zone, horizonMinutes).map { it.second }
    }

    /** Number of periods of a mode: 30 days, or 8 weeks. */
    fun periodCount(mode: HerinMode): Int = if (mode == HerinMode.SAME_WEEKDAY) WEEKS else DAYS

    /**
     * Same as [periodValues], with the rank of each period: 1 = the most recent (yesterday, or the same weekday of last
     * week), up to [periodCount] = the oldest. Not for [HerinMode.BOTH]: the modes are calculated apart.
     */
    fun periodSamples(
        now: Long,
        history: List<HerinGlucose>,
        mode: HerinMode,
        zone: TimeZone = TimeZone.currentSystemDefault(),
        horizonMinutes: Int = HerinHorizon.DEFAULT_MINUTES
    ): List<Pair<Int, Double>> {
        val c = Instant.fromEpochMilliseconds(now).plus(horizonMinutes, DateTimeUnit.MINUTE, zone)
        val samples = mutableListOf<Pair<Int, Double>>()
        val periods = periodCount(mode)
        val unit = if (mode == HerinMode.SAME_WEEKDAY) DateTimeUnit.WEEK else DateTimeUnit.DAY
        for (i in 1..periods) {
            // Same local clock time, i periods back: follows the daylight saving shift.
            val target = c.minus(i, unit, zone).toEpochMilliseconds()
            val closest = history
                .filter { abs(it.timestamp - target) <= WINDOW_MS }
                .minByOrNull { abs(it.timestamp - target) } ?: continue
            samples += i to closest.mgdl
        }
        return samples
    }

    fun computeD(
        now: Long,
        history: List<HerinGlucose>,
        mode: HerinMode,
        zone: TimeZone = TimeZone.currentSystemDefault(),
        horizonMinutes: Int = HerinHorizon.DEFAULT_MINUTES
    ): Double {
        if (mode == HerinMode.BOTH) {
            // Each mode apart, then the average. A mode with too few values gives 0 and is left out; both empty: 0.
            val parts = listOf(HerinMode.ALL_DAYS, HerinMode.SAME_WEEKDAY)
                .map { computeD(now, history, it, zone, horizonMinutes) }
                .filter { it > 0.0 }
            return if (parts.isEmpty()) 0.0 else parts.sum() / parts.size
        }
        val values = periodValues(now, history, mode, zone, horizonMinutes).toMutableList()
        val minValues = if (mode == HerinMode.ALL_DAYS) MIN_VALUES_ALL_DAYS else MIN_VALUES_WEEKDAY
        if (values.size < minValues) return 0.0
        values.sort()
        val mid = values.size / 2
        return if (values.size % 2 == 1) values[mid] else (values[mid - 1] + values[mid]) / 2.0
    }

    /**
     * Share of G added (or taken off) for the trend of the current reading:
     * flat 0, ↗ +1/3, ↑ ⇈ and three arrows up +2/3, ↘ -1/3, ↓ -2/3, two or three arrows down -3/3 (H = 0).
     */
    fun trendCoefficient(trend: TrendArrow): Double = when (trend) {
        TrendArrow.FORTY_FIVE_UP                                       -> 1.0 / 3.0
        TrendArrow.SINGLE_UP, TrendArrow.DOUBLE_UP, TrendArrow.TRIPLE_UP -> 2.0 / 3.0
        TrendArrow.FORTY_FIVE_DOWN                                     -> -1.0 / 3.0
        TrendArrow.SINGLE_DOWN                                         -> -2.0 / 3.0
        TrendArrow.DOUBLE_DOWN, TrendArrow.TRIPLE_DOWN                 -> -1.0
        else                                                           -> 0.0
    }

    private fun trendLabel(k: Double): String = when {
        k > 0.0 -> "+${(k * 3).let { if (it % 1.0 == 0.0) it.toInt() else it }}/3"
        k < 0.0 -> "${(k * 3).let { if (it % 1.0 == 0.0) it.toInt() else it }}/3"
        else    -> "0"
    }

    /**
     * @param glucose the current glucose, from the source AAPS already uses (same as the base algorithm)
     * @param trend the trend of that same reading
     * @param targetMgdl target, or the temporary target when one is active
     * @param isfMgdl insulin sensitivity in mg/dL per unit
     * @param horizonMinutes C = now + this many minutes (setting: 120, 165, 180 or 240)
     * @param minBgMgdl under this current glucose nothing is delivered (setting, 120 by default)
     * @param iobUnits Hérin's own IOB in units (its boluses only). A negative value is counted as 0.
     */
    fun compute(
        now: Long,
        glucose: HerinGlucose?,
        trend: TrendArrow?,
        history: List<HerinGlucose>,
        targetMgdl: Double,
        isfMgdl: Double,
        iobUnits: Double,
        mode: HerinMode,
        zone: TimeZone = TimeZone.currentSystemDefault(),
        minBgMgdl: Double = MIN_BG_MGDL,
        horizonMinutes: Int = HerinHorizon.DEFAULT_MINUTES,
        dosePercent: Double = HerinDosePercent.DEFAULT
    ): HerinResult {
        if (glucose == null || trend == null || trend == TrendArrow.NONE) return HerinResult(0.0, "Données absentes", dataIssue = true)
        if (now - glucose.timestamp >= FRESH_MS) return HerinResult(0.0, "Données périmées (10 min ou plus)", dataIssue = true)
        if (isfMgdl <= 0.0 || !isfMgdl.isFinite()) return HerinResult(0.0, "Sensibilité invalide")
        if (!iobUnits.isFinite()) return HerinResult(0.0, "IA invalide", dataIssue = true)
        if (glucose.mgdl < minBgMgdl) return HerinResult(0.0, "Glycémie < ${minBgMgdl.toInt()} : H = 0")

        val d = computeD(now, history, mode, zone, horizonMinutes)
        val e = max(0.0, d - targetMgdl)
        val f = 1.0 / isfMgdl
        // The percentage is applied on G, before the trend share and before IA-H is taken off.
        val g = f * e * (dosePercent / 100.0)
        val k = trendCoefficient(trend)
        val iob = max(0.0, iobUnits)
        // H = G - IA-H + k x G, never below 0. Two fast arrows down: k = -1, so H = 0.
        val h = max(0.0, g + k * g - iob)
        val why = if (g > 0.0 && h == 0.0) " (l'IA de Hérin couvre déjà G, ou tendance fortement descendante)" else ""
        return HerinResult(h, "D=$d E=$e dose=${dosePercent}% G=$g IA-H=$iob coef=${trendLabel(k)} H=$h tendance=${trend.text}$why", d, e, g, iob)
    }

    /**
     * Rounds to the nearest pump step: 0.04 U gives 0.05 U, 0.02 U gives 0. The extra (at most half a step) is
     * counted in Hérin's own IOB and taken off the next dose.
     */
    fun roundNearest(units: Double, step: Double): Double =
        if (step <= 0.0) 0.0 else floor(units / step + 0.5 + 1e-9) * step
}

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

/** How D is calculated. Exactly one mode is active, chosen in the Hérin settings. */
enum class HerinMode(val id: String) {

    /** Median of the closest value to C on each of the last 30 days. */
    ALL_DAYS("all_days"),

    /** Median of the closest value to C on the same weekday, over the last 8 weeks. */
    SAME_WEEKDAY("same_weekday");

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

/** How often a Hérin cycle runs. One answer in the settings, from a fixed list (never 0 or 1 minute). */
object HerinFrequency {

    val OPTIONS = listOf(5, 10, 15, 20, 30, 60)
    const val DEFAULT_MIN = 20

    fun minutes(id: String?): Int = id?.toIntOrNull()?.takeIf { it in OPTIONS } ?: DEFAULT_MIN
    fun ms(id: String?): Long = minutes(id) * 60_000L
}

/**
 * Pure Hérin formula. No limit of the base algorithm (IOB max, SMB max) is read here: Hérin has its own
 * safety rules, all of which are in [compute]:
 *  - glucose and trend older than 10 minutes, or missing: no delivery, nothing is estimated
 *  - current glucose below [MIN_BG_MGDL]: no delivery
 *  - trend: falling slowly (↘) G / 2; falling fast (↓, ⇊) G = 0; every other trend G x 1
 *  - Hérin's own IOB (the boluses it delivered, never counted below 0) is taken off G: Hérin only delivers what
 *    is still missing, so it can never pile up on its own insulin. The IOB of the base algorithm is not read
 *
 * A = base AAPS algorithm (not touched). B = now. C = B + 3 h.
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
    }
    const val MIN_BG_MGDL = 120.0

    /**
     * D. C is now + 3 h. For each past period the reading closest to C (same local clock time, ±10 min) is kept:
     *  - [HerinMode.ALL_DAYS]: each of the last [DAYS] days;
     *  - [HerinMode.SAME_WEEKDAY]: the same weekday of each of the last [WEEKS] weeks.
     * A period without a reading is skipped. D is the median of the kept values: the middle one when their
     * number is odd, the average of the two middle ones when it is even. 0.0 when there are too few values
     * (none for all days, fewer than 3 for the weekday mode). [history] must hold valid readings only.
     */
    fun computeD(now: Long, history: List<HerinGlucose>, mode: HerinMode, zone: TimeZone = TimeZone.currentSystemDefault()): Double {
        val c = Instant.fromEpochMilliseconds(now).plus(3, DateTimeUnit.HOUR, zone)
        val values = mutableListOf<Double>()
        val periods = if (mode == HerinMode.ALL_DAYS) DAYS else WEEKS
        val unit = if (mode == HerinMode.ALL_DAYS) DateTimeUnit.DAY else DateTimeUnit.WEEK
        for (i in 1..periods) {
            // Same local clock time, i periods back: follows the daylight saving shift.
            val target = c.minus(i, unit, zone).toEpochMilliseconds()
            val closest = history
                .filter { abs(it.timestamp - target) <= WINDOW_MS }
                .minByOrNull { abs(it.timestamp - target) } ?: continue
            values += closest.mgdl
        }
        val minValues = if (mode == HerinMode.ALL_DAYS) MIN_VALUES_ALL_DAYS else MIN_VALUES_WEEKDAY
        if (values.size < minValues) return 0.0
        values.sort()
        val mid = values.size / 2
        return if (values.size % 2 == 1) values[mid] else (values[mid - 1] + values[mid]) / 2.0
    }

    /**
     * @param glucose the current glucose, from the source AAPS already uses (same as the base algorithm)
     * @param trend the trend of that same reading
     * @param targetMgdl target, or the temporary target when one is active
     * @param isfMgdl insulin sensitivity in mg/dL per unit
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
        zone: TimeZone = TimeZone.currentSystemDefault()
    ): HerinResult {
        if (glucose == null || trend == null || trend == TrendArrow.NONE) return HerinResult(0.0, "Données absentes", dataIssue = true)
        if (now - glucose.timestamp >= FRESH_MS) return HerinResult(0.0, "Données périmées (10 min ou plus)", dataIssue = true)
        if (isfMgdl <= 0.0 || !isfMgdl.isFinite()) return HerinResult(0.0, "Sensibilité invalide")
        if (!iobUnits.isFinite()) return HerinResult(0.0, "IA invalide", dataIssue = true)
        if (glucose.mgdl < MIN_BG_MGDL) return HerinResult(0.0, "Glycémie < ${MIN_BG_MGDL.toInt()} : H = 0")

        val d = computeD(now, history, mode, zone)
        val e = max(0.0, d - targetMgdl)
        val f = 1.0 / isfMgdl
        val g = f * e * when (trend) {
            TrendArrow.FORTY_FIVE_DOWN                                       -> 0.5
            TrendArrow.SINGLE_DOWN, TrendArrow.DOUBLE_DOWN, TrendArrow.TRIPLE_DOWN, TrendArrow.NONE -> 0.0
            else                                                             -> 1.0
        }
        val iob = max(0.0, iobUnits)
        val h = max(0.0, g - iob)
        val why = if (g > 0.0 && h == 0.0) " (l'IA de Hérin couvre déjà G)" else ""
        return HerinResult(h, "D=$d E=$e G=$g IA-H=$iob H=$h tendance=${trend.text}$why", d, e, g, iob)
    }

    /** Rounds down to the pump step. Never rounds up: a value under one step gives 0. */
    fun roundDown(units: Double, step: Double): Double =
        if (step <= 0.0) 0.0 else floor(units / step + 1e-9) * step
}

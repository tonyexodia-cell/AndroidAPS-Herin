package app.aaps.plugins.aps.herin

import app.aaps.core.data.model.TrendArrow
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.toLocalDateTime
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

/**
 * Dynamic basal: while the glucose rises slightly, the SMB gets a bigger basal to work with.
 *
 * The factor is the duration of the insulin in hours (Apidra x2, Lyumjev/Fiasp x2.75, NovoRapid/Humalog/Aspart x3,
 * Umuline/Actrapid x4). It applies only when ALL of these hold, otherwise it is 1:
 *  - the glucose is fresh (under 10 minutes) and its arrow is the slight rise (45 degrees up);
 *  - the glucose is at least the minimum glucose to deliver.
 * The SMB prediction is deliberately not used: the point is to give the SMB room to correct BEFORE the high is predicted.
 * The factor is then limited in time by [HerinBasalLimiter].
 */
object HerinBasalBoost {

    const val FRESH_MS = 10 * 60_000L

    /** The arrows that can give the factor: slight rise, rise, strong rise, very strong rise. Flat or falling: never. */
    val RISING = setOf(TrendArrow.FORTY_FIVE_UP, TrendArrow.SINGLE_UP, TrendArrow.DOUBLE_UP, TrendArrow.TRIPLE_UP)

    fun factorOf(horizonMinutes: Int): Double = max(1.0, horizonMinutes / 60.0)

    /** Outside the window of the peaks, with all the other conditions met: two thirds of the factor (Humalog x2), never under 1. */
    fun outsideWindow(factor: Double): Double = max(1.0, factor * 2.0 / 3.0)

    fun factor(
        now: Long,
        glucoseTime: Long,
        glucoseMgdl: Double,
        trend: TrendArrow,
        minBgMgdl: Double,
        horizonMinutes: Int
    ): Double {
        if (now - glucoseTime >= FRESH_MS) return 1.0
        if (trend !in RISING) return 1.0
        if (!glucoseMgdl.isFinite() || glucoseMgdl < minBgMgdl) return 1.0
        return factorOf(horizonMinutes)
    }

    /** D (what Hérin expects at C) is above the high target at C. D = 0 means no D (not enough history): not above. */
    fun dAboveTarget(dMgdl: Double, highTargetMgdl: Double): Boolean =
        dMgdl.isFinite() && highTargetMgdl.isFinite() && dMgdl > 0.0 && dMgdl > highTargetMgdl
}

/**
 * Time safety of the dynamic basal: a budget over the last 60 minutes. The factor may apply during at most 1/factor of the
 * time (the factor being the duration of the insulin in hours: Humalog 3 h = a third of the time, Actrapid 4 h = a quarter),
 * whatever the way the arrow oscillates. Each run of the SMB (5 minutes) that gets the factor uses 5 minutes of the budget.
 * The budget is the same for the full factor (in the window of the peaks) and the reduced one (outside): it always comes from the full
 * factor, so together they never exceed it.
 */
class HerinBasalLimiter {

    private val runs = ArrayDeque<Long>()

    /**
     * [wanted]: the factor would apply now; [factor]: its value; [budgetFactor]: the full factor the budget comes from (the value
     * of [factor] itself when not given). Returns true if the budget allows it.
     */
    fun allow(now: Long, wanted: Boolean, factor: Double, budgetFactor: Double = factor): Boolean {
        if (!wanted || !factor.isFinite() || factor <= 1.0) return false
        while (runs.isNotEmpty() && now - runs.first() >= WINDOW_MS) runs.removeFirst()
        // A second call close to the last one (a manual refresh) is the same run: it costs nothing more.
        if (runs.isNotEmpty() && now - runs.last() < SAME_RUN_MS) return true
        if (runs.size + 1 > maxRuns(budgetFactor)) return false
        runs.addLast(now)
        return true
    }

    companion object {

        const val WINDOW_MS = 60 * 60_000L
        const val RUN_MS = 5 * 60_000L
        const val SAME_RUN_MS = 3 * 60_000L

        /** Number of runs per window: 60 / factor minutes, in runs of 5 minutes (Humalog 4, Actrapid 3, Apidra 6). */
        fun maxRuns(factor: Double): Int = (WINDOW_MS / factor / RUN_MS + 1e-9).toInt()
    }
}

/**
 * Basal ceiling (U/h) used only while the dynamic basal factor applies. "0" = off: the ceiling of AAPS stays. It is a
 * Hérin setting, so it is not recalculated by the simple mode of AAPS. It never lowers the ceiling of AAPS, and it never goes above
 * the hard limit of the age category of AAPS (child 2, teenager 5, adult 10, resistant adult 12, pregnant 25 U/h).
 */
object HerinBasalCeiling {

    const val DEFAULT = "0"
    val OPTION_IDS = listOf("0", "6", "7", "8", "9", "10", "11", "12", "13", "14", "15", "16", "18", "20", "25")

    fun value(id: String?): Double = id?.takeIf { it in OPTION_IDS }?.toDoubleOrNull() ?: 0.0
}

/** The glucose under which Hérin delivers nothing: a setting from 80 to 160 mg/dL by 10, 120 by default. */
object HerinMinBg {

    val OPTIONS = (80..160 step 10).toList()
    const val DEFAULT_MGDL = 120

    fun mgdl(id: String?): Double = (id?.toIntOrNull()?.takeIf { it in OPTIONS } ?: DEFAULT_MGDL).toDouble()
}

/**
 * Level of D: the percentile taken in the past values of each mode. 50 is the median, 0 the lowest value,
 * 100 the highest.
 *
 * The setting is a text of hour slots, "0-6:25, 6-12:40, 12-14:30, 14-24:25": from hour (0 to 24) to hour, a level
 * from 0 to 100. A slot applies to the hour of C (now + the duration of the insulin): the hour of the glucose that is
 * looked at, which is the peak of action of the insulin, not the hour of the injection. An hour with no slot, an
 * empty text or a text that cannot be read gives [SLOT_DEFAULT] (25).
 */
object HerinDLevel {

    const val MIN = 0.0
    const val MAX = 100.0
    const val DEFAULT = 50.0

    /** The level of an hour with no slot, and of any text that cannot be read. */
    const val SLOT_DEFAULT = 25.0

    /** What the setting holds by default: the whole day at [SLOT_DEFAULT]. */
    const val DEFAULT_TEXT = "0-24:25"

    /** One slot: from [startHour] (included) to [endHour] (excluded), [level] in percent. */
    data class Slot(val startHour: Int, val endHour: Int, val level: Double)

    private val SLOT = Regex("^(\\d{1,2})\\s*-\\s*(\\d{1,2})\\s*:\\s*(\\d{1,3}(?:\\.\\d+)?)\\s*%?$")

    /** The slots of [text]. Empty text: none. A slot that cannot be read, or two slots that overlap: null (whole text refused). */
    fun parse(text: String?): List<Slot>? {
        if (text.isNullOrBlank()) return emptyList()
        val slots = mutableListOf<Slot>()
        for (part in text.split(',')) {
            val m = SLOT.matchEntire(part.trim()) ?: return null
            val a = m.groupValues[1].toInt()
            val b = m.groupValues[2].toInt()
            val v = m.groupValues[3].toDoubleOrNull() ?: return null
            if (a !in 0..23 || b !in 1..24 || a >= b || !v.isFinite() || v !in MIN..MAX) return null
            slots += Slot(a, b, v)
        }
        val sorted = slots.sortedBy { it.startHour }
        for (i in 1 until sorted.size) if (sorted[i].startHour < sorted[i - 1].endHour) return null
        return slots
    }

    /** The level for the [hour] (0 to 23) of C: its slot, or [SLOT_DEFAULT]. */
    fun levelAtHour(text: String?, hour: Int): Double =
        parse(text)?.firstOrNull { hour >= it.startHour && hour < it.endHour }?.level ?: SLOT_DEFAULT

    /** The level for C = [now] + [horizonMinutes], read in the hour of the zone. */
    fun levelAt(text: String?, now: Long, horizonMinutes: Int, zone: TimeZone = TimeZone.currentSystemDefault()): Double {
        val c = Instant.fromEpochMilliseconds(now).plus(horizonMinutes, DateTimeUnit.MINUTE, zone)
        return levelAtHour(text, c.toLocalDateTime(zone).hour)
    }

    /** Top of the automatic level (50 %). The glucose that gives it is the target + [AUTO_ISF_FACTOR] x ISF; 0 % is the target. */
    const val AUTO_TOP_LEVEL = 50.0
    const val AUTO_ISF_FACTOR = 3.0

    /** Fewest periods (days, or weeks) that must have a value in the hour of C for the automatic level. */
    const val AUTO_MIN_PERIODS = 3

    /**
     * Automatic level of D, from the hourly median of the glucose (the AGP curve). For the hour of C, the values of all the past
     * periods of the mode (30 days, or the same weekday over 8 weeks) are pooled and their median is taken: [targetMgdl] (or
     * less) gives 0 %, [targetMgdl] + [AUTO_ISF_FACTOR] x [isfMgdl] (or more) gives [AUTO_TOP_LEVEL], a straight line between.
     * In the mode BOTH the two medians are averaged. Null when no mode has at least [AUTO_MIN_PERIODS] periods with a value in
     * that hour, or when the target or the ISF is not usable: the manual level is used.
     */
    fun autoLevel(
        now: Long,
        history: List<HerinGlucose>,
        mode: HerinMode,
        zone: TimeZone = TimeZone.currentSystemDefault(),
        horizonMinutes: Int = HerinHorizon.DEFAULT_MINUTES,
        targetMgdl: Double,
        isfMgdl: Double
    ): Double? {
        if (!targetMgdl.isFinite() || targetMgdl <= 0.0 || !isfMgdl.isFinite() || isfMgdl <= 0.0) return null
        val modes = if (mode == HerinMode.BOTH) listOf(HerinMode.ALL_DAYS, HerinMode.SAME_WEEKDAY) else listOf(mode)
        val medians = modes.mapNotNull { hourMedian(now, history, it, zone, horizonMinutes) }
        if (medians.isEmpty()) return null
        val median = medians.sum() / medians.size
        return levelOfMedian(median, targetMgdl, targetMgdl + AUTO_ISF_FACTOR * isfMgdl)
    }

    /** Straight line from 0 % at [lowMgdl] to [AUTO_TOP_LEVEL] at [highMgdl], kept between the two. */
    fun levelOfMedian(median: Double, lowMgdl: Double, highMgdl: Double): Double {
        if (!(highMgdl > lowMgdl)) return if (median >= highMgdl) AUTO_TOP_LEVEL else 0.0
        val level = AUTO_TOP_LEVEL * (median - lowMgdl) / (highMgdl - lowMgdl)
        return level.coerceIn(0.0, AUTO_TOP_LEVEL)
    }

    /** Median of all the values in the clock hour of C, over the periods of one mode. Null with fewer than [AUTO_MIN_PERIODS] periods. */
    internal fun hourMedian(
        now: Long,
        history: List<HerinGlucose>,
        mode: HerinMode,
        zone: TimeZone,
        horizonMinutes: Int
    ): Double? {
        val c = Instant.fromEpochMilliseconds(now).plus(horizonMinutes, DateTimeUnit.MINUTE, zone)
        val local = c.toLocalDateTime(zone)
        val hourStart = Instant.fromEpochMilliseconds(c.toEpochMilliseconds() - local.minute * 60_000L - local.second * 1_000L)
        val unit = if (mode == HerinMode.SAME_WEEKDAY) DateTimeUnit.WEEK else DateTimeUnit.DAY
        val pooled = mutableListOf<Double>()
        var periodsWithValue = 0
        for (i in 1..HerinCalculator.periodCount(mode)) {
            val from = hourStart.minus(i, unit, zone).toEpochMilliseconds()
            val values = history.filter { it.timestamp >= from && it.timestamp < from + 3_600_000L }.map { it.mgdl }
            if (values.isNotEmpty()) {
                periodsWithValue++
                pooled += values
            }
        }
        if (periodsWithValue < AUTO_MIN_PERIODS) return null
        pooled.sort()
        return percentile(pooled, 50.0)
    }

    /** Percentile of [sorted] values (ascending, not empty), linear between neighbours. 50 gives exactly the median. */
    fun percentile(sorted: List<Double>, level: Double): Double {
        if (sorted.size == 1) return sorted[0]
        val pos = level / 100.0 * (sorted.size - 1)
        val low = kotlin.math.floor(pos).toInt().coerceIn(0, sorted.size - 1)
        val high = kotlin.math.ceil(pos).toInt().coerceIn(0, sorted.size - 1)
        return sorted[low] + (sorted[high] - sorted[low]) * (pos - low)
    }
}

/** How often a Hérin cycle runs. One answer in the settings, from a fixed list (never 0 or 1 minute). */
object HerinFrequency {

    /** The hypo prevention search: 5 minutes is fine there, it does not send anything to the pump. */
    val OPTIONS = listOf(5, 10, 15, 20, 30, 60)

    /** The dose cycle is fixed, no setting: 9 minutes, so it does not fall on the 5-minute turn of the base algorithm. */
    const val DOSE_CYCLE_MS = 9 * 60_000L
    const val DEFAULT_MIN = 20

    /** The dynamic temp target search is fixed, no setting: 6 minutes, so it never runs at the same time as the dose cycle (9 min). */
    const val HYPO_CYCLE_MS = 6 * 60_000L

    fun minutes(id: String?, default: Int = DEFAULT_MIN): Int = id?.toIntOrNull()?.takeIf { it in OPTIONS } ?: default
}

/**
 * Pure Hérin formula. No limit of the base algorithm (IOB max, SMB max) is read here: Hérin has its own
 * safety rules, all of which are in [compute]:
 *  - glucose and trend older than 10 minutes, or missing: no delivery, nothing is estimated
 *  - current glucose below the minimum of the settings ([MIN_BG_MGDL], 120 mg/dL, unless changed): no delivery
 *  - trend: no share added or taken off; two or three arrows down give H = 0, a missing trend gives no delivery
 *  - Hérin's own IOB (the boluses it delivered, never counted below 0) is taken off G: Hérin only delivers what
 *    is still missing, so it can never pile up on its own insulin. The IOB of the base algorithm is not read
 *
 * A = base AAPS algorithm (not touched). B = now. C = B + N h (N = 2, 3 or 4 in the settings, 3 by default).
 * D = median of the glucose values closest to C (±10 min), one per period, in the mode chosen in the settings:
 * the last 30 days, or the same weekday over the last 8 weeks. Too few values: D is 0, nothing is delivered.
 * E = max(0, D - target). F = 1 / ISF. G = F * E. H = max(0, G - IOB-H).
 * D is the percentile chosen in the settings (50 = median, 0 = lowest value, 100 = highest).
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
        horizonMinutes: Int = HerinHorizon.DEFAULT_MINUTES,
        level: Double = HerinDLevel.DEFAULT
    ): Double {
        if (mode == HerinMode.BOTH) {
            // Each mode apart, then the average. A mode with too few values gives 0 and is left out; both empty: 0.
            val parts = listOf(HerinMode.ALL_DAYS, HerinMode.SAME_WEEKDAY)
                .map { computeD(now, history, it, zone, horizonMinutes, level) }
                .filter { it > 0.0 }
            return if (parts.isEmpty()) 0.0 else parts.sum() / parts.size
        }
        val values = periodValues(now, history, mode, zone, horizonMinutes).toMutableList()
        val minValues = if (mode == HerinMode.ALL_DAYS) MIN_VALUES_ALL_DAYS else MIN_VALUES_WEEKDAY
        if (values.size < minValues) return 0.0
        values.sort()
        return HerinDLevel.percentile(values, level)
    }

    /**
     * No share of G is added or taken off any more, whatever the arrow. Only two or three arrows down
     * stop Hérin (k = -1, so H = 0). A missing trend (NONE) is refused earlier, in [compute].
     */
    fun trendCoefficient(trend: TrendArrow): Double = when (trend) {
        TrendArrow.DOUBLE_DOWN, TrendArrow.TRIPLE_DOWN -> -1.0
        else                                           -> 0.0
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
        dLevel: Double = HerinDLevel.DEFAULT
    ): HerinResult {
        if (glucose == null || trend == null || trend == TrendArrow.NONE) return HerinResult(0.0, "Données absentes", dataIssue = true)
        if (now - glucose.timestamp >= FRESH_MS) return HerinResult(0.0, "Données périmées (10 min ou plus)", dataIssue = true)
        if (isfMgdl <= 0.0 || !isfMgdl.isFinite()) return HerinResult(0.0, "Sensibilité invalide")
        if (!iobUnits.isFinite()) return HerinResult(0.0, "IA invalide", dataIssue = true)
        if (glucose.mgdl < minBgMgdl) return HerinResult(0.0, "Glycémie < ${minBgMgdl.toInt()} : H = 0")

        val d = computeD(now, history, mode, zone, horizonMinutes, dLevel)
        val e = max(0.0, d - targetMgdl)
        val f = 1.0 / isfMgdl
        val g = f * e
        val k = trendCoefficient(trend)
        val iob = max(0.0, iobUnits)
        // H = G - IA-H, never below 0. Two fast arrows down: k = -1, so H = 0.
        val h = max(0.0, g + k * g - iob)
        val why = if (g > 0.0 && h == 0.0) " (l'IA de Hérin couvre déjà G, ou tendance fortement descendante)" else ""
        return HerinResult(h, "D=$d E=$e ISF=${isfMgdl} niveau D=${dLevel}% G=$g IA-H=$iob coef=${trendLabel(k)} H=$h tendance=${trend.text}$why", d, e, g, iob)
    }

    /**
     * Rounds to the nearest pump step: 0.04 U gives 0.05 U, 0.02 U gives 0. The extra (at most half a step) is
     * counted in Hérin's own IOB and taken off the next dose.
     */
    fun roundNearest(units: Double, step: Double): Double =
        if (step <= 0.0) 0.0 else floor(units / step + 0.5 + 1e-9) * step
}

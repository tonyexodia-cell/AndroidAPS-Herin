package app.aaps.plugins.aps.herin

import kotlinx.datetime.TimeZone
import kotlin.math.min

/** Z = the lowest hypo found, Y = the sum of (weight x (threshold - each hypo)), X = target + Y (at most the cap setting), [count] = hypos found. */
data class HerinHypoResult(val z: Double, val y: Double, val x: Double, val count: Int)

/**
 * The temporary target period Hérin is responsible for: until [end] (epoch ms), at [x] mg/dL.
 * [ownTimestamp] is the start time of the temporary target Hérin itself created (0 = none yet): it is how Hérin
 * tells its own target from one the user made.
 */
data class HerinHypoWindow(val end: Long, val x: Double, val ownTimestamp: Long)

/**
 * Hypo prevention. Looks at the same hour (C = now + N h, 3 by default, the same setting as D) in the past, in the mode chosen in the Hérin settings
 * (same weekday over 8 weeks, or every day over 30 days), one value per period like D. The values under
 * the threshold (setting: 80, 85, 90, 95 or 100, 80 by default) are the hypos. With at least one: Y = the sum of (threshold - each hypo),
 * X = profile target + Y, never above the cap setting (110 to 160, 160 by default). Hérin then holds a temporary target at X for
 * the horizon setting (2 h, 2 h 45, 3 h or 4 h). Nothing here delivers insulin.
 */
object HerinHypo {

    /** The glucose under which a past value counts as a hypo: a setting with these choices, 80 by default. */
    val THRESHOLD_OPTIONS = listOf(80, 85, 90, 95, 100)
    const val THRESHOLD_MGDL = 80.0

    fun threshold(id: String?): Double = (id?.toIntOrNull()?.takeIf { it in THRESHOLD_OPTIONS } ?: THRESHOLD_MGDL.toInt()).toDouble()

    /** The cap of X (mg/dL): a setting with these choices, 160 by default. */
    val MAX_TARGET_OPTIONS = listOf(110, 120, 130, 140, 150, 160)
    const val DEFAULT_MAX_TARGET = 160

    fun maxTarget(id: String?): Double = (id?.toIntOrNull()?.takeIf { it in MAX_TARGET_OPTIONS } ?: DEFAULT_MAX_TARGET).toDouble()

    /** A new X that differs less than this from the running one does not replace the running target. */
    const val SAME_TARGET_TOLERANCE = 1.0

    /** Too short to be worth a record. */
    const val MIN_TARGET_MS = 60_000L

    /** Null when there is nothing to do: no hypo, or X would not be above the target. */
    fun compute(
        now: Long,
        history: List<HerinGlucose>,
        profileTargetMgdl: Double,
        mode: HerinMode,
        maxTargetMgdl: Double = DEFAULT_MAX_TARGET.toDouble(),
        zone: TimeZone = TimeZone.currentSystemDefault(),
        horizonMinutes: Int = HerinHorizon.DEFAULT_MINUTES,
        thresholdMgdl: Double = THRESHOLD_MGDL
    ): HerinHypoResult? {
        // Each mode apart. Both modes: the average of the Y of the modes that found a hypo (a mode with none is left out).
        val modes = if (mode == HerinMode.BOTH) listOf(HerinMode.ALL_DAYS, HerinMode.SAME_WEEKDAY) else listOf(mode)
        val parts = modes.mapNotNull { hypoPart(now, history, it, zone, horizonMinutes, thresholdMgdl) }
        if (parts.isEmpty()) return null
        val z = parts.minOf { it.z }
        val y = parts.sumOf { it.y } / parts.size
        val count = parts.sumOf { it.count }
        val x = min(maxTargetMgdl, profileTargetMgdl + y)
        // A target of the user above the cap: Hérin never lowers a target.
        if (x <= profileTargetMgdl) return null
        return HerinHypoResult(z, y, x, count)
    }

    private class Part(val z: Double, val y: Double, val count: Int)

    private fun hypoPart(
        now: Long,
        history: List<HerinGlucose>,
        mode: HerinMode,
        zone: TimeZone,
        horizonMinutes: Int,
        thresholdMgdl: Double
    ): Part? {
        val hypos = HerinCalculator.periodSamples(now, history, mode, zone, horizonMinutes).filter { it.second < thresholdMgdl }
        if (hypos.isEmpty()) return null
        // Each hypo counts for its age: the most recent period weighs 1, the oldest 1 / number of periods
        // (30 days: yesterday 30/30 ... 30 days ago 1/30; 8 weeks: last week 8/8 ... 8 weeks ago 1/8).
        // Y = sum of weight x (threshold - hypo).
        val periods = HerinCalculator.periodCount(mode)
        val y = hypos.sumOf { (rank, value) -> (periods + 1 - rank).toDouble() / periods * (thresholdMgdl - value) }
        return Part(hypos.minOf { it.second }, y, hypos.size)
    }

    /** "end,x,ownTimestamp". Null when empty or unreadable. */
    fun parse(text: String): HerinHypoWindow? {
        val bits = text.split(',')
        if (bits.size != 3) return null
        val end = bits[0].trim().toLongOrNull() ?: return null
        val x = bits[1].trim().toDoubleOrNull() ?: return null
        val own = bits[2].trim().toLongOrNull() ?: return null
        return if (x.isFinite()) HerinHypoWindow(end, x, own) else null
    }

    fun format(window: HerinHypoWindow?): String = window?.let { "${it.end},${it.x},${it.ownTimestamp}" } ?: ""
}

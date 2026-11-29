package app.aaps.plugins.aps.herin

import kotlinx.datetime.TimeZone
import kotlin.math.min

/** Z = the lowest hypo found, Y = 80 - Z, X = target + Y (at most [HerinHypo.MAX_TARGET_MGDL]), [count] = hypos found. */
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
 * [THRESHOLD_MGDL] are the hypos. With at least the minimum number of them (1, 2 or 3 in the settings, 2 by default): Z = the lowest, Y = 80 - Z,
 * X = profile target + Y, never above [MAX_TARGET_MGDL]. Hérin then holds a temporary target at X for
 * the horizon setting (2, 3 or 4 h). Nothing here delivers insulin.
 */
object HerinHypo {

    const val THRESHOLD_MGDL = 80.0

    /** How many hypos are needed to act: a setting with these three choices, 2 by default. */
    val MIN_VALUES_OPTIONS = listOf(1, 2, 3)
    const val DEFAULT_MIN_VALUES = 2

    fun minValues(id: String?): Int = id?.toIntOrNull()?.takeIf { it in MIN_VALUES_OPTIONS } ?: DEFAULT_MIN_VALUES

    const val MAX_TARGET_MGDL = 180.0

    /** A new X that differs less than this from the running one does not replace the running target. */
    const val SAME_TARGET_TOLERANCE = 1.0

    /** Too short to be worth a record. */
    const val MIN_TARGET_MS = 60_000L

    /** Null when there is nothing to do: fewer than [minValues] hypos, or X would not be above the target. */
    fun compute(
        now: Long,
        history: List<HerinGlucose>,
        profileTargetMgdl: Double,
        mode: HerinMode,
        minValues: Int = DEFAULT_MIN_VALUES,
        zone: TimeZone = TimeZone.currentSystemDefault(),
        horizonHours: Int = HerinHorizon.DEFAULT_HOURS
    ): HerinHypoResult? {
        val hypos = HerinCalculator.periodValues(now, history, mode, zone, horizonHours).filter { it < THRESHOLD_MGDL }
        if (hypos.size < minValues) return null
        val z = hypos.min()
        val y = THRESHOLD_MGDL - z
        val x = min(MAX_TARGET_MGDL, profileTargetMgdl + y)
        // A target of the user above the cap: Hérin never lowers a target.
        if (x <= profileTargetMgdl) return null
        return HerinHypoResult(z, y, x, hypos.size)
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

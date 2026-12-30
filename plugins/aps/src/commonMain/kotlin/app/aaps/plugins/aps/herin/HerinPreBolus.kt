package app.aaps.plugins.aps.herin

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.round

/**
 * Pre-bolus before the peaks of the day (experimental), without any data access.
 *
 * For each of the x peaks of the usual day ([HerinPeaks]), from "peak time minus X" (X = the duration of the insulin, "Quel est votre
 * insuline (C)") until the peak, Hérin gives one quarter of the share of a meal (C2 / 4), whatever the IA-H. The dose is reduced
 * when the prediction of the insulin alone (IOB) at the peak time is under the target: what is missing, divided by the ISF.
 * Without a recent prediction nothing is given (the prediction is the only guard). Never delivered by itself: an alert asks the
 * user (Injecter / Redemander dans 20 minutes). Delivered as a Hérin bolus marked as a pre-bolus: hidden from the base algorithm, left out of the IA-H, but part of the total IOB.
 */
object HerinPreBolus {

    const val SHARE_DIVISOR = 4.0
    /** "Redemander dans ...": no alert for this long. */
    const val SNOOZE_MIN = 20
    /** An alert not renewed disappears by itself after this long (it is renewed at each cycle). */
    const val ALERT_VALID_MIN = 12
    /** The prediction used must have been calculated less than this long ago. */
    const val PREDICTION_FRESH_MS = 10 * 60_000L
    /** The prediction point used is the one nearest to the peak time, if it is within this distance of it. */
    const val PREDICTION_TOLERANCE_MS = 15 * 60_000L

    /** What was delivered for one peak: its [peak] time, the [budget] (units) worked out at the first delivery, and what was [sent] so far. */
    data class State(val peak: Long, val budget: Double, val sent: Double)

    fun parse(text: String?): State? {
        val p = text?.split(';')?.map { it.trim() } ?: return null
        if (p.size != 3) return null
        val peak = p[0].toLongOrNull() ?: return null
        val budget = p[1].toDoubleOrNull() ?: return null
        val sent = p[2].toDoubleOrNull() ?: return null
        return State(peak, budget, sent)
    }

    fun format(state: State?): String = state?.let { "${it.peak};${it.budget};${it.sent}" } ?: ""

    /**
     * The absolute times of the peaks of today and of the next day (a window may start before the day ends).
     * [peakSlots] are slots of [HerinPeaks.SLOT_MIN] minutes counted from the day start.
     */
    fun peakTimes(todayStart: Long, nextDayStart: Long, peakSlots: List<Int>): List<Long> =
        peakSlots.flatMap { s ->
            val offset = s * HerinPeaks.SLOT_MIN * 60_000L
            listOf(todayStart + offset, nextDayStart + offset)
        }.sorted()

    /** The peak whose window ("peak minus [leadMs]" to the peak) holds [now]; the nearest one when two windows overlap. Null when none. */
    fun activePeak(now: Long, peakTimes: List<Long>, leadMs: Long): Long? =
        peakTimes.filter { now >= it - leadMs && now <= it }.minOrNull()

    /** The prediction at [time]: the point nearest to it within the tolerance. [points] are (time, mg/dL) of one prediction curve. */
    fun predictionAt(points: List<Pair<Long, Double>>, time: Long): Double? =
        points.filter { it.second.isFinite() }
            .minByOrNull { abs(it.first - time) }
            ?.takeIf { abs(it.first - time) <= PREDICTION_TOLERANCE_MS }
            ?.second

    /** The time before which no alert comes back after "Redemander". */
    fun snoozeUntil(now: Long): Long = now + SNOOZE_MIN * 60_000L

    /** False while the alert is put off. */
    fun alertAllowed(now: Long, snoozeUntil: Long): Boolean = now >= snoozeUntil

    private fun r2(x: Double): Double = round(x * 100.0) / 100.0

    class Result(val dose: Double, val budget: Double, val reason: String)

    /**
     * The dose to deliver now for the peak.
     * - budget: C2/4 (the one noted at the first delivery for this peak when there is one);
     * - shortfall: what the prediction misses to reach the target, in units (divided by the ISF);
     * - no prediction: no dose;
     * - allowed total for this peak = budget - shortfall; dose = allowed total - what was already sent for this peak.
     * The prediction does not see the pre-bolus (hidden from the base algorithm), so what was sent is taken off here:
     * a top-up only comes when the prediction rises.
     */
    fun dose(
        share: Double,
        state: State?,
        predictionAtPeak: Double?,
        targetMgdl: Double,
        isfMgdl: Double
    ): Result {
        val budget = state?.budget ?: max(0.0, share / SHARE_DIVISOR)
        if (predictionAtPeak == null || isfMgdl <= 0.0) {
            return Result(0.0, budget, "pré-bolus: pas de prédiction récente, attente (budget ${r2(budget)} U)")
        }
        val shortfall = max(0.0, targetMgdl - predictionAtPeak) / isfMgdl
        val allowed = max(0.0, budget - shortfall)
        val sent = state?.sent ?: 0.0
        val dose = max(0.0, allowed - sent)
        val reason = "pré-bolus: budget ${r2(budget)} U (C2/4), manque prédiction ${r2(shortfall)} U, déjà envoyé ${r2(sent)} U -> ${r2(dose)} U"
        return Result(dose, budget, reason)
    }
}

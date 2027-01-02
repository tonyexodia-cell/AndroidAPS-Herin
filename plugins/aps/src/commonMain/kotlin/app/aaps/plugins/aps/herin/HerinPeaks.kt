package app.aaps.plugins.aps.herin

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.toLocalDateTime
import kotlin.math.abs
import kotlin.time.Instant

/**
 * The peaks of the day for the dynamic basal (experimental), without any data access.
 *
 * The day runs from the day start hour to the next day start (24 h, in slots of 15 minutes). For each slot, the median of the
 * glucose of the past days (the same days as D: the last 30 days, the same weekday of the last 8 weeks, or both averaged) gives
 * a curve of the usual day. The curve is smoothed over one hour, then the x highest peaks are taken (x = meals per day), at least
 * 2 h 30 apart. The dynamic basal may start only within one hour before or after one of these peaks.
 */
object HerinPeaks {

    const val SLOT_MIN = 15
    const val SLOTS = 24 * 60 / SLOT_MIN
    /** The smoothing averages the slot with 2 slots on each side: one hour. */
    const val SMOOTH_SLOTS = 2
    /** Two peaks are at least 2 h 30 apart: three peaks fit in a period of 5 h, and two peaks are never glued together. */
    const val MIN_GAP_SLOTS = 150 / SLOT_MIN
    /** The dynamic basal may act from one hour before a peak to three hours after it. */
    const val WINDOW_BEFORE_MIN = 60
    const val WINDOW_AFTER_MIN = 180
    /** Fewest readings in a slot for its median, and fewest valid slots in the smoothing window. */
    const val MIN_PER_SLOT = 3
    const val MIN_SMOOTH_VALUES = 3

    /** The date of the day a moment belongs to (the day starts at [startHour]) and its minutes since the day start. */
    fun dayPosition(timestamp: Long, startHour: Int, zone: TimeZone): Pair<LocalDate, Int> {
        val local = Instant.fromEpochMilliseconds(timestamp).toLocalDateTime(zone)
        val minuteOfDay = local.hour * 60 + local.minute
        val startMinute = startHour * 60
        return if (minuteOfDay >= startMinute) local.date to (minuteOfDay - startMinute)
        else local.date.minus(1, DateTimeUnit.DAY) to (minuteOfDay - startMinute + 24 * 60)
    }

    private fun median(values: MutableList<Double>): Double {
        values.sort()
        val n = values.size
        return if (n % 2 == 1) values[n / 2] else (values[n / 2 - 1] + values[n / 2]) / 2.0
    }

    /** Median of the glucose by slot of the day over the past whole days before [todayStart]; NaN where there are too few readings. */
    private fun rawCurve(
        history: List<HerinGlucose>,
        todayStart: Long,
        startHour: Int,
        mode: HerinMode,
        zone: TimeZone
    ): DoubleArray {
        val days = if (mode == HerinMode.SAME_WEEKDAY) HerinCalculator.WEEKS * 7L else HerinCalculator.DAYS.toLong()
        val from = todayStart - days * 24 * 3_600_000L
        val todayDow = dayPosition(todayStart, startHour, zone).first.dayOfWeek
        val bySlot = Array(SLOTS) { mutableListOf<Double>() }
        for (g in history) {
            if (g.timestamp < from || g.timestamp >= todayStart || !g.mgdl.isFinite()) continue
            val (date, minute) = dayPosition(g.timestamp, startHour, zone)
            if (mode == HerinMode.SAME_WEEKDAY && date.dayOfWeek != todayDow) continue
            bySlot[(minute / SLOT_MIN).coerceIn(0, SLOTS - 1)].add(g.mgdl)
        }
        return DoubleArray(SLOTS) { i -> if (bySlot[i].size >= MIN_PER_SLOT) median(bySlot[i]) else Double.NaN }
    }

    /** The curve of the usual day (one value per slot, NaN when unknown). Both modes: the average of the two where both have a value. */
    fun curve(
        history: List<HerinGlucose>,
        todayStart: Long,
        startHour: Int,
        mode: HerinMode,
        zone: TimeZone
    ): DoubleArray {
        if (mode == HerinMode.BOTH) {
            val a = rawCurve(history, todayStart, startHour, HerinMode.ALL_DAYS, zone)
            val b = rawCurve(history, todayStart, startHour, HerinMode.SAME_WEEKDAY, zone)
            return DoubleArray(SLOTS) { i ->
                when {
                    a[i].isNaN() -> b[i]
                    b[i].isNaN() -> a[i]
                    else         -> (a[i] + b[i]) / 2.0
                }
            }
        }
        return rawCurve(history, todayStart, startHour, mode, zone)
    }

    /** Moving average over one hour (the slot and 2 slots on each side); NaN when the window holds too few values. No wrap at the day limits. */
    fun smooth(curve: DoubleArray): DoubleArray = DoubleArray(curve.size) { i ->
        var sum = 0.0
        var n = 0
        for (j in (i - SMOOTH_SLOTS)..(i + SMOOTH_SLOTS)) {
            if (j !in curve.indices || curve[j].isNaN()) continue
            sum += curve[j]
            n++
        }
        if (n >= MIN_SMOOTH_VALUES && !curve[i].isNaN()) sum / n else Double.NaN
    }

    /**
     * The slots of the [count] highest peaks of the smoothed curve, at least 2 h 30 apart. The peaks are the local maxima first;
     * if there are fewer than [count], the highest remaining slots (2 h 30 away from the ones taken) complete them, even when they are
     * hardly higher than the rest. Fewer than [count] only when the curve is too short. Empty when the curve has no value.
     */
    fun peaks(smoothed: DoubleArray, count: Int): List<Int> {
        val valid = smoothed.indices.filter { !smoothed[it].isNaN() }
        if (valid.isEmpty() || count <= 0) return emptyList()
        val chosen = mutableListOf<Int>()
        fun farEnough(i: Int) = chosen.all { abs(it - i) >= MIN_GAP_SLOTS }
        fun isLocalMax(i: Int): Boolean {
            val left = smoothed.getOrNull(i - 1)?.takeIf { !it.isNaN() }
            val right = smoothed.getOrNull(i + 1)?.takeIf { !it.isNaN() }
            if (left == null && right == null) return false
            return (left == null || smoothed[i] >= left) && (right == null || smoothed[i] >= right)
        }
        // Local maxima, from the highest. A peak on the edge of the day is a local maximum only if it is higher than its one neighbour.
        for (i in valid.filter { isLocalMax(it) }.sortedByDescending { smoothed[it] }) {
            if (chosen.size >= count) break
            if (farEnough(i)) chosen.add(i)
        }
        // Complete with the highest remaining slots.
        for (i in valid.sortedByDescending { smoothed[it] }) {
            if (chosen.size >= count) break
            if (i !in chosen && farEnough(i)) chosen.add(i)
        }
        return chosen.sorted()
    }

    /** The peaks of the usual day (slots) for these data. */
    fun dayPeaks(
        history: List<HerinGlucose>,
        todayStart: Long,
        startHour: Int,
        mode: HerinMode,
        count: Int,
        zone: TimeZone
    ): List<Int> = peaks(smooth(curve(history, todayStart, startHour, mode, zone)), count)

    /** True when [now] is from one hour before to three hours after one of the [peakSlots]. */
    fun isNearPeak(now: Long, peakSlots: List<Int>, startHour: Int, zone: TimeZone): Boolean {
        if (peakSlots.isEmpty()) return false
        val minute = dayPosition(now, startHour, zone).second
        val day = 24 * 60
        return peakSlots.any {
            // Minutes since the peak, on a circle: a peak at the end of the day also reaches into the start of the next one.
            var delta = (minute - it * SLOT_MIN) % day
            if (delta > day / 2) delta -= day
            if (delta <= -day / 2) delta += day
            delta in -WINDOW_BEFORE_MIN..WINDOW_AFTER_MIN
        }
    }

    /** "hh:mm" of a slot, counted from the day start hour. */
    fun label(slot: Int, startHour: Int): String {
        val minutes = (startHour * 60 + slot * SLOT_MIN) % (24 * 60)
        return "${(minutes / 60).toString().padStart(2, '0')}:${(minutes % 60).toString().padStart(2, '0')}"
    }
}

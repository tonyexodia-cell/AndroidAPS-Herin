package app.aaps.plugins.aps.herin

import kotlin.math.abs

/**
 * One bolus Hérin sent to the pump: the time it was sent and the units asked for. [pre] marks a pre-bolus before a peak:
 * hidden from the base algorithm like the others, but not part of Hérin's own IOB.
 */
data class HerinEntry(val time: Long, val units: Double, val pre: Boolean = false)

/** A bolus of the history that could be one of Hérin's (SMB type, valid). */
data class HerinCandidate(val id: Long, val timestamp: Long, val amount: Double)

/**
 * Hérin's record of its own boluses. The pump driver does not keep a note on the bolus it stores, so Hérin writes
 * down what it sends (time and units) and finds the matching bolus in the history afterwards: same units (within
 * [TOLERANCE_U]), recorded between [BEFORE_MS] before and [AFTER_MS] after the time Hérin sent it, each bolus used
 * at most once, the closest in time first. A bolus that does not match (for example a partial delivery) is simply not
 * recognised, so the base algorithm sees it: the safe side.
 */
object HerinLedger {

    const val KEEP_MS = 8L * 60 * 60 * 1000
    const val BEFORE_MS = 1L * 60 * 1000
    const val AFTER_MS = 3L * 60 * 1000
    const val TOLERANCE_U = 0.06

    /** "time,units;time,units,p" (p = pre-bolus). Anything unreadable is dropped. */
    fun parse(text: String): List<HerinEntry> =
        text.split(';').mapNotNull { part ->
            val bits = part.split(',')
            if (bits.size != 2 && bits.size != 3) return@mapNotNull null
            val pre = bits.size == 3
            if (pre && bits[2].trim() != "p") return@mapNotNull null
            val time = bits[0].trim().toLongOrNull() ?: return@mapNotNull null
            val units = bits[1].trim().toDoubleOrNull() ?: return@mapNotNull null
            if (units <= 0.0 || !units.isFinite()) null else HerinEntry(time, units, pre)
        }

    fun format(entries: List<HerinEntry>): String = entries.joinToString(";") { "${it.time},${it.units}" + (if (it.pre) ",p" else "") }

    fun prune(entries: List<HerinEntry>, now: Long): List<HerinEntry> = entries.filter { now - it.time <= KEEP_MS }

    /** Ids of the candidates that belong to [entries]. */
    fun matchIds(entries: List<HerinEntry>, candidates: List<HerinCandidate>): Set<Long> = matchEntries(entries, candidates).keys

    /** The same, with the entry each matched candidate belongs to. */
    fun matchEntries(entries: List<HerinEntry>, candidates: List<HerinCandidate>): Map<Long, HerinEntry> {
        val used = linkedMapOf<Long, HerinEntry>()
        for (entry in entries.sortedBy { it.time }) {
            val best = candidates
                .filter { it.id !in used.keys }
                .filter { it.timestamp - entry.time in -BEFORE_MS..AFTER_MS }
                .filter { abs(it.amount - entry.units) <= TOLERANCE_U }
                .minByOrNull { abs(it.timestamp - entry.time) } ?: continue
            used[best.id] = entry
        }
        return used
    }
}

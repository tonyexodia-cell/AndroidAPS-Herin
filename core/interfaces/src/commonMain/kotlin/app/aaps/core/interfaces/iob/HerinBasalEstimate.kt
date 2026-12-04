package app.aaps.core.interfaces.iob

import app.aaps.core.data.model.BS

/**
 * Display only. Hérin delivers one small bolus per cycle, never a temporary basal. To show it on the basal curve and on
 * the temporary basal chip, each of its boluses is turned into an estimated rate held for [BLOCK_MS]: units x [FACTOR]
 * U/h (0.20 U gives 1.20 U/h for 10 minutes). The block stops early when the next Hérin bolus comes, so two blocks never
 * add up. Nothing here is delivered, stored or read by any calculation.
 */
object HerinBasalEstimate {

    const val BLOCK_MS = 10L * 60 * 1000

    /** 60 minutes / 10 minutes. */
    const val FACTOR = 6.0

    /** One bolus [units] given at [start], shown as a rate until [end]. */
    data class Block(val start: Long, val end: Long, val units: Double) {

        val rate: Double get() = units * FACTOR
    }

    /** [doses] are (time, units), in any order. Zero or negative units are ignored. */
    fun blocksOf(doses: List<Pair<Long, Double>>): List<Block> {
        val sorted = doses.filter { it.second > 0.0 && it.second.isFinite() }.sortedBy { it.first }
        return sorted.mapIndexed { i, (time, units) ->
            val next = sorted.getOrNull(i + 1)?.first ?: Long.MAX_VALUE
            Block(time, minOf(time + BLOCK_MS, next), units)
        }
    }

    /** [boluses] must already be Hérin's own (see [HerinBolusLedger.herinBoluses]). */
    fun blocks(boluses: List<BS>): List<Block> = blocksOf(boluses.filter { it.isValid }.map { it.timestamp to it.amount })

    /** The block that covers [time], or null. */
    fun blockAt(blocks: List<Block>, time: Long): Block? = blocks.firstOrNull { time >= it.start && time < it.end }

    /** The estimated rate at [time], 0.0 outside every block. */
    fun rateAt(blocks: List<Block>, time: Long): Double = blockAt(blocks, time)?.rate ?: 0.0
}

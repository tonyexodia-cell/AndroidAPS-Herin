package app.aaps.core.interfaces.iob

import app.aaps.core.data.model.BS

/**
 * Implemented by the Hérin plugin. It knows which boluses it delivered itself.
 *
 * The IOB that the base algorithm reads leaves those boluses out, so the base algorithm does not see (and does not
 * react to) Hérin's insulin. Everything else on screen, in the bolus calculator and in the graphs keeps the real
 * total IOB. Hérin keeps its own IOB, calculated from these boluses with the same insulin curve.
 */
interface HerinBolusLedger {

    /** The boluses of [boluses] that Hérin delivered. Empty when Hérin has nothing recorded. */
    fun herinBoluses(boluses: List<BS>): List<BS>

    /** Hérin's own IOB (only its boluses) now, in units. Display only. */
    suspend fun herinIob(): Double
}

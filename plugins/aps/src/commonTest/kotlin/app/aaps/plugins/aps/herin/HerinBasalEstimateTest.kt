package app.aaps.plugins.aps.herin

import app.aaps.core.interfaces.iob.HerinBasalEstimate
import kotlin.test.Test
import kotlin.test.assertEquals

class HerinBasalEstimateTest {

    private val min = 60_000L
    private val t0 = 1_800_000_000_000L

    @Test fun `a dose is a rate of units x 6 for ten minutes`() {
        val blocks = HerinBasalEstimate.blocksOf(listOf(t0 to 0.20))
        assertEquals(1.2, HerinBasalEstimate.rateAt(blocks, t0), 1e-9)
        assertEquals(1.2, HerinBasalEstimate.rateAt(blocks, t0 + 9 * min), 1e-9)
        assertEquals(0.0, HerinBasalEstimate.rateAt(blocks, t0 + 10 * min), 1e-9)
        assertEquals(0.0, HerinBasalEstimate.rateAt(blocks, t0 - 1), 1e-9)
    }

    @Test fun `a block stops when the next dose comes, so rates never add up`() {
        val blocks = HerinBasalEstimate.blocksOf(listOf(t0 + 9 * min to 0.10, t0 to 0.20))
        assertEquals(1.2, HerinBasalEstimate.rateAt(blocks, t0 + 8 * min), 1e-9)
        assertEquals(0.6, HerinBasalEstimate.rateAt(blocks, t0 + 9 * min), 1e-9)
        assertEquals(0.6, HerinBasalEstimate.rateAt(blocks, t0 + 18 * min), 1e-9)
        assertEquals(0.0, HerinBasalEstimate.rateAt(blocks, t0 + 19 * min), 1e-9)
    }

    @Test fun `zero doses and no doses give nothing`() {
        assertEquals(0.0, HerinBasalEstimate.rateAt(HerinBasalEstimate.blocksOf(listOf(t0 to 0.0)), t0), 1e-9)
        assertEquals(0.0, HerinBasalEstimate.rateAt(HerinBasalEstimate.blocksOf(emptyList()), t0), 1e-9)
    }

    @Test fun `blockAt gives the block that covers the time, or nothing`() {
        val blocks = HerinBasalEstimate.blocksOf(listOf(t0 to 0.20))
        assertEquals(t0, HerinBasalEstimate.blockAt(blocks, t0 + 5 * min)?.start)
        assertEquals(null, HerinBasalEstimate.blockAt(blocks, t0 + 10 * min))
    }
}

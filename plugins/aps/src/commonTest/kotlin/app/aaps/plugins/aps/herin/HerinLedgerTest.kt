package app.aaps.plugins.aps.herin

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HerinLedgerTest {

    private val min = 60_000L
    private val t0 = 1_800_000_000_000L

    @Test fun `format and parse round trip`() {
        val entries = listOf(HerinEntry(t0, 0.65), HerinEntry(t0 + 20 * min, 1.5))
        assertEquals(entries, HerinLedger.parse(HerinLedger.format(entries)))
    }

    @Test fun `unreadable text is dropped, empty text gives nothing`() {
        assertTrue(HerinLedger.parse("").isEmpty())
        assertEquals(listOf(HerinEntry(t0, 0.5)), HerinLedger.parse("abc;$t0,0.5;12,x;,;$t0,-1;$t0,0"))
    }

    @Test fun `old entries are pruned`() {
        val old = HerinEntry(t0 - 9 * 60 * min, 1.0)
        val recent = HerinEntry(t0 - 2 * 60 * min, 1.0)
        assertEquals(listOf(recent), HerinLedger.prune(listOf(old, recent), t0))
    }

    @Test fun `a bolus with the same units just after is Hérin's`() {
        val ids = HerinLedger.matchIds(listOf(HerinEntry(t0, 0.65)), listOf(HerinCandidate(7, t0 + 30_000, 0.65)))
        assertEquals(setOf(7L), ids)
    }

    @Test fun `different units, or too far in time, is not Hérin's`() {
        val entry = listOf(HerinEntry(t0, 0.65))
        assertTrue(HerinLedger.matchIds(entry, listOf(HerinCandidate(1, t0 + 30_000, 0.9))).isEmpty())
        assertTrue(HerinLedger.matchIds(entry, listOf(HerinCandidate(2, t0 + 16 * min, 0.65))).isEmpty())
        assertTrue(HerinLedger.matchIds(entry, listOf(HerinCandidate(3, t0 - 3 * min, 0.65))).isEmpty())
    }

    @Test fun `the window is one minute before and three minutes after`() {
        val entry = listOf(HerinEntry(t0, 0.65))
        assertEquals(setOf(1L), HerinLedger.matchIds(entry, listOf(HerinCandidate(1, t0 + 3 * min, 0.65))))
        assertEquals(setOf(2L), HerinLedger.matchIds(entry, listOf(HerinCandidate(2, t0 - min, 0.65))))
        assertTrue(HerinLedger.matchIds(entry, listOf(HerinCandidate(3, t0 + 3 * min + 1, 0.65))).isEmpty())
        assertTrue(HerinLedger.matchIds(entry, listOf(HerinCandidate(4, t0 - min - 1, 0.65))).isEmpty())
    }

    @Test fun `one entry takes one bolus only, the closest`() {
        val ids = HerinLedger.matchIds(
            listOf(HerinEntry(t0, 1.0)),
            listOf(HerinCandidate(1, t0 + 5 * min, 1.0), HerinCandidate(2, t0 + 1 * min, 1.0))
        )
        assertEquals(setOf(2L), ids)
    }

    @Test fun `two entries of the same size match two boluses`() {
        val ids = HerinLedger.matchIds(
            listOf(HerinEntry(t0, 1.0), HerinEntry(t0 + 20 * min, 1.0)),
            listOf(HerinCandidate(1, t0 + min, 1.0), HerinCandidate(2, t0 + 21 * min, 1.0))
        )
        assertEquals(setOf(1L, 2L), ids)
    }

    @Test fun `a manual bolus of another size next to Hérin's is left alone`() {
        val ids = HerinLedger.matchIds(
            listOf(HerinEntry(t0, 0.65)),
            listOf(HerinCandidate(1, t0 + min, 3.0), HerinCandidate(2, t0 + 2 * min, 0.65))
        )
        assertEquals(setOf(2L), ids)
    }

    @Test fun `a pre-bolus entry keeps its mark through format and parse`() {
        val entries = listOf(HerinEntry(t0, 0.65), HerinEntry(t0 + 20 * min, 5.0, pre = true))
        assertEquals(entries, HerinLedger.parse(HerinLedger.format(entries)))
        assertEquals(listOf(HerinEntry(t0, 0.5)), HerinLedger.parse("$t0,0.5,x;$t0,0.5"))
    }

    @Test fun `matched entries tell which boluses are pre-boluses`() {
        val matched = HerinLedger.matchEntries(
            listOf(HerinEntry(t0, 1.0), HerinEntry(t0 + 20 * min, 5.0, pre = true)),
            listOf(HerinCandidate(1, t0 + min, 1.0), HerinCandidate(2, t0 + 21 * min, 5.0))
        )
        assertEquals(false, matched[1L]?.pre)
        assertEquals(true, matched[2L]?.pre)
    }
}

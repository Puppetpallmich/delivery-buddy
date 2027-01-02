package app.deliverybuddy

import org.junit.Assert.*
import org.junit.Test

/** The same photo read at several sizes. */
class ReadingsTest : FakeScreen() {
    @Test fun readingsThatDifferGetAWarning() {
        val slip = arrayOf(Row("412", "800 Oak Ave", "St Clair", "217-555-0170"), two[1])
        val r = Readings.agree(listOf(scan(*slip), scan(*two), scan(*two))).orders
        assertEquals("217-555-0110", r[0].phone); assertTrue("217-555-0170" in r[0].note); assertEquals("", r[1].note)
        val house = Readings.agree(listOf(scan(*two), scan(Row("412", "300 Oak Ave", "St Clair", "217-555-0110"), two[1]), scan(*two))).orders[0]
        assertEquals("800 Oak Ave, St Clair", house.address); assertTrue("300 Oak Ave" in house.note)
        // A letter the others outvote needs no warning.
        val letter = Readings.agree(listOf(scan(Row("412", "800 Qak Ave", "St Clair", "217-555-0110"), two[1]), scan(*two), scan(*two))).orders[0]
        assertEquals("800 Oak Ave, St Clair", letter.address); assertEquals("", letter.note)
    }
    @Test fun aRowOnlyOneReadingSawIsKept() {
        val r = Readings.agree(listOf(scan(two[0]), scan(*two), scan(two[0]))).orders
        assertEquals(2, r.size); assertEquals(Board.CHECK_PHONE, r[1].note)
    }
}

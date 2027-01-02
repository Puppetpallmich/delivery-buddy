package app.deliverybuddy

import org.junit.Assert.*
import org.junit.Test

/** Phones and times must land on the right order, or stay empty with a note. A wrong one with no warning is the worst result. */
class MatchTest {
    private fun line(t: String, x: Int, y: Int, h: Int = 20) = TextLine(t, x.toFloat(), y.toFloat(), (x + t.length * 10).toFloat(), (y + h).toFloat())
    private val streets = listOf("800 Oak Ave", "1500 Maple Ave", "22 Pine St", "310 Birch Rd")
    private fun phone(i: Int) = "217-555-011$i"
    private val store = line("Store (217) 555-0199", 600, 0)

    /** Cards 200 apart: name, address, then phone and due time below. */
    private fun cards(phones: Set<Int>, times: Set<Int> = setOf(0, 1, 2, 3)) = streets.flatMapIndexed { i, s ->
        val y = 100 + i * 200
        listOfNotNull(line("Pat Olson", 10, y), line(s, 10, y + 30), line("Unit 3", 10, y + 55).takeIf { i == 1 },
            line(phone(i), 10, y + if (i == 1) 80 else 55).takeIf { i in phones }, line("Deliver by 7:${i}0", 10, y + if (i == 1) 110 else 85).takeIf { i in times })
    }
    private fun above(phones: Set<Int>) = streets.flatMapIndexed { i, s ->
        val y = 100 + i * 150
        listOfNotNull(line(phone(i), 10, y).takeIf { i in phones }, line(s, 10, y + 28), line("New Salem, IL 62701", 10, y + 53))
    }
    private fun table(phones: Set<Int>, times: Set<Int> = setOf(0, 1, 2, 3)) = streets.flatMapIndexed { i, s ->
        val y = 100 + i * 40
        listOfNotNull(line("7:${i}0 PM", 10, y + 2).takeIf { i in times }, line(s, 200, y), line(phone(i), 800, y - 2).takeIf { i in phones })
    }

    private fun check(lines: List<TextLine>, phones: Set<Int>, quiet: Boolean = true) {
        val r = OrderParser.parse(lines)
        assertEquals(4, r.size)
        r.forEachIndexed { i, o ->
            assertEquals("order $i", if (i in phones) phone(i) else "", o.phone)
            assertEquals("order $i: ${o.note}", i !in phones, OrderParser.NO_PHONE in o.note)
            if (quiet) assertFalse("order $i: ${o.note}", "Not sure" in o.note)
        }
    }
    private val all = setOf(0, 1, 2, 3)

    @Test fun everyLayoutComplete() { check(cards(all), all); check(above(all), all); check(table(all), all) }

    @Test fun onePhoneMissing() = all.forEach { gone ->
        val left = all - gone
        check(cards(left), left); check(above(left), left); check(table(left), left)
    }

    @Test fun storeNumberPlusOneMissing() = all.forEach { gone ->
        val left = all - gone
        for (header in listOf(store, line("Store (217) 555-0199", 10, 0), line("(217) 555-0199", 10, 40))) {
            check(cards(left) + header, left); check(table(left) + header, left)
            // A number right above the first address can look like that customer's, but only with a warning.
            val r = OrderParser.parse(above(left) + header)
            r.forEachIndexed { i, o -> assertTrue("above, $i missing=$gone: ${o.phone} ${o.note}", o.phone == phone(i) && i in left || o.note.isNotEmpty()) }
            (1..3).filter { it in left }.forEach { assertEquals(phone(it), r[it].phone) }
        }
    }

    @Test fun storeNumberAtTheBottom() = all.forEach { gone ->
        val left = all - gone
        check(above(left) + line("Store (217) 555-0199", 10, 900), left); check(table(left) + line("Store (217) 555-0199", 10, 400), left)
        check(cards(left) + line("Store (217) 555-0199", 10, 1000), left)
    }

    @Test fun storeNumberWithAllPhonesRead() { check(cards(all) + store, all); check(above(all) + store, all); check(table(all) + store, all) }

    @Test fun twoMissing() = all.forEach { a -> all.filter { it != a }.forEach { b ->
        val left = all - a - b
        check(cards(left) + store, left, quiet = false); check(table(left) + store, left)
    } }

    /** Tight cards, with the header number the same distance above the first address as the phones are above the next one. */
    @Test fun evenlySpacedStrayNumberDoesNotShift() {
        val y = { i: Int -> 100 + i * 100 }
        val lines = streets.flatMapIndexed { i, s -> listOfNotNull(line(s, 10, y(i)), line(phone(i), 10, y(i) + 25).takeIf { i != 3 }) } + line("217-555-0199", 10, 25)
        check(lines, setOf(0, 1, 2), quiet = false)
    }

    @Test fun singleOrder() {
        val near = OrderParser.parse(listOf(line("800 Oak Ave", 10, 100), line("217-555-0110", 10, 125)))[0]
        assertEquals("217-555-0110", near.phone); assertEquals("", near.note)
        assertTrue(OrderParser.parse(listOf(line("217-555-0199", 10, 0), line("800 Oak Ave", 10, 100)))[0].note.isNotEmpty())
        assertEquals(OrderParser.NO_PHONE, OrderParser.parse(listOf(line("800 Oak Ave", 10, 100)))[0].note)
    }

    @Test fun cardsSideBySide() {
        val r = OrderParser.parse(listOf(
            line("800 Oak Ave", 10, 100), line("1500 Maple Ave", 500, 101), line("217-555-0110", 10, 125),
            line("22 Pine St", 10, 300), line("310 Birch Rd", 500, 301), line("217-555-0112", 10, 325), line("217-555-0113", 500, 326),
        )).associateBy { it.address }
        assertEquals("217-555-0110", r["800 Oak Ave"]!!.phone); assertEquals("217-555-0112", r["22 Pine St"]!!.phone)
        assertEquals("", r["1500 Maple Ave"]!!.phone); assertTrue(OrderParser.NO_PHONE in r["1500 Maple Ave"]!!.note)
        assertEquals("217-555-0113", r["310 Birch Rd"]!!.phone)
    }

    @Test fun missingTimes() = all.forEach { gone ->
        val clock = line("6:12 PM", 900, 0)
        for (lines in listOf(cards(all, all - gone), cards(all, all - gone) + clock, table(all, all - gone), table(all, all - gone) + clock)) {
            val r = OrderParser.parse(lines)
            r.forEachIndexed { i, o ->
                assertEquals("order $i without $gone", if (i == gone) null else i * 10, o.time?.minute)
                assertEquals(i == gone, OrderParser.NO_TIME in o.note); assertEquals(phone(i), o.phone)
            }
        }
    }

    @Test fun oneTimedOrderIsNormal() {
        val r = OrderParser.parse(table(all, setOf(2)) + line("6:12 PM", 900, 0))
        assertEquals(listOf(null, null, 20, null), r.map { it.time?.minute }); assertTrue(r.all { it.note.isEmpty() })
    }

    @Test fun twoNumbersOnARowGetAWarning() {
        val r = OrderParser.parse(table(all) + line("217-555-0188", 1000, 140))
        assertEquals(listOf(false, true, false, false), r.map { it.note.isNotEmpty() })
    }

    @Test fun twoOrdersToOneAddressWithTheirOwnNumbersBothStay() {
        val r = OrderParser.parse(table(all) + line("22 Pine St", 200, 260) + line("217-555-0119", 800, 258))
        assertEquals(5, r.size); assertEquals(listOf("217-555-0112", "217-555-0119"), r.filter { it.address == "22 Pine St" }.map { it.phone })
    }
    @Test fun notesGoAwayOnceFilledIn() {
        val s = Stop(1, scanNote = OrderParser.NO_PHONE + " " + OrderParser.NO_TIME)
        assertEquals(OrderParser.NO_TIME, s.copy(phone = "2").settleNotes().scanNote)
        assertEquals("", s.copy(phone = "2", dueAt = 1).settleNotes().scanNote)
    }
}

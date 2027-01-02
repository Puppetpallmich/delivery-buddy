package app.deliverybuddy

import org.junit.Assert.*
import org.junit.Test

/** Several photos of one list. */
class MergeTest : FakeScreen() {
    private fun rows(r: IntRange) = r.map { Row("${400 + it}", "${100 + it} Oak Ave", "St Clair", "217-555-01${10 + it}") }.toTypedArray()
    private fun page(n: Int, r: IntRange) = OrderParser.read(top(n) + header + body(rows(r).toList()))
    private var next = 1L
    private fun add(d: Data, s: Scan) = Merge.add(d, s) { Stop(next++) }

    @Test fun overlappingPages() {
        val one = add(Data(), page(40, 0..19)); assertEquals("The screen says 40 deliveries, but 20 were found. Take another picture of the rest.", one.countWarning())
        val two = add(add(one, page(40, 17..36)), page(40, 20..39))
        assertEquals((0..39).map { "${400 + it}" }, two.stops.map { it.orderId }); assertEquals("", two.countWarning()); assertTrue(two.stops.all { it.scanNote.isEmpty() })
        assertEquals(two.stops, add(two, page(40, 0..19)).stops)
    }
    @Test fun twoOrdersToOneAddressSurviveASecondPhoto() {
        val both = scan(two[0], Row("413", "800 Oak Ave", "St Clair", "217-555-0110")); val d = add(add(Data(), both), both)
        assertEquals(listOf("412", "413"), d.stops.map { it.orderId })
    }
    @Test fun secondPhotoFillsInTheGaps() {
        val first = add(Data(), scan(Row("412", "", "St Clair", "217-555-0110"), Row("415", "1500 Maple St", "Saint Clair", "")))
        assertTrue(first.stops.all { it.scanNote.isNotEmpty() })
        val d = add(first, scan(*two)); assertEquals(2, d.stops.size); assertTrue(d.stops.all { it.scanNote.isEmpty() })
        assertEquals("800 Oak Ave, St Clair", d.stops[0].address); assertEquals("217-555-0111", d.stops[1].phone)
    }
    @Test fun photosThatDisagreeGetAWarning() {
        val d = add(add(Data(), scan(*two)), scan(Row("412", "800 Oak Ave", "St Clair", "217-555-0119"), two[1]))
        assertEquals(2, d.stops.size); assertEquals("217-555-0110", d.stops[0].phone); assertTrue("217-555-0119" in d.stops[0].scanNote)
        // Same number, but nothing else fits: a misread number, so neither order is dropped.
        val e = add(add(Data(), scan(two[0])), scan(Row("412", "22 Pine St", "St Clair", "217-555-0113")))
        assertEquals(2, e.stops.size); assertTrue("same order number" in e.stops[1].scanNote)
    }
    @Test fun countWarnings() {
        val s = List(3) { Stop(it + 1L, "${it + 1} Oak Ave", orderId = "40$it") }
        assertEquals("The screen says 2 deliveries, but 3 are listed. Check for one that's in here twice.", Data(s, expected = 2).countWarning())
        assertEquals("", Data(s + Stop(9), expected = 3).countWarning()); assertEquals("", Data(s).countWarning())
        assertEquals("", Data(s + Stop(9, "typed in"), expected = 3).countWarning())
        assertEquals("", tooMany(40)); assertEquals("You have 43 deliveries, and one run can take 40. Remove 3 and do them in a second run.", tooMany(43))
    }

    @Test fun anotherDriversList() {
        fun named(name: String) = OrderParser.read(listOf(line("Assigned Driver", 10, 0), line(name, 10, 100), line("Select Order To View", 480, 100), line("Left At 5:45 PM With 2 Delivery's", 850, 100)) + header + body(two.toList()))
        assertEquals("Jamie Testdriver", named("Jamie Testdriver 217-555-0147").driver); assertEquals("Jamie Testdriver", named("Jamie Testdriver").driver); assertEquals("", named("217-555-0147").driver)
        for (s in listOf(named("Jamie Testdriver"), named("Jamie Testdriver 217-555-0147"))) assertTrue(s.orders.all { it.name == "" && "Jamie" !in it.address && "0147" !in it.phone })
        assertEquals("Jamie Testdriver", page(8, 0..7).driver)
        assertTrue(Readings.differentDriver("Jamie Testdriver", "Robin Sample")); assertTrue(Readings.differentDriver("Dana Adams", "Dana Novak"))
        for (same in listOf("Jamle Testdrlver", "JamieTestdriver", "Jamie Test", "Jamie Testdr ver", "", "Ja")) assertFalse(same, Readings.differentDriver("Jamie Testdriver", same))
        val d = add(add(Data(), named("Jamie Testdriver")), OrderParser.read(listOf(line("Robin Sample", 10, 100), line("Select Order To View", 480, 100)) + header + body(rows(0..2).toList())))
        assertEquals("Robin Sample", d.driver); assertNull(d.expected); assertEquals("Jamie Testdriver", add(Data(driver = "Jamie Testdriver"), named("")).driver)
    }

    @Test fun anotherKindOfListDoesNotHideAMissingOrder() {
        val cards = OrderParser.read(listOf(line("22 Pine St, St Clair", 10, 10), line("217-555-0170", 10, 40)))
        assertFalse(cards.board); assertEquals(1, cards.orders.size)
        for (d in listOf(add(add(Data(), page(3, 0..1)), cards), add(add(Data(), cards), page(3, 0..1)))) {
            assertEquals(3, d.stops.size); assertTrue(d.countWarning(), "2 were found" in d.countWarning())
        }
        // Typed in by hand does count.
        val typed = add(Data(), page(3, 0..1)).let { it.copy(stops = it.stops + Stop(99, address = "22 Pine St")) }
        assertEquals("", typed.countWarning())
    }
}

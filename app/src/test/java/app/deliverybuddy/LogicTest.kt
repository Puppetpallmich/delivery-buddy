package app.deliverybuddy

import org.junit.Assert.*
import org.junit.Test
import java.util.Calendar

class LogicTest {
    private fun line(t: String, x: Int, y: Int, h: Int = 20) = TextLine(t, x.toFloat(), y.toFloat(), (x + t.length * 10).toFloat(), (y + h).toFloat())

    @Test fun readsTable() {
        val r = OrderParser.parse(listOf(
            line("DELIVERIES", 10, 0), line("6:12 PM", 900, 0),
            line("Due", 10, 40), line("Customer", 150, 40), line("Address", 400, 40), line("Phone", 800, 40),
            line("7:00 PM", 10, 80), line("Maria Lopez", 150, 81), line("1200 St James Ave, New Salem, IL 62701", 400, 79), line("(217) 555-0101", 800, 82),
            line("7:15 PM", 10, 120), line("Sam Carter", 150, 121), line("345 7th St W Apt 12", 400, 119), line("217.555.0102", 800, 122),
        ))
        assertEquals(2, r.size)
        assertEquals("1200 St James Ave, New Salem, IL 62701", r[0].address)
        assertEquals("217-555-0101", r[0].phone); assertEquals("Maria Lopez", r[0].name); assertEquals(ClockTime(7, 0, true), r[0].time)
        assertEquals("345 7th St W Apt 12", r[1].address)
        assertEquals("217-555-0102", r[1].phone); assertEquals(ClockTime(7, 15, true), r[1].time)
        assertTrue(r.all { it.note.isEmpty() })
    }

    @Test fun readsCards() {
        val r = OrderParser.parse(listOf(
            line("Order #102 placed 5:58 PM", 10, 0), line("Pat Olson", 10, 30), line("800 Oak Ave", 10, 60), line("New Salem, IL 62701", 10, 85), line("217-555-0111", 10, 110), line("Deliver by 7:00", 10, 140),
            line("Order #103 placed 6:01 PM", 10, 200), line("Lee Vang", 10, 230), line("1500 Maple Ave", 10, 260), line("Unit 3", 10, 285), line("217-555-0112", 10, 310), line("Deliver by 7:20", 10, 340),
        ))
        assertEquals(listOf("800 Oak Ave, New Salem, IL 62701", "1500 Maple Ave, Unit 3"), r.map { it.address })
        assertEquals(listOf("217-555-0111", "217-555-0112"), r.map { it.phone })
        assertEquals(listOf("Pat Olson", "Lee Vang"), r.map { it.name })
        assertEquals(listOf(ClockTime(7, 0, null), ClockTime(7, 20, null)), r.map { it.time })
    }

    @Test fun cityWithoutZipIsNotTheName() {
        val r = OrderParser.parse(listOf(line("Ann Test", 60, 80), line("90 W 2nd St, New Salem, IL", 420, 80), line("(217) 555-0120", 1350, 80)))
        assertEquals("Ann Test", r[0].name); assertEquals("90 W 2nd St, New Salem, IL", r[0].address)
    }

    @Test fun wholeRowAsOneLine() {
        val r = OrderParser.parse(listOf(line("7:00 PM Ana Ruiz 123 Main St 217 555 0123", 0, 0)))
        assertEquals("123 Main St", r[0].address); assertEquals("217-555-0123", r[0].phone); assertEquals("Ana Ruiz", r[0].name)
    }

    @Test fun missingPhoneIsNotStolenSilently() {
        val r = OrderParser.parse(listOf(line("800 Oak Ave", 10, 0), line("1500 Maple Ave", 10, 100), line("217-555-0112", 10, 125)))
        assertEquals("", r[0].phone); assertEquals("217-555-0112", r[1].phone); assertTrue(r[1].note.isNotEmpty())
    }

    @Test fun menuItemsAreNotAddresses() = assertTrue(OrderParser.parse(listOf(line("1 Cheese Pizza", 0, 0), line("2 Garden Salad Combo", 0, 30))).isEmpty())

    private fun at(h: Int, m: Int) = Calendar.getInstance().apply { set(2026, 11, 29, h, m, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis
    @Test fun clockTimes() {
        assertEquals(at(19, 0), ClockTime(7, 0, null).resolve(at(18, 10)))
        assertEquals(at(19, 0), ClockTime(7, 0, true).resolve(at(19, 20)))
        assertEquals(at(12, 15), ClockTime(12, 15, null).resolve(at(11, 30)))
        assertEquals(at(24, 30), ClockTime(12, 30, true.not()).resolve(at(23, 50)))
    }

    private val lineMatrix = doubleArrayOf(0.0, 100.0, 200.0, 300.0, 0.0).let { x -> Array(5) { i -> DoubleArray(5) { j -> Math.abs(x[i] - x[j]) } } }
    @Test fun deadlineBeatsShortest() {
        assertEquals(3, DeliveryOrder.best(lineMatrix, listOf(null, null, 310.0), 60.0).first())
        assertEquals(setOf(1, 2, 3), DeliveryOrder.best(lineMatrix, listOf(null, null, 310.0), 60.0).toSet())
        assertTrue(DeliveryOrder.best(lineMatrix, listOf(null, null, 5000.0), 60.0) in listOf(listOf(1, 2, 3), listOf(3, 2, 1)))
    }
    @Test fun manyStopsWithDeadlines() {
        val r = kotlin.random.Random(3); val p = List(22) { Place("", 44.9 + r.nextDouble(0.1), -93.1 + r.nextDouble(0.1)) }
        val o = DeliveryOrder.best(DriveTimeSource.estimate(p).seconds, List(20) { if (it % 3 == 0) 600.0 + it * 200 else null }, 180.0)
        assertEquals((1..20).toSet(), o.toSet()); assertEquals(20, o.size)
    }

    private val stops = listOf(Stop(1, "a"), Stop(2, "b"), Stop(3, "c", remind = Remind.TIME))
    private fun step(s: List<Stop>, c: MutableMap<Long, Double>, speed: Double, vararg d: Double) = Approach.step(s, c, speed) { d[(it.id - 1).toInt()] }
    @Test fun remindsForNextStopOnly() {
        val c = HashMap<Long, Double>()
        assertEquals(listOf(1L), step(stops, c, 12.0, 780.0, 500.0, 100.0).fire)             // passing near 2: no call yet
        assertEquals(emptyList<Long>(), step(stops.map { if (it.id == 1L) it.copy(reminded = true) else it }, c, 12.0, 700.0, 200.0, 9e3).fire)
        val r = step(stops.map { if (it.id == 1L) it.copy(reminded = true) else it }, c, 0.0, 50.0, 700.0, 9e3)
        assertEquals(setOf(1L), r.visited); assertEquals(listOf(2L), r.fire)
    }
    @Test fun timedStopAlsoRemindsWhenClose() {
        val timed = listOf(Stop(1, "a", remind = Remind.TIME, dueAt = at(19, 0)), Stop(2, "b", remind = Remind.OFF))
        val c = HashMap<Long, Double>()
        assertTrue(step(timed, c, 12.0, 900.0, 9e3).fire.isEmpty())                                   // outside half a mile
        assertEquals(listOf(1L), step(timed, c, 12.0, 780.0, 9e3).fire)
        assertTrue(step(timed.map { it.copy(reminded = true) }, c, 12.0, 700.0, 9e3).fire.isEmpty())  // the clock or the distance got there first: only once
        assertTrue(step(timed.map { it.copy(visited = true) }, c, 0.0, 50.0, 50.0).fire.isEmpty())    // already done
    }
    @Test fun noReminderMeansNoPopup() = assertTrue(step(stops.map { it.copy(remind = Remind.OFF) }, HashMap(), 0.0, 50.0, 50.0, 50.0).fire.isEmpty())
    @Test fun reminderWording() {
        val s = Stop(1, "a", dueAt = at(19, 0), remind = Remind.TIME)
        assertEquals("Reminder at 6:55 PM or 0.5 miles away, whichever comes first", s.reminderText())
        assertEquals("Reminder at 0.5 miles away", s.copy(remind = Remind.LOCATION).reminderText())
        assertEquals("No reminder", s.copy(remind = Remind.OFF).reminderText())
    }
    @Test fun outOfOrderStopStillReminds() = assertEquals(listOf(2L), step(stops, HashMap(), 1.0, 5000.0, 90.0, 9e3).fire)
    @Test fun mapPinABlockOffStillCountsAsVisited() {
        val c = HashMap<Long, Double>(); val s = stops.map { it.copy(reminded = true) }
        assertTrue(step(s, c, 5.0, 300.0, 5000.0, 9e3).visited.isEmpty())
        assertEquals(setOf(1L), step(s, c, 12.0, 650.0, 4000.0, 9e3).visited)
    }

    @Test fun licenseTextsAreThere() {
        val all = LicenseText.parse(java.io.File("src/main/assets/licenses.txt").readText())
        assertTrue(all.size > 100); assertTrue(all.all { it.title.isNotBlank() && it.about.isNotBlank() && it.paragraphs.any(String::isNotBlank) })
        val mit = all.first { it.title == "route-planner" }.paragraphs.joinToString("\n")
        assertEquals(java.io.File("../LICENSE-route-planner.txt").readText().replace("\r\n", "\n").trim(), mit.trim())
        assertTrue(all[1].paragraphs.joinToString("\n").contains("TERMS AND CONDITIONS FOR USE, REPRODUCTION, AND DISTRIBUTION"))
    }

    private val shop = Place("Store", 0.0, 0.0)
    private fun run(n: Int, back: Boolean = true, prompted: Int = 0, done: (Int) -> Boolean = { false }) =
        Data(List(n) { Stop(it + 1L, "${it + 1} Main St", found = "${it + 1} Main St, New Salem, IL", visited = done(it + 1)) }, Run(0, "", back, prompted))
    private fun links(d: Data) = Parts.of(d).map { Parts.link(d, it, shop) }

    @Test fun mapsLinksSplit() {
        val l = links(run(12)).map { it!! }
        assertEquals(2, l.size); assertFalse(l[0].contains("origin")); assertTrue(l[0].contains("destination=10+Main+St")); assertEquals(8, Regex("%7C").findAll(l[0]).count())
        assertTrue(l[1].contains("destination=Store")); assertTrue(l[1].contains("waypoints=11+Main+St"))
        assertEquals(1, Parts.of(run(9)).size); assertEquals(1, Parts.of(run(10, back = false)).size); assertEquals(5, Parts.of(run(40)).size)
    }
    @Test fun partsKeepTheirNamesAsStopsGetDone() {
        val d = run(12) { it <= 4 }
        assertEquals(listOf("Open Google Maps, part 1 of 2", "Open Google Maps, part 2 of 2"), Parts.of(d).map { it.label })
        assertTrue(links(d)[0]!!.contains("waypoints=5+Main+St"))
        assertNull(links(run(12) { it <= 10 })[0]); assertEquals("Open Google Maps, part 2 of 2", Parts.of(run(12) { it <= 10 })[1].label)
        assertEquals("Open Google Maps", Parts.of(run(4)).single().label)
    }
    @Test fun offersTheNextPartOnce() {
        assertNull(Parts.due(run(12) { it <= 9 }))
        val n = Parts.due(run(12) { it <= 10 })!!
        assertEquals(1, n.finished.number); assertEquals(2, n.next.number); assertEquals("2 stops left in the next part.", n.text); assertEquals("", n.warning)
        assertNull(Parts.due(run(12, prompted = n.level) { it <= 10 }))
        assertNull(Parts.due(run(12, prompted = n.level) { true }))      // nothing after the final part
        assertNull(Parts.due(run(8) { true }))
        assertEquals("No more deliveries. The next part takes you back to the store.", Parts.due(run(10) { true })!!.text)
    }
    @Test fun threeParts() {
        val a = Parts.due(run(23) { it <= 10 })!!
        assertEquals("End of part 1 of 3", a.title); assertEquals("13 stops left in 2 parts.", a.text)
        val b = Parts.due(run(23, prompted = a.level) { it <= 20 })!!
        assertEquals(3, b.next.number); assertEquals("3 stops left in the next part.", b.text)
        assertNull(Parts.due(run(23, prompted = b.level) { true }))
    }
    @Test fun parkingNearThePartsLastStopIsNotTheEnd() {
        val d = run(12) { it <= 2 }
        fun at(m: Map<Long, Double>) = Approach.stoppedAt(d.stops) { m[it.id] ?: 9e3 }
        assertNull(Parts.due(d, at(mapOf(2L to 20.0, 10L to 110.0))))       // at stop 2, just marked done, and stop 10 is on the next block
        assertNotNull(Parts.due(d, at(mapOf(2L to 110.0, 10L to 20.0))))
        assertTrue(at(mapOf(10L to 200.0)).isEmpty())
    }
    @Test fun missedStopsAreNamedBeforeMovingOn() {
        val d = run(12) { it <= 10 && it != 3 }
        assertEquals(listOf(3L), Parts.due(d)!!.notDone.map { it.id }); assertEquals("Not marked done yet: 3 Main St", Parts.due(d)!!.warning)
        assertEquals(listOf(3L), Parts.notDoneBefore(d, 2).map { it.id }); assertTrue(Parts.notDoneBefore(d, 1).isEmpty())
        // Stopped at the last stop while earlier ones are open: still offered, and again once it's really done.
        val stuck = Parts.due(run(12) { it < 3 }, setOf(10L))!!
        assertEquals("Not marked done yet: 3 Main St, 4 Main St, 5 Main St and 5 more", stuck.warning)
        assertNull(Parts.due(run(12, prompted = stuck.level) { it < 3 }, setOf(10L)))
        assertNotNull(Parts.due(run(12, prompted = stuck.level) { it <= 10 }))
    }
}

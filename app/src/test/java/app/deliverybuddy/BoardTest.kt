package app.deliverybuddy

import org.junit.Assert.*
import org.junit.Test

/** The "assigned driver" list: OrderID, Address, City, Phone, Amount. No names and no due times. */
class BoardTest : FakeScreen() {
    @Test fun cityGoesInTheAddressNotTheName() {
        val r = OrderParser.parse(screen(*two))
        assertEquals(listOf("", ""), r.map { it.name }); assertEquals(listOf("800 Oak Ave, St Clair", "1500 Maple St, Saint Clair"), r.map { it.address })
    }
    @Test fun timeTheDriverLeftIsNotADueTime() { for (rows in listOf(two, arrayOf(two[0]))) assertTrue(OrderParser.parse(screen(*rows)).all { it.time == null }) }
    @Test fun driversOwnNumberIsNeverACustomers() {
        val r = OrderParser.parse(screen(Row("412", "800 Oak Ave", "St Clair", ""), two[1]))
        assertEquals(listOf("", "217-555-0111"), r.map { it.phone }); assertTrue(OrderParser.NO_PHONE in r[0].note)
        assertEquals("", OrderParser.parse(screen(Row("412", "800 Oak Ave", "St Clair", ""))).single().phone)
    }
    @Test fun twoOrdersToOneAddressBothStay() {
        val r = OrderParser.parse(screen(two[0], Row("413", "800 Oak Ave", "St Clair", "217-555-0112")))
        assertEquals(listOf("217-555-0110", "217-555-0112"), r.map { it.phone })
    }
    @Test fun addressesOfEveryKind() {
        val streets = listOf("2000 Broadway", "455 Old Mill", "345 7th St W", "90 W 2nd St", "12 NE Elm Ct", "1200 St James Ave Apt 12", "77 Lake Dr #204", "1021 Mears Park", "6 O'Dell Trl S Unit 7B", "15 10th Ave")
        val r = OrderParser.read(screen(*streets.mapIndexed { i, s -> Row("${400 + i}", s, "St Clair", "217-555-01${10 + i}") }.toTypedArray()))
        assertEquals(streets.map { "$it, St Clair" }, r.orders.map { it.address }); assertTrue(r.orders.all { it.note.isEmpty() })
        assertEquals(10, r.expected); assertEquals(0, r.skipped)
    }

    // ---- beyond what 1.1 could express

    @Test fun orderNumbersAndTheCount() {
        val s = OrderParser.read(screen(*two)); assertEquals(listOf("412", "415"), s.orders.map { it.orderId }); assertEquals(2, s.expected)
        assertEquals(1, OrderParser.read(top(1) + header + body(listOf(two[0]))).expected)
        assertEquals(14, OrderParser.read(listOf(line("Left At 5:45 PM VWith l4 Delivery's", 10, 100)) + header + body(two.toList())).expected)
    }
    @Test fun worksWithoutTheHeaderOrTheTop() {
        for (lines in listOf(top(2) + body(two.toList()), body(two.toList()), header + body(two.toList()), listOf(line("Jamie Testdriver 217-555-0147", 10, 100)) + body(two.toList()))) {
            val r = OrderParser.read(lines).orders
            assertEquals(listOf("800 Oak Ave, St Clair", "1500 Maple St, Saint Clair"), r.map { it.address }); assertEquals(listOf("217-555-0110", "217-555-0111"), r.map { it.phone }); assertTrue(r.all { it.note.isEmpty() })
        }
    }
    @Test fun rowsRunTogetherOnOneLine() {
        val r = OrderParser.read(top(2) + header + two.mapIndexed { i, x -> line("${x.id} ${x.street} ${x.city} ${x.phone} ${x.amount}", 10, 180 + 40 * i) }).orders
        assertEquals(listOf("412", "415"), r.map { it.orderId }); assertEquals(listOf("217-555-0110", "217-555-0111"), r.map { it.phone })
        assertTrue(r[0].address.startsWith("800 Oak Ave")); r.forEach { assertFalse("24" in it.address); assertFalse("412" in it.address) }
    }
    @Test fun partlyReadRowsStayAsCardsToFix() {
        val rows = (0..7).map { Row("${400 + it}", "${100 + it} Oak Ave", "St Clair", "217-555-011$it") }.toMutableList()
        rows[1] = Row("401", "", "St Clair", "217-555-0111"); rows[3] = Row("", "103 Oak Ave", "", ""); rows[5] = Row("405", "", "", "", ""); rows[6] = Row("", "", "", "217-555-0116", "")
        val r = OrderParser.read(screen(*rows.toTypedArray())).orders
        assertEquals(8, r.size)
        assertTrue(Board.NO_ADDRESS in r[1].note); assertEquals("217-555-0111", r[1].phone)
        assertEquals("103 Oak Ave", r[3].address); assertTrue(OrderParser.NO_PHONE in r[3].note)
        assertEquals("405", r[5].orderId); assertTrue(Board.NO_ADDRESS in r[5].note); assertEquals("217-555-0116", r[6].phone)
        listOf(0, 2, 4, 7).forEach { assertEquals("217-555-011$it", r[it].phone); assertEquals("${100 + it} Oak Ave, St Clair", r[it].address); assertEquals("", r[it].note) }
    }
    @Test fun aRowWithNothingReadableIsCounted() {
        val lines = top(5) + header + body((0..5).filter { it != 3 }.map { Row("${400 + it}", "${100 + it} Oak Ave", "St Clair", "217-555-011$it") }.take(3)) .filter { it.top < 300 } + body(listOf(Row("404", "104 Oak Ave", "St Clair", "217-555-0114"), Row("405", "105 Oak Ave", "St Clair", "217-555-0115")), 180 + 4 * 40)
        val s = OrderParser.read(lines); assertEquals(5, s.orders.size); assertEquals(1, s.skipped)
    }
    @Test fun addressOnTwoLines() {
        val lines = top(3) + header + listOf(line("412", 10, 180), line("800 Oak Ave", 150, 180), line("St Clair", 700, 180), line("217-555-0110", 900, 180),
            line("413", 10, 230), line("1206 Northwest Old Mill Falls", 150, 218), line("Pkwy E Apt 104", 150, 242), line("St Clair", 700, 230), line("217-555-0111", 900, 230),
            line("414", 10, 280), line("22 Pine St", 150, 280), line("St Clair", 700, 280), line("217-555-0112", 900, 280))
        assertEquals(listOf("800 Oak Ave, St Clair", "1206 Northwest Old Mill Falls Pkwy E Apt 104, St Clair", "22 Pine St, St Clair"), OrderParser.parse(lines).map { it.address })
    }
    @Test fun cutOffAddressGetsAWarning() {
        val r = OrderParser.parse(screen(two[0], Row("413", "1206 Northwest Old Minnewaska Falls Pkwy E Apt 1040000", "St Clair", "217-555-0112")))
        assertEquals("", r[0].note); assertTrue(Board.CUT_OFF in r[1].note)
    }
    @Test fun doubtfulDigitsGetAWarning() {
        for (bad in listOf("217-555;0110", "217-555-O110", "(217) 555)0110")) { val o = OrderParser.parse(screen(Row("412", "800 Oak Ave", "St Clair", bad), two[1]))[0]; assertEquals("217-555-0110", o.phone); assertEquals(Board.CHECK_PHONE, o.note) }
        val shaky = TextLine("217-555-0110", 900f, 181f, 1020f, 201f, listOf(TextLine("217-555-0110", 900f, 181f, 1020f, 201f, sure = 0.15f)))
        assertEquals(Board.CHECK_PHONE, OrderParser.parse(top(1) + header + listOf(line("412", 10, 180), line("800 Oak Ave", 150, 180), line("St Clair", 700, 180), shaky))[0].note)
        assertTrue("58 or 5B" in OrderParser.parse(screen(Row("412", "800 Oak Ave Unit 58", "St Clair", "217-555-0110")))[0].note)
        assertTrue(Board.CHECK_ADDRESS in OrderParser.parse(screen(Row("412", "368 31SAVE S", "St Clair", "217-555-0110")))[0].note)
    }
    @Test fun coveredHouseNumberDigitGetsAWarning() {
        // "6108" with the mouse pointer on the 8: a wide space is left. Then "2193" with the 2 covered: it starts late.
        fun row(i: Int, number: String, x: Int, street: String) = listOf(line("${400 + i}", 10, 180 + 40 * i), TextLine("$number $street", x.toFloat(), 180f + 40 * i, 400f, 200f + 40 * i, listOf(line(number, x, 180 + 40 * i), line(street, 204, 180 + 40 * i))), line("St Clair", 700, 180 + 40 * i), line("217-555-011$i", 900, 180 + 40 * i))
        val r = OrderParser.parse(top(4) + header + row(0, "1725", 155, "Elm St") + row(1, "610", 155, "Oak Ave") + row(2, "193", 168, "Pine St") + row(3, "1500", 155, "Maple St"))
        assertEquals(listOf("", Board.HIDDEN, Board.HIDDEN, ""), r.map { it.note })
    }
    @Test fun headingsInTheMiddleOfTheirColumns() {
        val lines = listOf(line("Assigned Driver", 10, 0), line("Jamie Testdriver 217-555-0147", 10, 100), line("Select Order To View", 480, 100), line("Left At 5:45 PM With 2 Delivery's", 850, 100),
            line("OrderID", 40, 140), line("Address", 380, 140), line("City", 790, 140), line("Phone", 990, 140), line("Amount", 1120, 140),
            line("412", 60, 180), line("800 Oak Ave", 150, 180), line("St Clair", 700, 180), line("217-555", 900, 180), line("$ 24.50", 1110, 180),
            line("415", 60, 220), line("1500 Maple St", 150, 220), line("Saint Clair", 700, 220), line("217-55", 900, 220), line("$ 8.25", 1120, 220), line("Total", 1020, 260), line("$ 32.75", 1110, 260))
        val s = OrderParser.read(lines); assertEquals(2, s.expected)
        assertEquals(listOf("800 Oak Ave, St Clair", "1500 Maple St, Saint Clair"), s.orders.map { it.address }); assertTrue(s.orders.all { it.phone == "" && it.note == OrderParser.NO_PHONE })
    }
    @Test fun usualSlipsArePutRight() {
        fun fix(s: String) = OrderParser.parse(screen(Row("412", s, "St Clair", "217-555-0110")))[0].address.substringBefore(",")
        mapOf("10 Duke PI" to "10 Duke Pl", "22 Elm AveS" to "22 Elm Ave S", "9 Oak Bvd NE" to "9 Oak Blvd NE", "121 Elm Tri #180" to "121 Elm Trl #180", "5 SVW Oak Rd" to "5 SW Oak Rd", "8 ELM RDNUNIT 5" to "8 ELM RD N UNIT 5", "4 PI St" to "4 PI St", "12 Tri County Rd" to "12 Tri County Rd")
            .forEach { (a, b) -> assertEquals(b, fix(a)) }
    }

    // ---- photos taken at an angle

    /** A 25-row screen seen from the side and below: rows aren't parallel, and the tilt is more than a whole row from edge to edge. */
    private fun photo(rows: List<TextLine>, tilt: Double, lean: Double, angles: Boolean): List<RawText> = rows.map { l ->
        fun at(x: Float, y: Float): Pair<Float, Float> { val u = (x - 600) * 2.5; val v = (y - 600) * 2.5; val z = 1 + lean * (v + u) / 1500; val a = u / z; val b = v / z
            return (2000 + a * Math.cos(tilt) - b * Math.sin(tilt)).toFloat() to (1500 + a * Math.sin(tilt) + b * Math.cos(tilt)).toFloat() }
        val p = listOf(at(l.left, l.top), at(l.right, l.top), at(l.right, l.bottom), at(l.left, l.bottom))
        // The reader calls small angles on short words zero.
        if (angles || l.text.length > 14) RawText(l.text, FloatArray(4) { p[it].first }, FloatArray(4) { p[it].second })
        else { val x = p.map { it.first }; val y = p.map { it.second }; RawText(l.text, floatArrayOf(x.min(), x.max(), x.max(), x.min()), floatArrayOf(y.min(), y.min(), y.max(), y.max())) }
    }
    @Test fun longListAtAnAngle() {
        val rows = (0 until 25).map { Row("${400 + it}", "${100 + it} Oak Ave", if (it % 3 == 0) "Saint Clair" else "St Clair", "217-555-01${10 + it}") }
        for (deg in listOf(-3.0, -2.0, -1.0, 0.0, 1.2, 2.1, 3.0)) for (lean in listOf(-0.1, 0.0, 0.05, 0.1)) for (angles in listOf(true, false)) {
            val s = OrderParser.read(Level.level(photo(top(25) + header + body(rows), Math.toRadians(deg), lean, angles)))
            assertEquals("$deg $lean", rows.map { listOf(it.id, "${it.street}, ${it.city}", it.phone) }, s.orders.map { listOf(it.orderId, it.address, it.phone) })
            assertTrue(s.orders.all { it.note.isEmpty() }); assertEquals(25, s.expected)
        }
    }
}

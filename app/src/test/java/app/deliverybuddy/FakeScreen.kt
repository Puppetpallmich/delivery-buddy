package app.deliverybuddy

/** Builds made-up "assigned driver" screens. */
open class FakeScreen {
    fun line(t: String, x: Int, y: Int, h: Int = 20) = TextLine(t, x.toFloat(), y.toFloat(), (x + t.length * 10).toFloat(), (y + h).toFloat())
    class Row(val id: String, val street: String, val city: String, val phone: String, val amount: String = "24.50")
    fun top(n: Int) = listOf(line("Assigned Driver", 10, 0), line("Map All", 600, 0), line("Jamie Testdriver 217-555-0147", 10, 40), line("Select Order To View", 10, 70), line("Left At 5:45 PM With $n ${if (n == 1) "Delivery" else "Delivery's"}", 10, 100))
    val header = listOf(line("OrderlD", 10, 140), line("Address", 150, 140), line("City", 700, 140), line("Phone", 900, 140), line("Amount", 1100, 140))
    fun body(rows: List<Row>, from: Int = 180) = rows.flatMapIndexed { i, r ->
        val y = from + i * 40
        listOf(line(r.id, 10, y), line(r.street, 150, y + 2), line(r.city, 700, y - 1), line(r.phone, 900, y + 1), line(r.amount, 1100, y)).filter { it.text.isNotEmpty() }
    } + line("Total", 10, from + rows.size * 40) + line("98.00", 1100, from + rows.size * 40) + line("Return From Delivery", 50, from + rows.size * 40 + 200)
    fun screen(vararg rows: Row) = top(rows.size) + header + body(rows.toList())

    val two = arrayOf(Row("412", "800 Oak Ave", "St Clair", "217-555-0110"), Row("415", "1500 Maple St", "Saint Clair", "217-555-0111"))
    fun scan(vararg rows: Row) = OrderParser.read(screen(*rows))
}

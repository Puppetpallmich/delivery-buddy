package app.deliverybuddy

const val MAX_STOPS = 40

/** Adds the orders from another photo to the ones already listed. Pages of a long list overlap, so the same order often shows up twice. */
object Merge {
    fun add(data: Data, scan: Scan, blank: (ScannedOrder) -> Stop): Data {
        val stops = data.stops.filter { it.listed }.toMutableList()
        // One photo never shows the same row twice, so its orders only match ones from before.
        val open = stops.map { it.id }.toMutableSet()
        for (o in scan.orders) {
            val i = stops.indexOfFirst { it.id in open && same(it, o, scan.board) }
            if (i < 0) {
                val clash = o.orderId.isNotEmpty() && stops.any { it.orderId == o.orderId }
                stops += blank(o).copy(address = o.address, phone = o.phone, name = o.name, orderId = o.orderId, elsewhere = !scan.board, scanNote = join(o.note, if (clash) "Another delivery here has the same order number, ${o.orderId}. Check both." else ""))
            } else { open -= stops[i].id; stops[i] = fill(stops[i], o, blank(o).dueAt).let { if (scan.board) it.copy(elsewhere = false) else it } }
        }
        // Two drivers' lists together: neither screen's count fits any more.
        val mixed = Readings.differentDriver(data.driver, scan.driver) && data.stops.any { it.listed }
        return data.copy(stops = stops, expected = if (mixed) null else scan.expected ?: data.expected, driver = scan.driver.ifEmpty { data.driver })
    }

    private fun plain(s: String) = Readings.plain(s)
    private fun digits(s: String) = s.filter(Char::isDigit)
    private fun street(s: String) = plain(s.substringBefore(","))

    private fun same(s: Stop, o: ScannedOrder, board: Boolean): Boolean {
        val phone = s.phone.isNotBlank() && digits(s.phone) == digits(o.phone)
        val address = s.address.isNotBlank() && plain(s.address) == plain(o.address)
        if (s.orderId.isNotEmpty() && o.orderId.isNotEmpty())
            // The number was misread if nothing else about the two orders fits.
            return s.orderId == o.orderId && (phone || address || s.phone.isBlank() || o.phone.isBlank() || s.address.isBlank() || o.address.isBlank() || digits(s.address.substringBefore(" ")) == digits(o.address.substringBefore(" ")))
        val noPhone = s.phone.isBlank() || o.phone.isBlank()
        return if (board) address && (phone || noPhone) || phone && (s.address.isBlank() || o.address.isBlank() || street(s.address) == street(o.address))
        else address && (phone || noPhone)
    }

    private fun fill(s: Stop, o: ScannedOrder, due: Long?): Stop {
        val filled = (s.phone.isBlank() && o.phone.isNotBlank()) || (s.address.isBlank() && o.address.isNotBlank()) || (s.dueAt == null && due != null)
        // A clean second look at an order settles the first one's doubts, as long as the two say the same.
        val agrees = digits(s.phone) == digits(o.phone) && plain(s.address) == plain(o.address)
        val clash = listOfNotNull(
            "phone number as ${o.phone}".takeIf { s.phone.isNotBlank() && o.phone.isNotBlank() && digits(s.phone) != digits(o.phone) },
            "address as ${o.address}".takeIf { s.address.isNotBlank() && o.address.isNotBlank() && digits(s.address) != digits(o.address) },
        )
        val note = if (clash.isNotEmpty()) join(s.scanNote, "Another picture shows the ${clash.joinToString(" and the ")}. Check it.") else if (filled || (agrees && o.note.isBlank())) o.note else s.scanNote
        return s.copy(
            phone = s.phone.ifBlank { o.phone }, address = s.address.ifBlank { o.address }, name = s.name.ifBlank { o.name }, orderId = s.orderId.ifBlank { o.orderId },
            dueAt = s.dueAt ?: due, scanNote = note,
        ).settleNotes()
    }

    private fun join(a: String, b: String) = if (b in a) a else "$a $b".trim()
}

/** A blank card the driver hasn't typed in yet doesn't count. */
val Stop.listed get() = address.isNotBlank() || phone.isNotBlank() || orderId.isNotBlank()

/** Whether the screen's own count ("With 14 Delivery's") matches what's listed. Blank when it does, or when there was no count. */
fun Data.countWarning(): String {
    val want = expected ?: return ""
    val have = stops.count { it.listed && !it.elsewhere }; val scanned = stops.count { it.orderId.isNotBlank() && !it.elsewhere }
    fun n(i: Int) = if (i == 1) "1 delivery" else "$i deliveries"
    return when {
        have < want -> "The screen says ${n(want)}, but ${if (have == 1) "1 was" else "$have were"} found. Take another picture of the rest."
        scanned > want -> "The screen says ${n(want)}, but $scanned are listed. Check for one that's in here twice."
        else -> ""
    }
}

fun tooMany(count: Int) = if (count <= MAX_STOPS) "" else "You have $count deliveries, and one run can take $MAX_STOPS. Remove ${count - MAX_STOPS} and do ${if (count - MAX_STOPS == 1) "it" else "them"} in a second run."

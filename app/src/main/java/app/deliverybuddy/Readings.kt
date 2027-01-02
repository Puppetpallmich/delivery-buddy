package app.deliverybuddy

/**
 * One reading of a photo can get a digit wrong and give no sign of it. The same photo read at another size rarely
 * slips in the same place, so the readings check each other: what most of them say is used, and a digit they
 * don't agree on is flagged for the driver.
 */
object Readings {
    fun twoWays(what: String, all: List<String>) = "The $what was read as ${all.joinToString(" or ")}. Check it."

    fun agree(all: List<Scan>): Scan {
        val main = all.maxByOrNull { it.orders.size } ?: return Scan(emptyList())
        if (all.size < 2) return main
        val others = all.filter { it !== main }.map { it.orders.toMutableList() }
        val orders = main.orders.map { o ->
            combine(o, others.mapNotNull { list -> list.maxByOrNull { alike(o, it) }?.takeIf { alike(o, it) >= 2 }?.also { list.remove(it) } }, others.size)
        }
        return main.copy(orders = cities(orders), expected = vote(all.mapNotNull { it.expected }), skipped = all.minOf { it.skipped }, driver = vote(all.map { it.driver }.filter { it.isNotEmpty() }) ?: "")
    }

    private fun alike(a: ScannedOrder, b: ScannedOrder): Int =
        (if (a.orderId.isNotEmpty() && a.orderId == b.orderId) 3 else 0) + (if (a.phone.isNotEmpty() && a.phone == b.phone) 2 else 0) + (if (plain(a.address).isNotEmpty() && plain(a.address) == plain(b.address)) 2 else 0)

    private fun <T> vote(all: List<T>): T? = all.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
    fun plain(s: String) = s.lowercase().filter(Char::isLetterOrDigit)

    private fun combine(o: ScannedOrder, same: List<ScannedOrder>, readings: Int): ScannedOrder {
        val all = listOf(o) + same
        val notes = mutableListOf<String>()
        if (all.any { Board.CHECK_ROW in it.note }) notes += Board.CHECK_ROW

        val read = all.filter { it.address.isNotEmpty() }
        val address: String
        if (read.isEmpty()) { address = ""; notes += Board.NO_ADDRESS }
        else {
            val kinds = read.groupBy { plain(it.address) }.values.sortedByDescending { it.size }
            address = words(read.map { it.address }) ?: kinds[0][0].address
            val numbers = read.map { Regex("""\d+""").findAll(it.address).map { m -> m.value }.toList() }.distinct()
            if (numbers.size > 1) notes += twoWays("address", (listOf(address) + read.map { it.address }).distinctBy(::plain).take(3))
            else if (kinds.size > 1 && kinds[0].size == 1 && words(read.map { it.address }) == null) notes += twoWays("address", kinds.map { it[0].address }.take(3))
            else if (read.none { Board.CHECK_ADDRESS !in it.note }) notes += Board.CHECK_ADDRESS
            Regex("""The unit could be \S+ or \S+\. Check it\.""").find(read.joinToString(" ") { it.note })?.let { if (numbers.size == 1) notes += it.value }
            if (read.any { Board.HIDDEN in it.note } && numbers.size == 1) notes += Board.HIDDEN
            if (read.any { Board.CUT_OFF in it.note }) notes += Board.CUT_OFF
        }

        val phones = all.filter { it.phone.isNotEmpty() }
        val clean = phones.filter { Board.CHECK_PHONE !in it.note }
        val phone = vote(clean.ifEmpty { phones }.map { it.phone }) ?: ""
        if (phone.isEmpty()) notes += OrderParser.NO_PHONE
        else if (phones.any { it.phone != phone }) notes += twoWays("phone number", listOf(phone) + phones.map { it.phone }.distinct().filter { it != phone })
        // One good reading on its own has nothing to back it up.
        else if (clean.size < minOf(2, readings + 1)) notes += Board.CHECK_PHONE

        return o.copy(address = address, phone = phone, note = notes.joinToString(" "), orderId = vote(all.map { it.orderId }.filter { it.isNotEmpty() }) ?: "")
    }

    /** Settles the address word by word. Null when they don't line up, or some word has no majority. */
    private fun words(all: List<String>): String? {
        val split = all.map { it.split(" ") }
        if (split.any { it.size != split[0].size }) return null
        return split[0].indices.map { i ->
            val kinds = split.map { it[i] }.groupBy(::plain).values.sortedByDescending { it.size }
            if (kinds.size > 1 && kinds[0].size == kinds[1].size) return null
            kinds[0][0]
        }.joinToString(" ")
    }

    /** A city a letter or two off one that more rows have is that city. */
    private fun cities(orders: List<ScannedOrder>): List<ScannedOrder> {
        val count = orders.groupingBy { it.address.substringAfterLast(", ", "") }.eachCount()
        return orders.map { o ->
            val city = o.address.substringAfterLast(", ", "")
            if (city.length < 6) return@map o
            val real = count.entries.filter { it.value >= 2 && it.value > count[city]!! && apart(it.key, city) in 1..2 && it.key.length >= 6 }.maxByOrNull { it.value }?.key ?: return@map o
            o.copy(address = o.address.removeSuffix(city) + real)
        }
    }

    /** Two names that can't be the same one read twice. Missing or cut-off names never count as different. */
    fun differentDriver(a: String, b: String): Boolean {
        val x = plain(a); val y = plain(b)
        if (x.length < 4 || y.length < 4 || x in y || y in x) return false
        return apart(x, y) > 0.4 * maxOf(x.length, y.length)
    }

    private fun apart(a: String, b: String): Int {
        var row = IntArray(b.length + 1) { it }
        for (i in a.indices) { val next = IntArray(b.length + 1); next[0] = i + 1
            for (j in b.indices) next[j + 1] = minOf(next[j] + 1, row[j + 1] + 1, row[j] + if (a[i].equals(b[j], true)) 0 else 1)
            row = next }
        return row[b.length]
    }
}

package app.deliverybuddy

import kotlin.math.abs

/**
 * What one photo showed. [expected] is how many deliveries the screen itself says there are, if it does.
 * [skipped] is how many rows in the middle of the list had nothing readable on them.
 * [driver] is whose list it is, when the name at the top can be read.
 */
data class Scan(val orders: List<ScannedOrder>, val expected: Int? = null, val skipped: Int = 0, val board: Boolean = false, val driver: String = "")

/**
 * Reads an "assigned driver" list: one row per order with OrderID, Address, City, Phone, and Amount, in a table with no
 * customer names or due times. Each piece of text goes to a column by where it sits and what it looks like, and to
 * a row by height. Whatever is above the table (the driver's own name and number, the time they left) is ignored.
 */
object Board {
    const val NO_ADDRESS = "The address couldn't be read. Type it in."
    const val CHECK_ADDRESS = "The address may not have been read right. Check it."
    const val HIDDEN = "A digit of the house number may be covered up. Check it."
    const val CUT_OFF = "The address may be cut off on the screen. Check it."
    const val CHECK_PHONE = "The phone number may not have been read right. Check it."
    const val CHECK_ROW = "Two rows may have been mixed up here. Check the address and phone number."

    private val HEADERS = listOf(Regex("""order\s?[il1|]d""", RegexOption.IGNORE_CASE), Regex("address", RegexOption.IGNORE_CASE), Regex("city", RegexOption.IGNORE_CASE), Regex("phone", RegexOption.IGNORE_CASE), Regex("amount", RegexOption.IGNORE_CASE))
    private const val ID = 0; private const val ADDRESS = 1; private const val CITY = 2; private const val PHONE = 3; private const val AMOUNT = 4
    private val CHROME = Regex("""assigned driver|select order|unassign|map all|left at\b|return from""", RegexOption.IGNORE_CASE)
    private val ABOVE = Regex("""assigned driver|select order|unassign|map all|left at\b""", RegexOption.IGNORE_CASE)
    private val COUNT = Regex("""\b\S{0,3}ith\s+([\dOlI|]{1,3})\s*del""", RegexOption.IGNORE_CASE)
    private val MONEY = Regex("""^\$?\s?\d{1,3}(?:,?\d{3})?\s?[.,]\s?\d{2}$""")
    private val NUMBER = Regex("""^\d{2,6}$""")
    private val GOOD_PHONE = Regex("""^(?:\+?1[ .-]?)?(?:\([2-9]\d{2}\) ?|[2-9]\d{2}[ .-]?)\d{3}[ .-]?\d{4}$""")
    private val GOOD_START = Regex("""^\d{1,6}(?:[A-Z]|[ -]?1/2)?\s+\S*[A-Za-z]""")
    private val GLUED = Regex("""\b(Street|St|Avenue|Ave|Road|Rd|Boulevard|Blvd|Drive|Dr|Lane|Ln|Court|Ct|Place|Pl|Parkway|Pkwy|Way|Circle|Cir|Terrace|Ter|Trail|Trl)(NE|NW|SE|SW|N|S|E|W)\b""")
    private val GLUED_UNIT = Regex("""\b(St|Ave|Rd|Blvd|Dr|Ln|Ct|Pl|Pkwy|Way|Cir|Ter|Trl)?(NE|NW|SE|SW|N|S|E|W)?(Unit|Apt)\b""", RegexOption.IGNORE_CASE)
    private val LOOKS_LIKE = mapOf('O' to '0', 'o' to '0', 'Q' to '0', 'D' to '0', 'l' to '1', 'I' to '1', '|' to '1', 'i' to '1', 'S' to '5', 's' to '5', 'B' to '8', 'Z' to '2', 'z' to '2', 'G' to '6')

    /** Digits the reader was less certain of than this are wrong too often to go without a warning. */
    private const val SURE = 0.35f
    /** "2rd" or "13st": one of the two characters was misread. */
    private val WRONG_ORDINAL = Regex("""\b\d*(?:(?<!1)1(?:nd|rd|th)|(?<!1)2(?:st|rd|th)|(?<!1)3(?:st|nd|th)|[04-9](?:st|nd|rd)|1[1-3](?:st|nd|rd))\b""", RegexOption.IGNORE_CASE)
    private val ODD_NUMBER = Regex("""(?:^|\s)\d+(?!(?:st|nd|rd|th|[a-z])(?:\s|$))[a-z]+""", RegexOption.IGNORE_CASE)

    /** One cell, or a piece of one. */
    private class Cell(val text: String, val left: Float, val right: Float, val cy: Float, val sure: Boolean = true, val gap: Boolean = false)

    fun isHeading(t: String) = HEADERS.any { it.matches(t.trim(' ', '.', ':')) }

    /** Null when the photo isn't this kind of screen. */
    fun read(lines: List<TextLine>): Scan? {
        val text = lines.filter { it.text.isNotBlank() }
        if (text.isEmpty()) return null
        val h = text.map { it.h }.sorted()[text.size / 2]
        val headers = HEADERS.map { r -> text.filter { r.matches(it.text.trim(' ', '.', ':')) } }
        // The header words that sit on one row together. One alone could be anything.
        val headerY = headers.flatten().map { it.cy }.filter { y -> headers.count { c -> c.any { abs(it.cy - y) < h } } >= 2 }.maxOrNull()
        val chrome = text.filter { CHROME.containsMatchIn(it.text) }
        var cells = text.flatMap { split(it, h) }
        val onRow = { y: Float, kind: (Cell) -> Boolean -> cells.any { abs(it.cy - y) < 0.6f * h && kind(it) } }
        val rowsLikeThis = cells.count { p -> phone(p.text) != null && onRow(p.cy) { it.right < p.left && NUMBER.matches(it.text) } && onRow(p.cy) { it.left > p.right && MONEY.matches(it.text) } }
        val fewHeaders = headerY != null && listOf(ID, CITY, AMOUNT).any { c -> headers[c].any { abs(it.cy - headerY) < h } }
        if (!(fewHeaders || chrome.size >= 2 || rowsLikeThis >= 2)) return null

        val expected = text.firstNotNullOfOrNull { COUNT.find(it.text) }?.groupValues?.get(1)?.map { LOOKS_LIKE[it] ?: it }?.joinToString("")?.toIntOrNull()?.takeIf { it > 0 }
        val top = listOfNotNull(headerY, text.filter { ABOVE.containsMatchIn(it.text) }.maxOfOrNull { it.cy }).maxOrNull()
        val bottom = text.filter { it.text.contains("return from", true) }.minOfOrNull { it.cy }
        val total = cells.filter { it.text.startsWith("total", true) && (top == null || it.cy > top + 0.6f * h) }.minOfOrNull { it.cy }
        cells = cells.filter { c -> (top == null || c.cy > top + 0.7f * h) && (bottom == null || c.cy < bottom - h) && (total == null || c.cy < total - 0.5f * h) && c.text.any(Char::isLetterOrDigit) }
        if (top == null) {
            // No header in the picture: the first real row starts the list.
            val first = cells.filter { p -> phone(p.text) != null && onRow(p.cy) { it.left > p.right && MONEY.matches(it.text) || it.right < p.left && NUMBER.matches(it.text) } }.minOfOrNull { it.cy } ?: return Scan(emptyList(), expected, board = true)
            cells = cells.filter { it.cy > first - 0.7f * h }
        }

        fun head(c: Int) = headers[c].filter { headerY != null && abs(it.cy - headerY) < h }.minByOrNull { abs(it.cy - headerY!!) }

        // ---- columns
        val phones = cells.filter { phone(it.text) != null }
        val phoneCol = Edge.of(phones.map { it.left to it.cy }, head(PHONE)?.left)
        val firsts = cells.filter { c -> NUMBER.matches(c.text) && (phoneCol == null || c.right < phoneCol.at(c.cy) - 4 * h) && !onRow(c.cy) { it.right < c.left } }
        // Order IDs are the numbers standing alone at the far left, all about as long as each other.
        val idCol = Edge.of(firsts.map { it.left to it.cy }, head(ID)?.left)
        fun isId(c: Cell) = idCol != null && NUMBER.matches(c.text) && abs(c.left - idCol.at(c.cy)) < 1.5f * h
        val farLeft = cells.minOfOrNull { it.left } ?: 0f
        // Part of a number still belongs to the phone column. The heading may be centered, so it only says roughly where that is.
        fun inPhone(c: Cell) = !MONEY.matches(c.text) && c.text.count(Char::isDigit) >= 3 && c.text.none(Char::isLetter) && c.left > farLeft + 12 * h && (phones.isEmpty() || abs(c.left - phoneCol!!.at(c.cy)) < 4 * h) || phones.isNotEmpty() && abs(c.left - phoneCol!!.at(c.cy)) < 1.8f * h
        fun isMoney(c: Cell) = !inPhone(c) && phoneCol != null && c.left > phoneCol.at(c.cy) + 4 * h && c.text.any(Char::isDigit) || MONEY.matches(c.text) && (phoneCol == null || c.left > phoneCol.at(c.cy))
        val middle = cells.filter { !isId(it) && !inPhone(it) && !isMoney(it) && phone(it.text) == null && (phoneCol == null || it.left < phoneCol.at(it.cy)) }
        val streetCol = Edge.of(middle.filter { GOOD_START.containsMatchIn(it.text) }.map { it.left to it.cy }, head(ADDRESS)?.left)
        fun farRight(c: Cell) = streetCol != null && c.left > streetCol.at(c.cy) + 5 * h
        val cityCol = Edge.of(middle.filter { farRight(it) && it.text.none(Char::isDigit) }.map { it.left to it.cy }, head(CITY)?.left)
        fun isCity(c: Cell) = cityCol != null && c.left > cityCol.at(c.cy) - 1.5f * h

        // ---- rows
        val ids = cells.filter(::isId)
        val numbers = cells.filter { phone(it.text) != null || inPhone(it) && it.text.count(Char::isDigit) >= 3 }
        val cities = middle.filter(::isCity); val money = cells.filter(::isMoney); val streets = middle.filter { !isCity(it) }
        val core = (ids + numbers + cities + money).sortedBy { it.cy }
        val pitch = listOf(ids, numbers, cities, money, streets).flatMap { c -> c.map { it.cy }.sorted().zipWithNext { a, b -> b - a }.filter { it > 0.8f * h } }.sorted().let { if (it.isEmpty()) 2 * h else it[it.size / 2] }
        val rows = mutableListOf<Row>()
        for (c in core) { val r = rows.lastOrNull(); if (r != null && c.cy - r.cells.map { it.cy }.average() < 0.45f * pitch) r.cells += c else rows += Row(mutableListOf(c)) }
        for (s in streets.sortedBy { it.cy }) {
            val near = rows.filter { !it.loose }.minByOrNull { abs(it.cy - s.cy) }
            val off = near?.let { abs(it.cy - s.cy) } ?: Float.MAX_VALUE
            if (near != null && off < 0.33f * pitch) near.street += s
            // A long address on two lines: one sits above the middle of its row and one below.
            else if (near != null && off < 0.75f * pitch && streets.none { it !== s && abs(it.cy - near.cy) < 0.25f * pitch } && streets.any { it !== s && (it.cy - near.cy) * (s.cy - near.cy) < 0 && abs(abs(it.cy - near.cy) - off) < 0.3f * h }) near.street += s
            else if (near != null && off < 0.75f * pitch && near.street.isNotEmpty() && !GOOD_START.containsMatchIn(s.text) && s.cy > near.cy) near.street += s
            else if (GOOD_START.containsMatchIn(s.text)) rows += Row(mutableListOf(), mutableListOf(s), loose = true)
        }
        // An amount alone at the end is the total, and one stray word isn't an order.
        rows.sortBy { it.cy }
        fun only(r: Row, kind: List<Cell>) = r.street.isEmpty() && r.cells.all { it in kind }
        while (rows.isNotEmpty() && only(rows.last(), money)) rows.removeAt(rows.lastIndex)
        rows.removeAll { only(it, cities) }

        val skipped = rows.zipWithNext { a, b -> if (a.street.size > 1 || b.street.size > 1) 0 else (Math.round((b.cy - a.cy) / pitch) - 1).coerceAtLeast(0) }.sum()
        val idLength = ids.groupingBy { it.text.length }.eachCount().maxByOrNull { it.value }?.key
        // One column a row lower than another leaves a gap at the top of one and the bottom of the other. So does a heading that isn't level.
        val heads = if (headerY == null) emptyList() else headers.flatMap { c -> c.minByOrNull { abs(it.cy - headerY) }?.let { listOf(it.cy) } ?: emptyList() }.filter { abs(it - headerY) < 4 * h }
        val columns = listOf<(Row) -> Boolean>({ r -> r.cells.any { it in ids } }, { r -> r.cells.any { it in numbers } }, { r -> r.street.isNotEmpty() })
        val shifted = heads.any { abs(it - headerY!!) > 0.8f * h } || rows.size > 2 && columns.any { a -> columns.any { b -> a(rows.first()) && !b(rows.first()) && b(rows.last()) && !a(rows.last()) } }
        val orders = rows.map { r ->
            val notes = mutableListOf<String>()
            if (shifted) notes += CHECK_ROW
            fun mine(kind: List<Cell>) = r.cells.filter { it in kind }.sortedBy { it.left }
            val id = mine(ids).singleOrNull()?.text?.takeIf { it.length == idLength } ?: ""
            val street = tidy(r.street.sortedWith(compareBy({ Math.round(it.cy / (0.6f * h)) }, { it.left })).joinToString(" ") { it.text })
            val city = mine(cities).joinToString(" ") { it.text }.trim(' ', ',', '.')
            val found = mine(numbers).map { phone(it.text) }
            val number = found.firstOrNull { it != null }
            if (!shifted && (mine(ids).size > 1 || found.size > 1)) notes += CHECK_ROW
            if (street.isEmpty()) notes += NO_ADDRESS
            else if (!GOOD_START.containsMatchIn(street) || ODD_NUMBER.containsMatchIn(street) || WRONG_ORDINAL.containsMatchIn(street) || r.street.any { !it.sure || NUMBER.matches(it.text) } || street.any { it !in " #'.,-/&" && !it.isLetterOrDigit() }) notes += CHECK_ADDRESS
            // The mouse pointer over a digit leaves a wide space after the number, or makes the address start late.
            else if (r.street.any { it.gap } || rows.size > 2 && streetCol != null && r.street.minBy { it.cy }.let { it.left - streetCol.at(it.cy) > 0.55f * h }) notes += HIDDEN
            else if (cityCol != null && r.street.size == 1 && r.street[0].let { cityCol.at(it.cy) - it.right < 1.6f * h }) notes += CUT_OFF
            // The reader can't always tell a B from an 8.
            Regex("""(?:#|\b(?:unit|apt|ste|suite|rm)\.? )(\d)8$""", RegexOption.IGNORE_CASE).find(street)?.let { notes += "The unit could be ${it.groupValues[1]}8 or ${it.groupValues[1]}B. Check it." }
            if (number == null) notes += OrderParser.NO_PHONE else if (!number.second || !mine(numbers).all { it.sure }) notes += CHECK_PHONE
            ScannedOrder(listOf(street, city).filter { it.isNotEmpty() && street.isNotEmpty() }.joinToString(", "), number?.first ?: "", "", null, notes.joinToString(" "), id)
        }
        return Scan(orders, expected, skipped, true, driver(text, top, h))
    }

    /** The name at the left of the bar over the table. It may have the driver's own phone number after it. */
    private fun driver(text: List<TextLine>, top: Float?, h: Float): String {
        val bar = text.filter { Regex("select order|left at\\b", RegexOption.IGNORE_CASE).containsMatchIn(it.text) }
        if (top == null || bar.isEmpty()) return ""
        return text.filter { l -> !CHROME.containsMatchIn(l.text) && !Regex("""\b(?:select|to view|left|with|delivery)\b""", RegexOption.IGNORE_CASE).containsMatchIn(l.text) && !isHeading(l.text) && bar.any { l.cy - it.cy < h && it.cy - l.cy < 3 * h && l.left < it.left + 2 * h } }
            .map { l -> l to l.text.split(" ").filter { w -> w.none(Char::isDigit) && w.count(Char::isLetter) >= 2 }.take(3).joinToString(" ").trim('-', '.', ',') }
            .filter { (_, name) -> name.count(Char::isLetter) >= 4 }.minByOrNull { it.first.left }?.second ?: ""
    }

    private class Row(val cells: MutableList<Cell>, val street: MutableList<Cell> = mutableListOf(), val loose: Boolean = false) {
        val cy get() = (if (loose) street else cells).map { it.cy }.average().toFloat()
    }

    /** Where a column starts. With enough rows it follows a column that leans. */
    private class Edge(private val x: Float, private val y: Float, private val lean: Float) {
        fun at(cy: Float) = x + lean * (cy - y)
        companion object {
            fun of(points: List<Pair<Float, Float>>, header: Float?): Edge? {
                if (points.isEmpty()) return header?.let { Edge(it, 0f, 0f) }
                val leans = points.indices.flatMap { i -> (i + 1 until points.size).mapNotNull { j -> val dy = points[j].second - points[i].second; if (abs(dy) < 1f) null else (points[j].first - points[i].first) / dy } }.sorted()
                val lean = if (points.size < 4) 0f else leans[leans.size / 2]
                val y = points.map { it.second }.average().toFloat()
                return Edge(points.map { it.first - lean * (it.second - y) }.sorted()[points.size / 2], y, lean)
            }
        }
    }

    /** Cuts a line that runs across several columns into its cells: at wide gaps, around a phone number, and after a leading order ID. */
    private fun split(l: TextLine, h: Float): List<Cell> {
        val words = l.words.ifEmpty {
            val w = (l.right - l.left) / l.text.length
            Regex("""\S+""").findAll(l.text).map { TextLine(it.value, l.left + it.range.first * w, l.top, l.left + (it.range.last + 1) * w, l.bottom) }.toList()
        }.filter { w -> w.text.any { it.isLetterOrDigit() || it == '&' || it == '#' } }.sortedBy { it.left }
        val groups = mutableListOf(mutableListOf<TextLine>())
        for ((i, w) in words.withIndex()) {
            val g = groups.last(); val before = words.getOrNull(i - 1)
            val newPhone = w.text.trimStart('(').firstOrNull()?.let { it in '2'..'9' } == true && (phone(w.text) != null || Regex("""^\(?\d{3}\)?$""").matches(w.text) && (phone(words.drop(i).take(2).joinToString(" ") { it.text }) ?: phone(words.drop(i).take(3).joinToString(" ") { it.text })) != null)
            val donePhone = g.isNotEmpty() && phone(g.joinToString(" ") { it.text }) != null
            val leadingId = g.size == 1 && groups.size == 1 && NUMBER.matches(g[0].text) && w.text[0].isDigit() && words.size > i + 1 && !Regex("""\d+(st|nd|rd|th)""", RegexOption.IGNORE_CASE).matches(w.text)
            // A covered digit can push the street name away from its number, but not into the next column.
            val wide = if (g.size == 1 && groups.size == 1 && NUMBER.matches(g[0].text) && w.text[0].isLetter()) 2.2f else 1.3f
            if (before != null && g.isNotEmpty() && (w.left - before.right > wide * h || newPhone || donePhone || leadingId)) groups += mutableListOf(w) else g += w
        }
        return groups.filter { it.isNotEmpty() }.map { g -> Cell(g.joinToString(" ") { it.text }.trim(), g.first().left, g.last().right, l.cy, g.all { it.sure >= SURE }, g.size > 1 && NUMBER.matches(g[0].text) && g[1].left - g[0].right > 1.5f * (g[0].right - g[0].left) / g[0].text.length) }
    }

    /** The number written the usual way, and whether it was read cleanly. Null when there aren't ten digits to be had. */
    private fun phone(t: String): Pair<String, Boolean>? {
        val s = t.trim()
        if (s.length !in 10..18 || MONEY.matches(s)) return null
        if (s.count(Char::isLetter) > 2) return null
        val fixed = s.map { if (it.isLetter() || it == '|') LOOKS_LIKE[it] ?: return null else it }.joinToString("")
        val digits = fixed.filter(Char::isDigit).let { if (it.length == 11 && it[0] == '1') it.drop(1) else it }
        if (digits.length != 10 || digits[0] < '2') return null
        return "${digits.take(3)}-${digits.substring(3, 6)}-${digits.drop(6)}" to GOOD_PHONE.matches(s)
    }

    private val DIR = Regex("N|S|E|W|NE|NW|SE|SW")
    private val AFTER = Regex("""N|S|E|W|NE|NW|SE|SW|#.*|apt|unit|ste|suite|rm|fl""", RegexOption.IGNORE_CASE)

    /** Puts right the slips this reader makes again and again: "PI" for "Pl", "VW" for "W", "Ave" run into "S". */
    private fun tidy(t: String): String {
        val w = t.replace(Regex("""\s+"""), " ").replace(GLUED, "$1 $2").replace(GLUED_UNIT) { m -> m.groupValues.drop(1).filter { it.isNotEmpty() }.joinToString(" ") }.replace(Regex("""\bP[Il](N|S|E|W|NE|NW|SE|SW)\b"""), "Pl $1").trim(' ', ',', '.', '-', '|', '_', '\'').split(" ")
        return w.mapIndexed { i, x ->
            val last = i >= 2 && (i == w.lastIndex || AFTER.matches(w[i + 1].trimEnd('.')))
            val dir = x.uppercase().replace(Regex("V+W|VV"), "W")
            when {
                i > 0 && x.length <= 3 && x != dir && DIR.matches(dir) -> dir
                last && x == "PI" -> "Pl"
                last && x == "Tri" -> "Trl"
                last && x in listOf("Bvd", "Bivd", "BIvd", "Bld") -> "Blvd"
                last && x in listOf("VWay", "Vay", "WWay", "VVay") -> "Way"
                i > 0 && Regex("""[|l]l[a-z]+""").matches(x) -> "I" + (if (x[0] == '|') x.drop(1) else x)
                else -> x
            }
        }.joinToString(" ")
    }
}

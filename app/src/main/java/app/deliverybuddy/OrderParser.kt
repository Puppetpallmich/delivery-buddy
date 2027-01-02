package app.deliverybuddy

import kotlin.math.abs

/** One line of text found in the photo, with its box in (straightened) image pixels. [sure] is how certain the reader was of the least certain digit, 0 to 1. */
data class TextLine(val text: String, val left: Float, val top: Float, val right: Float, val bottom: Float, val words: List<TextLine> = emptyList(), val sure: Float = 1f) {
    val cy get() = (top + bottom) / 2
    val h get() = bottom - top
}

data class ScannedOrder(val address: String, val phone: String, val name: String, val time: ClockTime?, val note: String, val orderId: String = "")

/**
 * Turns the text in a photo of a delivery screen into orders. Works on tables (one order per row)
 * and on cards (address, phone, and time stacked up). Every address starts an order, then phones,
 * times, and names are matched to it by position. Unsure matches and missing
 * numbers get a note for the driver.
 */
object OrderParser {
    const val NO_PHONE = "No phone number was read for this one. Type it in."
    const val NO_TIME = "No delivery time was read for this one. Check the screen."

    private const val SUFFIX = "Street|St|Avenue|Ave|Av|Road|Rd|Boulevard|Blvd|Drive|Dr|Lane|Ln|Court|Ct|Place|Pl|Parkway|Pkwy|Way|Circle|Cir|Terrace|Ter|Trail|Trl|Highway|Hwy|Square|Sq|Plaza|Plz|Alley|Aly|Curve|Path|Loop|Row|Run|Pass"
    private const val STATE = "[A-Z]{2}|Alabama|Alaska|Arizona|Arkansas|California|Colorado|Connecticut|Delaware|Florida|Georgia|Hawaii|Idaho|Illinois|Indiana|Iowa|Kansas|Kentucky|Louisiana|Maine|Maryland|Massachusetts|Michigan|Minnesota|Mississippi|Missouri|Montana|Nebraska|Nevada|New Hampshire|New Jersey|New Mexico|New York|North Carolina|North Dakota|Ohio|Oklahoma|Oregon|Pennsylvania|Rhode Island|South Carolina|South Dakota|Tennessee|Texas|Utah|Vermont|Virginia|Washington|West Virginia|Wisconsin|Wyoming"
    private const val DIR = "NE|NW|SE|SW|North|South|East|West|N|S|E|W"
    private const val UNIT = """(?:Apt|Apartment|Unit|Ste|Suite|Rm|Room|Floor|Fl|#)\.?\s*#?\s*[A-Za-z0-9-]+"""
    private val STRONG = Regex(
        """(?<![\d-])\d{1,6}[A-Za-z]?\s+(?:[A-Za-z0-9.'-]+\s+){0,4}?[A-Za-z0-9.'-]+\s+(?:$SUFFIX)\b\.?(?:\s+(?:$DIR)\b\.?)?(?:[,\s]+$UNIT)?""",
        RegexOption.IGNORE_CASE,
    )
    /** "2000 Broadway": no street type, so only trusted when nothing better is on the screen. */
    private val WEAK = Regex("""^\d{3,6}\s+[A-Za-z][A-Za-z.'-]+(?:\s+[A-Za-z.'-]+){0,3}$""")
    private val PHONE = Regex("""(?<!\d)(?:\+?1[\s.-]?)?\(?([2-9]\d{2})\)?[\s.-]{0,3}(\d{3})[\s.-]{0,3}(\d{4})(?!\d)""")
    private val TIME = Regex("""(?<![\d:])([01]?\d|2[0-3])\s?:\s?([0-5]\d)(?!\d|:\d)\s*(?:([AaPp])\.?\s?[Mm]?\b\.?)?""")
    private val CITY = Regex("""^[,\s]*([A-Za-z][A-Za-z.' ]+?),?\s+(?:$STATE)\.?(?:\s+\d{5}(?:-\d{4})?)?\s*$""")
    /** "New Salem, IL" looks like a name, but isn't one. */
    private val CITY_STATE = Regex(""",\s*(?:$STATE)$""")
    private val UNIT_LINE = Regex("""^$UNIT$""", RegexOption.IGNORE_CASE)
    private val DUE = Regex("""due|deliver|promis|want|ready by|sched|for\b""", RegexOption.IGNORE_CASE)
    private val NOT_DUE = Regex("""placed|ordered|order time|received|elapsed|left at|in at|created""", RegexOption.IGNORE_CASE)
    private val NAME = Regex("""^[A-Z][A-Za-z.'-]*(?:,?\s+[A-Z][A-Za-z.'-]*){0,3}$""")
    private val NOT_NAME = Regex(
        """\b(?:order|orders|deliver(?:y|ies|ed)?|phone|address|time|due|customer|name|driver|total|status|ready|paid|cash|card|credit|online|web|store|out|new|open|late|assigned|dispatch|call|map|cust|tip|catering|pending|route|promise|notes?|am|pm|pizza|burger|fries|salad|soup|turkey|ham|beef|club|chips|pickle|cookie|drink|combo|sub)\b""",
        RegexOption.IGNORE_CASE,
    )

    private class Hit<T>(val value: T, val line: TextLine, val score: Int = 0)

    fun parse(input: List<TextLine>) = read(input).orders

    fun read(input: List<TextLine>): Scan = Board.read(input) ?: Scan(other(input))

    /** Any other screen: cards, or a table with due times and names. */
    private fun other(input: List<TextLine>): List<ScannedOrder> {
        val lines = input.filter { it.text.isNotBlank() }.sortedWith(compareBy({ it.cy }, { it.left }))
        val phones = mutableListOf<Hit<String>>()
        val times = mutableListOf<Hit<ClockTime>>()
        val left = LinkedHashMap<TextLine, String>() // what remains of each line once phones and times come out

        for (l in lines) {
            var rest = l.text
            for (m in PHONE.findAll(rest)) phones += Hit("${m.groupValues[1]}-${m.groupValues[2]}-${m.groupValues[3]}", l)
            rest = PHONE.replace(rest, " | ")
            for (m in TIME.findAll(rest)) {
                val pm = m.groupValues[3].lowercase().let { if (it.isEmpty()) null else it == "p" }
                val before = rest.substring(0, m.range.first)
                val score = if (NOT_DUE.containsMatchIn(before)) -1 else if (DUE.containsMatchIn(before)) 1 else 0
                times += Hit(ClockTime(m.groupValues[1].toInt(), m.groupValues[2].toInt(), pm), l, score)
            }
            left[l] = TIME.replace(rest, " | ").trim()
        }

        var addresses = left.mapNotNull { (l, t) -> STRONG.find(t)?.let { Triple(l, it.value.trim(), t) } }
        if (addresses.isEmpty()) addresses = left.mapNotNull { (l, t) ->
            t.split("|").map { it.trim() }.firstOrNull { WEAK.matches(it) }?.let { Triple(l, it, t) }
        }
        if (addresses.isEmpty()) return emptyList()

        val bottoms = HashMap<TextLine, Float>()
        val used = HashSet<TextLine>(addresses.map { it.first })
        val anchors = addresses.map { it.first }
        val full = addresses.map { (line, addr, text) ->
            var a = addr.trimEnd(',', ' ')
            val tail = text.substringAfter(addr, "").substringBefore("|")
            var hasCity = false
            if (CITY.matches(tail)) { a += ", " + tail.trim(' ', ','); hasCity = true }
            // Apartment and city lines sit right under the street line.
            var last = line
            repeat(2) {
                val next = lines.firstOrNull { it !in used && it.cy > last.bottom && it.top - last.bottom < last.h * 1.3f && it.left < line.right && it.right > line.left }
                val t = next?.let { left[it] }
                if (next != null && t != null) {
                    if (UNIT_LINE.matches(t)) { a += ", $t"; used += next; last = next }
                    else if (!hasCity && CITY.matches(t)) { a += ", ${t.trim(' ', ',')}"; used += next; last = next; hasCity = true }
                }
            }
            bottoms[line] = last.bottom
            a.replace(Regex("""\s+"""), " ")
        }

        val blocks = anchors.map { Anchor(it, bottoms[it] ?: it.bottom) }
        val phoneFor = match(blocks, phones)
        val bestTimes = if (times.any { it.score > 0 }) times.filter { it.score > 0 } else times.filter { it.score == 0 }
        val timeFor = match(blocks, bestTimes)
        // Plenty of orders have no due time, so a missing one only stands out when most others have theirs.
        val timesExpected = timeFor.count { it != null }.let { it >= 2 && it * 2 > anchors.size }
        val names = left.filter { (l, _) -> l !in anchors && l !in used }.flatMap { (l, t) -> t.split("|").map { it.trim() }.map { Hit(it, l) } }.filter { isName(it.value) }

        return anchors.mapIndexed { i, a ->
            val inLine = addresses[i].third.replace(addresses[i].second, "|").split("|").map { it.trim(' ', ',', '-', ':') }.firstOrNull { isName(it) && !CITY.matches(it) }
            val name = inLine
                ?: names.filter { sameRow(it.line, a) }.minByOrNull { abs(it.line.left - a.left) }?.value
                ?: names.filter { it.line.cy < a.cy && a.top - it.line.bottom < a.h * 2.5f && it.line.left < a.right && it.line.right > a.left }.maxByOrNull { it.line.cy }?.value
                ?: ""
            val unsure = listOfNotNull(
                "phone number".takeIf { phoneFor[i]?.second == true },
                "time".takeIf { timeFor[i]?.second == true },
            )
            val notes = listOfNotNull(
                if (unsure.isEmpty()) null else "Not sure this ${unsure.joinToString(" and ")} goes with this address. Check it.",
                NO_PHONE.takeIf { phoneFor[i] == null },
                NO_TIME.takeIf { timeFor[i] == null && timesExpected },
            )
            ScannedOrder(
                full[i], phoneFor[i]?.first ?: "", name, timeFor[i]?.first, notes.joinToString(" "))
        }.let { all ->
            // The same address twice is one order shown twice, unless each has its own phone number.
            all.filterIndexed { i, o -> all.take(i).none { it.address.equals(o.address, true) && (it.phone == o.phone || it.phone.isEmpty() || o.phone.isEmpty()) } }
        }
    }

    private fun isName(t: String) = t.length in 3..32 && NAME.matches(t) && !CITY_STATE.containsMatchIn(t) && !NOT_NAME.containsMatchIn(t)

    private fun sameRow(a: TextLine, b: TextLine) = abs(a.cy - b.cy) < 0.6f * maxOf(a.h, b.h)

    /**
     * An address with the bottom of its last line (apartment or city). Phones and times are matched to it
     * by where they sit, never by counting, so a store's own number can't push everyone else's down by one.
     */
    private class Anchor(val line: TextLine, val bottom: Float)
    private enum class Side { ROW, BELOW, ABOVE }
    /** One way the screen could be laid out: the usual [gap] from address to value, and how many addresses it fits. */
    private class Layout(val side: Side, val gap: Float, val fits: Int)

    /** For each address: the matching value, and whether that match was a guess. Null when nothing sits where it should. */
    private fun <T> match(anchors: List<Anchor>, hits: List<Hit<T>>): List<Pair<T, Boolean>?> {
        // Cards side by side: each column of cards is matched on its own.
        val grid = anchors.any { a -> anchors.any { it !== a && sameRow(it.line, a.line) } }
        if (!grid) return matchColumn(anchors, hits)
        val h = anchors.map { it.line.h }.sorted()[anchors.size / 2]
        val starts = mutableListOf<Float>()
        for (x in anchors.map { it.line.left }.sorted()) if (starts.isEmpty() || x - starts.last() > 6 * h) starts += x
        fun column(l: TextLine) = starts.indexOfLast { l.left >= it - 2 * h }.coerceAtLeast(0)
        val out = arrayOfNulls<Pair<T, Boolean>>(anchors.size)
        for (c in starts.indices) {
            val mine = anchors.indices.filter { column(anchors[it].line) == c }
            // Two addresses on one row of the same column: too muddled to match.
            if (mine.any { i -> mine.any { j -> i != j && sameRow(anchors[i].line, anchors[j].line) } }) continue
            matchColumn(mine.map { anchors[it] }, hits.filter { column(it.line) == c }).forEachIndexed { k, v -> out[mine[k]] = v }
        }
        return out.toList()
    }

    /** [anchors] run top to bottom. */
    private fun <T> matchColumn(anchors: List<Anchor>, hits: List<Hit<T>>): List<Pair<T, Boolean>?> {
        val n = anchors.size
        if (n == 0 || hits.isEmpty()) return List(n) { null }
        val h = anchors.map { it.line.h }.sorted()[n / 2]
        val close = 1.2f * h

        /** How far [hit] is from address [i] on that [side], or null if it isn't there or another address is in between. */
        fun gap(i: Int, hit: Hit<T>, side: Side): Float? {
            val a = anchors[i]; val l = hit.line
            val onRow = sameRow(l, a.line)
            return when (side) {
                Side.ROW -> if (onRow) 0f else null
                Side.BELOW -> (l.top - a.bottom).takeIf { !onRow && it > -0.4f * h && (i == n - 1 || (l.cy < anchors[i + 1].line.top && !sameRow(l, anchors[i + 1].line))) }?.coerceAtLeast(0f)
                Side.ABOVE -> (a.line.top - l.bottom).takeIf { !onRow && it > -0.4f * h && (i == 0 || (l.cy > anchors[i - 1].bottom && !sameRow(l, anchors[i - 1].line))) }?.coerceAtLeast(0f)
            }
        }
        fun layout(side: Side): Layout {
            val gaps = anchors.indices.map { i -> hits.mapNotNull { gap(i, it, side) } }
            fun fits(g: Float) = gaps.count { mine -> mine.any { abs(it - g) <= close } }
            val best = gaps.flatten().sorted().maxByOrNull { fits(it) } ?: return Layout(side, 0f, 0)
            return Layout(side, best, fits(best))
        }

        val row = layout(Side.ROW); val below = layout(Side.BELOW); val above = layout(Side.ABOVE)
        var unclear = false
        val use = if (row.fits > 0 && (row.fits * 2 >= hits.size || row.fits >= maxOf(below.fits, above.fits))) {
            // One lucky row while another address has a value right under it isn't much to go on.
            unclear = row.fits == 1 && anchors.indices.any { i -> hits.none { gap(i, it, Side.ROW) != null } && hits.any { x -> gap(i, x, Side.BELOW).let { it != null && it < 4 * h } && anchors.none { a -> sameRow(a.line, x.line) } } }
            row
        } else if (below.fits == 0 && above.fits == 0) return List(n) { null }
        else if (below.fits == 0 || above.fits == 0) (if (above.fits == 0) below else above).also { unclear = it.fits < 2 }
        else {
            val near = if (above.gap < below.gap) above else below
            val far = if (near === above) below else above
            val muchCloser = near.gap * 2 < far.gap
            when {
                maxOf(near.fits, far.fits) < 2 -> { unclear = true; if (below.gap < 6 * h) below else near }
                // Things that belong together sit together, even if a stray number makes the other way fit one more.
                near.fits >= far.fits || (muchCloser && near.fits >= far.fits - 1) -> { unclear = near.fits < 2 || far.fits > near.fits || (far.fits == near.fits && near.gap * 1.4f > far.gap); near }
                else -> { unclear = muchCloser; far }
            }
        }
        if (n == 1 && use.side == Side.BELOW) unclear = use.gap > 5 * h

        val out = arrayOfNulls<Pair<Hit<T>, Boolean>>(n)
        for (i in 0 until n) {
            val mine = hits.mapNotNull { x -> gap(i, x, use.side)?.let { x to abs(it - use.gap) } }.sortedWith(compareBy({ it.second }, { abs(it.first.line.left - anchors[i].line.left) }))
            val (hit, off) = mine.firstOrNull() ?: continue
            if (off > 3 * h || (use.fits < 2 && use.gap > 14 * h)) continue
            val rival = mine.any { (x, o) -> o <= close && x.value != hit.value }
            out[i] = hit to (unclear || off > close || rival)
        }
        // A photo taken at an angle can push a value just off its row.
        if (use.side == Side.ROW) for (i in 0 until n) if (out[i] == null)
            hits.filter { x -> out.none { it?.first === x } && anchors.none { sameRow(it.line, x.line) } && abs(x.line.cy - anchors[i].line.cy) < close }
                .minByOrNull { abs(it.line.cy - anchors[i].line.cy) }?.let { out[i] = it to true }
        // The values should line up with each other too. One off to the side may be something else.
        val placed = out.filterNotNull().map { it.first.line }.filter { l -> anchors.none { it.line === l } }
        if (placed.size >= 2) {
            val left = placed.map { it.left }.sorted()[placed.size / 2]; val right = placed.map { it.right }.sorted()[placed.size / 2]
            for (i in 0 until n) out[i]?.let { (x, _) -> if (x.line in placed && minOf(abs(x.line.left - left), abs(x.line.right - right)) > 6 * h) out[i] = x to true }
        }
        return out.map { m -> m?.let { it.first.value to it.second } }
    }
}

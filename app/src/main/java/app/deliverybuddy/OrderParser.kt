package app.deliverybuddy

import kotlin.math.abs
import kotlin.math.hypot

/** One line of text found in the photo, with its box in (straightened) image pixels. */
data class TextLine(val text: String, val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val cy get() = (top + bottom) / 2
    val h get() = bottom - top
}

data class ScannedOrder(val address: String, val phone: String, val name: String, val time: ClockTime?, val note: String)

/**
 * Turns the text in a photo of a delivery screen into orders. Works on tables (one order per row)
 * and on cards (address, phone, and time stacked up). Every address starts an order, then phones,
 * times, and names are matched to it by position. Unsure matches get a note for the driver.
 */
object OrderParser {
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
    private val NOT_DUE = Regex("""placed|ordered|order time|received|elapsed|in at|created""", RegexOption.IGNORE_CASE)
    private val NAME = Regex("""^[A-Z][A-Za-z.'-]*(?:,?\s+[A-Z][A-Za-z.'-]*){0,3}$""")
    private val NOT_NAME = Regex(
        """\b(?:order|orders|deliver(?:y|ies|ed)?|phone|address|time|due|customer|name|driver|total|status|ready|paid|cash|card|credit|online|web|store|out|new|open|late|assigned|dispatch|call|map|cust|tip|catering|pending|route|promise|notes?|am|pm|pizza|burger|fries|salad|soup|turkey|ham|beef|club|chips|pickle|cookie|drink|combo|sub)\b""",
        RegexOption.IGNORE_CASE,
    )

    private class Hit<T>(val value: T, val line: TextLine, val score: Int = 0)

    fun parse(input: List<TextLine>): List<ScannedOrder> {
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
            a.replace(Regex("""\s+"""), " ")
        }

        val phoneFor = match(anchors, phones)
        val bestTimes = if (times.any { it.score > 0 }) times.filter { it.score > 0 } else times.filter { it.score == 0 }
        val timeFor = match(anchors, bestTimes)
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
            ScannedOrder(
                full[i], phoneFor[i]?.first ?: "", name, timeFor[i]?.first,
                if (unsure.isEmpty()) "" else "Not sure this ${unsure.joinToString(" and ")} goes with this address. Check it.",
            )
        }.distinctBy { it.address.lowercase() }
    }

    private fun isName(t: String) = t.length in 3..32 && NAME.matches(t) && !CITY_STATE.containsMatchIn(t) && !NOT_NAME.containsMatchIn(t)

    private fun sameRow(a: TextLine, b: TextLine) = abs(a.cy - b.cy) < 0.6f * maxOf(a.h, b.h)

    /** For each address: the matching value, and whether that match was a guess. */
    private fun <T> match(anchors: List<TextLine>, hits: List<Hit<T>>): List<Pair<T, Boolean>?> {
        val out = arrayOfNulls<Pair<T, Boolean>>(anchors.size)
        val free = hits.toMutableList()
        // 1. On the same row.
        anchors.forEachIndexed { i, a ->
            val rowMates = anchors.count { sameRow(it, a) }
            if (rowMates == 1) free.filter { sameRow(it.line, a) }.minByOrNull { abs(it.line.left - a.left) }?.let { out[i] = it.value to false; free -= it }
        }
        val open = anchors.indices.filter { out[it] == null }
        if (open.isEmpty() || free.isEmpty()) return out.toList()
        // 2. Stacked in one column with exactly one each: same order top to bottom.
        val oneColumn = open.all { i -> open.all { j -> i == j || !sameRow(anchors[i], anchors[j]) } }
        if (oneColumn && open.size == free.size) {
            open.zip(free.sortedBy { it.line.cy }).forEach { (i, h) -> out[i] = h.value to false }
            return out.toList()
        }
        // 3. Otherwise closest first, and say so.
        open.flatMap { i -> free.map { h -> Triple(i, h, hypot(h.line.left - anchors[i].left, (h.line.cy - anchors[i].cy) * 1.5f)) } }
            .sortedBy { it.third }
            .forEach { (i, h, d) -> if (out[i] == null && h in free && d < anchors[i].h * 14) { out[i] = h.value to true; free -= h } }
        return out.toList()
    }
}

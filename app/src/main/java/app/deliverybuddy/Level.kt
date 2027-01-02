package app.deliverybuddy

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot

/** Text as the reader found it: corners clockwise from the top left, in photo pixels. */
class RawText(val text: String, val x: FloatArray, val y: FloatArray, val words: List<RawText> = emptyList(), val sure: Float = 1f) {
    val cx = x.average(); val cy = y.average()
    val width = hypot(x[1] - x[0], y[1] - y[0]); val height = hypot(x[3] - x[0], y[3] - y[0])
    val slope get() = (y[1] - y[0] + y[2] - y[3]) / maxOf(1f, x[1] - x[0] + x[2] - x[3]).toDouble()
}

/**
 * Makes the rows of a tilted photo level. Seen at an angle, rows aren't parallel: they all run toward one far-off
 * point, so the tilt changes steadily from the top of the screen to the bottom. That's two numbers to find,
 * the tilt halfway down and how fast it changes. The reader's own angles are rough (it calls small ones zero), so they
 * only give a starting point. The best fit is where the most pieces of text line up in rows.
 */
object Level {
    fun level(raw: List<RawText>): List<TextLine> {
        if (raw.isEmpty()) return emptyList()
        val x0 = (raw.minOf { it.cx } + raw.maxOf { it.cx }) / 2; val y0 = (raw.minOf { it.cy } + raw.maxOf { it.cy }) / 2
        val size = raw.map { it.height }.sorted()[raw.size / 2].toDouble().coerceAtLeast(1.0)
        // Everything below is measured in text heights from the middle.
        val px = DoubleArray(raw.size) { (raw[it].cx - x0) / size }; val py = DoubleArray(raw.size) { (raw[it].cy - y0) / size }
        val (tilt, change) = fit(raw, px, py)

        fun flat(t: RawText): TextLine {
            val x = (t.cx - x0) / size; val y = (t.cy - y0) / size
            // The same correction up and down and sideways keeps the columns straight.
            val near = 1 + change * x; val cy = (y - tilt * x) / near * size + y0; val cx = (x + tilt * y) / near * size + x0
            val slope = tilt + change * (y - tilt * x) / near
            // A box drawn without an angle around tilted text is too tall by the amount the text climbs.
            val h = (if (t.slope == 0.0) maxOf(t.height * 0.6, t.height - abs(slope) * t.width) else t.height.toDouble()) / near; val w = t.width / near
            return TextLine(t.text, (cx - w / 2).toFloat(), (cy - h / 2).toFloat(), (cx + w / 2).toFloat(), (cy + h / 2).toFloat(), t.words.map(::flat), t.sure)
        }
        return raw.map(::flat)
    }

    private fun fit(raw: List<RawText>, px: DoubleArray, py: DoubleArray): Pair<Double, Double> {
        // Long lines have trustworthy angles, unless it's the reader's "zero", which only means small.
        val long = raw.indices.filter { raw[it].width > 6 * raw[it].height }.ifEmpty { raw.indices.toList() }
        val slopes = DoubleArray(long.size) { raw[long[it]].slope }
        val some = slopes.filter { it != 0.0 }.ifEmpty { listOf(0.0) }.sorted()
        val start = if (some.size * 3 >= long.size) some[some.size / 2] else 0.0
        if (raw.size < 4) return start to 0.0
        val heading = BooleanArray(raw.size) { Board.isHeading(raw[it].text) }

        val rows = DoubleArray(raw.size); val order = raw.indices.toMutableList()
        fun score(t: Double, c: Double, tight: Double): Double {
            for (i in rows.indices) { val d = 1 + c * px[i]; if (d < 0.5) return -1.0; rows[i] = (py[i] - t * px[i]) / d }
            order.sortBy { rows[it] }
            var s = 0.0
            for (i in order.indices) { var j = i + 1; val a = order[i]
                while (j < order.size) {
                    val b = order[j]; val gap = (rows[b] - rows[a]) / tight
                    if (gap > 3) break
                    // Text far apart says more about the tilt than neighbors do. Column headings are known to share a row.
                    val far = abs(px[a] - px[b])
                    if (far > 3) s += minOf(far, 30.0) * exp(-gap * gap) * if (heading[a] && heading[b]) 4 else 1
                    j++
                }
            }
            var off = 0.0
            for (k in long.indices) { val miss = (t + c * rows[long[k]] - slopes[k]) / (if (slopes[k] == 0.0) 0.035 else 0.01); off += minOf(miss * miss, 9.0) }
            return s * (1 - 0.1 * off / long.size)
        }
        var t = start; var c = 0.0
        // A wide look first, then closer and closer. Being a whole row off at the far side must lose to the right answer.
        for ((reach, reachC, steps, tight) in listOf(Step(0.09, 0.0045, 20, 0.45), Step(0.006, 0.0003, 6, 0.3), Step(0.0015, 0.0001, 5, 0.15))) {
            val t1 = t; val c1 = c; var best = -1.0
            for (i in -steps..steps) for (j in -steps..steps) {
                val tt = t1 + reach * i / steps; val cc = c1 + reachC * j / steps
                // Ties, as when nothing lines up, go to the plainest answer.
                val s = score(tt, cc, tight) * (1 - 0.02 * abs(cc) / 0.0045) - 1e-6 * (abs(tt - t1) + abs(cc - c1))
                if (s > best) { best = s; t = tt; c = cc }
            }
            if (best <= 0.0) { t = t1; c = c1 }
        }
        return t to c
    }

    private data class Step(val reach: Double, val reachC: Double, val steps: Int, val tight: Double)
}

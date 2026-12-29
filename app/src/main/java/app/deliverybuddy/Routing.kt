package app.deliverybuddy

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

const val METERS_PER_MILE = 1609.344
const val REAL_TIMES = "Real drive times"

fun meters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val h = sin(Math.toRadians(lat2 - lat1) / 2).pow(2) +
        cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(Math.toRadians(lon2 - lon1) / 2).pow(2)
    return 2 * 6_371_000.0 * asin(sqrt(h))
}

/** Drive seconds between every pair of places, and where the numbers came from. */
class DriveTimes(val seconds: Array<DoubleArray>, val source: String)

object DriveTimeSource {
    /** Straight line plus 30% for turns, at 25 mph. */
    fun estimate(p: List<Place>, note: String = "Rough drive times") = DriveTimes(
        Array(p.size) { i -> DoubleArray(p.size) { j -> meters(p[i].lat, p[i].lon, p[j].lat, p[j].lon) * 1.3 / 11.2 } }, note,
    )

    suspend fun get(p: List<Place>, orsKey: String): DriveTimes {
        if (orsKey.isBlank()) return estimate(p)
        return try {
            openRouteService(p, orsKey.trim())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            estimate(p, "Rough drive times (map service: ${e.message ?: "no answer"})")
        }
    }

    private suspend fun openRouteService(p: List<Place>, key: String) = withContext(Dispatchers.IO) {
        val body = JSONObject()
            .put("locations", JSONArray(p.map { JSONArray(listOf(it.lon, it.lat)) }))
            .put("metrics", JSONArray(listOf("duration"))).toString()
        val c = URL(BuildConfig.MATRIX_URL).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 8_000; c.readTimeout = 12_000
            c.setRequestProperty("Authorization", key)
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            c.outputStream.use { it.write(body.toByteArray()) }
            when (val code = c.responseCode) {
                200 -> Unit
                401, 403 -> error("key not accepted or daily limit reached")
                429 -> error("too many requests")
                else -> error("error $code")
            }
            val rows = JSONObject(c.inputStream.bufferedReader().use { it.readText() }).getJSONArray("durations")
            DriveTimes(Array(p.size) { i -> DoubleArray(p.size) { j -> rows.getJSONArray(i).let { r -> if (r.isNull(j)) 1e7 else r.getDouble(j) } } }, REAL_TIMES)
        } finally {
            c.disconnect()
        }
    }
}

/**
 * Picks the visiting order. Node 0 is the start and the last node is the end.
 * Being on time comes first, and total drive time second.
 */
object DeliveryOrder {
    private const val EXACT_LIMIT = 9

    /** [due] is seconds from now for each stop (index 0 is node 1), or null for "whenever". */
    fun best(seconds: Array<DoubleArray>, due: List<Double?>, perStop: Double): List<Int> {
        val n = seconds.size
        val m = n - 2
        require(due.size == m)
        val shortest = RouteOptimizer().optimize(seconds).subList(1, n - 1)
        if (m < 2 || due.all { it == null }) return shortest

        fun cost(o: List<Int>) = score(seconds, due, perStop, o)
        var best = shortest
        var bestCost = cost(best)
        fun offer(o: List<Int>): Boolean { val c = cost(o); return if (c < bestCost - 1e-6) { best = o.toList(); bestCost = c; true } else false }
        offer((1..m).sortedBy { due[it - 1] ?: Double.MAX_VALUE })

        if (m <= EXACT_LIMIT) {
            val o = (1..m).toMutableList()
            fun go(k: Int) {
                if (k == m) { offer(o); return }
                for (i in k until m) { java.util.Collections.swap(o, k, i); go(k + 1); java.util.Collections.swap(o, k, i) }
            }
            go(0)
        } else {
            do {
                var better = false
                for (i in 0 until m) for (j in 0 until m) if (i != j) {
                    val o = best.toMutableList(); o.add(j, o.removeAt(i))
                    if (offer(o)) better = true
                    if (i < j && offer(best.toMutableList().also { it.subList(i, j + 1).reverse() })) better = true
                }
            } while (better)
        }
        return best
    }

    /** Seconds from now that each stop in [order] is reached. */
    fun arrivals(seconds: Array<DoubleArray>, perStop: Double, order: List<Int>): List<Double> {
        var t = 0.0
        var at = 0
        return order.map { t += seconds[at][it]; at = it; val a = t; t += perStop; a }
    }

    private fun score(s: Array<DoubleArray>, due: List<Double?>, perStop: Double, order: List<Int>): Double {
        var t = 0.0; var drive = 0.0; var late = 0.0; var at = 0
        for (k in order) {
            val d = s[at][k]; t += d; drive += d; at = k
            due[k - 1]?.let { if (t > it) late += t - it }
            t += perStop
        }
        return late * 1000 + drive + s[at][s.size - 1]
    }
}

object MapsLinks {
    /** Google Maps takes 9 in-between stops plus a destination. */
    const val PER_LINK = 10

    /** No start point in the link, so that Maps begins turn-by-turn from where the phone is. */
    fun link(part: List<Place>): String =
        "https://www.google.com/maps/dir/?api=1&travelmode=driving&dir_action=navigate&destination=${enc(part.last())}" +
            if (part.size > 1) "&waypoints=" + part.dropLast(1).joinToString("%7C") { enc(it) } else ""

    private fun enc(p: Place) = java.net.URLEncoder.encode(p.label, "UTF-8")
}

/** Decides, from the phone's position, which stops were visited and which reminders are due. */
object Approach {
    const val ARRIVED = 150.0
    private const val NEARBY = 400.0
    private const val BESIDE = 250.0

    class Result(val visited: Set<Long>, val fire: List<Long>)

    /**
     * Only the next stop's reminder goes off by distance, so driving past stop 5 on the way to
     * stop 1 doesn't ask for a call. Stopping right beside a later stop still does.
     * [closest] remembers the nearest the driver got to each stop and is updated here.
     */
    fun step(stops: List<Stop>, closest: MutableMap<Long, Double>, speed: Double, distance: (Stop) -> Double): Result {
        val visited = stops.filter { it.visited }.map { it.id }.toMutableSet()
        val fire = mutableListOf<Long>()
        while (true) {
            val next = stops.firstOrNull { it.id !in visited } ?: break
            val d = distance(next)
            val c = minOf(closest[next.id] ?: Double.MAX_VALUE, d)
            closest[next.id] = c
            if (wants(next) && d <= next.miles * METERS_PER_MILE) fire += next.id
            if (d <= ARRIVED || (c <= NEARBY && d >= c + 300)) visited += next.id else break
        }
        stops.filter { wants(it) && it.id !in fire && distance(it) <= BESIDE && speed < 4 }.forEach { fire += it.id }
        return Result(visited, fire)
    }

    /** The stop the driver is parked at, done or not. Only the closest counts, since others can be just around the corner. */
    fun stoppedAt(stops: List<Stop>, distance: (Stop) -> Double): Set<Long> =
        setOfNotNull(stops.minByOrNull(distance)?.takeIf { distance(it) <= ARRIVED }?.id)

    /** Delivered stops the driver has driven away from. Until then the card stays, in case the call hasn't been made. */
    fun leftBehind(stops: List<Stop>, closest: Map<Long, Double>, distance: (Stop) -> Double): List<Stop> =
        stops.filter { it.visited && (closest[it.id] ?: Double.MAX_VALUE) <= ARRIVED && distance(it) > BESIDE }

    /** Timed reminders count too, so getting there early doesn't mean the call comes too late. */
    private fun wants(s: Stop) = s.usesMiles && !s.reminded && !s.visited
}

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
    /** Stops this close to each other can both be in reach at once, so being in reach of the second proves nothing. */
    private const val NEIGHBORS = 2 * ARRIVED
    /** The same address or building, give or take a map pin. */
    private const val SAME_SPOT = 40.0
    /** This far away, a neighbor that was in reach is behind the driver, even with a detour around the block. */
    private const val WELL_AWAY = 800.0
    private const val CLEARLY_NEARER = 25.0
    private const val PARKED_MS = 60_000L

    class Result(val visited: Set<Long>, val fire: List<Long>)

    /** What's remembered between positions. */
    class Trail {
        /** The nearest the driver got to each stop. */
        val closest = HashMap<Long, Double>()
        internal val hereSince = HashMap<Long, Long>()
        internal val nearerSince = HashMap<Long, Long>()
        internal var open = -1
    }

    private fun apart(a: Stop, b: Stop) = if (a.lat != null && a.lon != null && b.lat != null && b.lon != null) meters(a.lat, a.lon, b.lat, b.lon) else Double.MAX_VALUE

    /**
     * Only the next stop's reminder goes off by distance, so driving past stop 5 on the way to
     * stop 1 doesn't ask for a call. Stopping right beside a later stop still does.
     *
     * Getting to a stop marks it done, but not the one next door: that takes parking nearer to it, staying long enough
     * for another delivery at the same address ([doorMs]), or driving well away. The first [open] stops are in the parts
     * started so far. One next door in a later part is left for the driver to mark, or it would drop out of that part's route.
     */
    fun step(stops: List<Stop>, trail: Trail, speed: Double, now: Long = 0, doorMs: Long = 180_000, open: Int = stops.size, distance: (Stop) -> Double): Result {
        val visited = stops.filter { it.visited }.map { it.id }.toMutableSet()
        val fire = mutableListOf<Long>()
        val closest = trail.closest
        if (trail.open != open) { // a new part: what happened before it doesn't count toward its stops
            trail.open = open
            stops.filter { it.id !in visited }.forEach { closest -= it.id; trail.hereSince -= it.id; trail.nearerSince -= it.id }
        }
        fun near(s: Stop) = stops.filter { it.id in visited && it.id != s.id && apart(it, s) <= NEIGHBORS }
        var passedOne = false // looking beyond a neighbor the driver has left but that isn't settled yet
        for ((i, s) in stops.withIndex()) {
            if (s.id in visited) continue
            val d = distance(s)
            val c = minOf(closest[s.id] ?: Double.MAX_VALUE, d)
            closest[s.id] = c
            if (wants(s) && d <= s.miles * METERS_PER_MILE) fire += s.id
            val others = near(s)
            if (others.isEmpty()) {
                val left = c <= NEARBY && d >= c + 300
                if (if (passedOne) d <= ARRIVED && speed < 2 else d <= ARRIVED || (left && i < open)) {
                    visited += s.id
                    if (passedOne) stops.take(minOf(i, open)).forEach { if (it.id !in visited) visited += it.id }
                } else if (left && i >= open) passedOne = true
                else break
            } else {
                val here = d <= ARRIVED
                if (here) trail.hereSince.putIfAbsent(s.id, now) else if (d > BESIDE) trail.hereSince -= s.id
                if (!here || others.any { distance(it) - d < CLEARLY_NEARER }) trail.nearerSince -= s.id
                else if (speed < 2) trail.nearerSince.putIfAbsent(s.id, now)
                val parked = trail.nearerSince[s.id]?.let { now - it >= PARKED_MS } == true
                val stayed = others.any { apart(it, s) <= SAME_SPOT } && here && now - trail.hereSince.getValue(s.id) >= doorMs
                if (i < open && (parked || stayed || (c <= ARRIVED && d >= WELL_AWAY))) visited += s.id
                else if (c <= ARRIVED && d > BESIDE) passedOne = true
                else {
                    // More neighbors in a row: remember that they were in reach, so they don't get stuck later.
                    for (n in stops.drop(i + 1)) { if (n.id in visited) continue; if (near(n).isEmpty()) break; closest[n.id] = minOf(closest[n.id] ?: Double.MAX_VALUE, distance(n)) }
                    break
                }
            }
        }
        stops.filter { wants(it) && it.id !in fire && distance(it) <= BESIDE && speed < 4 }.forEach { fire += it.id }
        return Result(visited, fire)
    }

    /**
     * The stop the driver is parked at, done or not. Only the closest counts, since others can be just around the corner,
     * along with any at the same address. One next door to a finished stop has to wait until [step] is sure.
     */
    fun stoppedAt(stops: List<Stop>, distance: (Stop) -> Double): Set<Long> {
        val at = stops.minByOrNull(distance)?.takeIf { distance(it) <= ARRIVED } ?: return emptySet()
        if (!at.visited && stops.any { it.visited && apart(it, at) <= NEIGHBORS && apart(it, at) > SAME_SPOT }) return emptySet()
        return stops.filter { it.id == at.id || apart(it, at) <= SAME_SPOT }.map { it.id }.toSet()
    }

    /** Delivered stops the driver has driven away from. Until then the card stays, in case the call hasn't been made. */
    fun leftBehind(stops: List<Stop>, closest: Map<Long, Double>, distance: (Stop) -> Double): List<Stop> =
        stops.filter { it.visited && (closest[it.id] ?: Double.MAX_VALUE) <= ARRIVED && distance(it) > BESIDE }

    /** Timed reminders count too, so getting there early doesn't mean the call comes too late. */
    private fun wants(s: Stop) = s.usesMiles && !s.reminded && !s.visited
}

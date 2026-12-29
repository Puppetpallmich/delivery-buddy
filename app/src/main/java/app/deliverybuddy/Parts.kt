package app.deliverybuddy

import android.content.Context

/** One Google Maps link's worth of the run. The split is fixed when the run starts, so part 2 stays part 2. */
class Part(val number: Int, val of: Int, val stops: List<Stop>, val endsAtStore: Boolean) {
    val left get() = stops.filterNot { it.visited }
    val label get() = if (of == 1) "Open Google Maps" else "Open Google Maps, part $number of $of"
}

/** Time to move on from [finished] to [next]. */
class NextPart(val finished: Part, val next: Part, val level: Int, val stopsLeft: Int, val notDone: List<Stop>) {
    val title get() = "End of part ${finished.number} of ${finished.of}"
    val text get() = when (stopsLeft) {
        0 -> "No more deliveries. The next part takes you back to the store."
        1 -> "1 stop left in the next part."
        else -> if (next.number == next.of) "$stopsLeft stops left in the next part." else "$stopsLeft stops left in ${next.of - finished.number} parts."
    }
    /** Maps asks this for a few seconds if it's still giving directions, and stays on the old route if nobody answers. */
    val mapsTip get() = MAPS_TIP
    val warning get() = if (notDone.isEmpty()) "" else "Not marked done yet: " + notDone.take(3).joinToString { it.title } + if (notDone.size > 3) " and ${notDone.size - 3} more" else ""
}

const val MAPS_TIP = "If Google Maps asks \"Exit navigation?\", tap Yes right away. If you miss it, open the next part from Delivery Buddy."

object Parts {
    fun of(d: Data): List<Part> {
        val run = d.run ?: return emptyList()
        val total = d.stops.size + if (run.returnToStore) 1 else 0
        val n = (total + MapsLinks.PER_LINK - 1) / MapsLinks.PER_LINK
        return (0 until n).map { i ->
            Part(i + 1, n, d.stops.drop(i * MapsLinks.PER_LINK).take(MapsLinks.PER_LINK), run.returnToStore && i == n - 1)
        }
    }

    /** Stops before part [number] that aren't marked done. */
    fun notDoneBefore(d: Data, number: Int) = of(d).filter { it.number < number }.flatMap { it.left }

    /**
     * The popup that's due, if any. It comes when a part's last stop is done, or when the driver has stopped there
     * ([at]) with earlier stops still open. Each happens once per part, and never for the final part.
     */
    fun due(d: Data, at: Set<Long> = emptySet()): NextPart? {
        val run = d.run ?: return null
        val parts = of(d)
        return parts.dropLast(1).mapNotNull { p ->
            val last = p.stops.last()
            val level = if (last.visited) 2 * p.number else if (last.id in at) 2 * p.number - 1 else return@mapNotNull null
            val next = parts[p.number]
            if (level <= run.prompted) null else NextPart(p, next, level, parts.drop(p.number).sumOf { it.left.size }, notDoneBefore(d, next.number))
        }.lastOrNull()
    }

    fun link(d: Data, part: Part, store: Place?): String? {
        val places = part.left.map { Place(it.found, it.lat ?: 0.0, it.lon ?: 0.0) } + listOfNotNull(store.takeIf { part.endsAtStore })
        return if (places.isEmpty()) null else MapsLinks.link(places)
    }

    /** Shows the popup if it's time. Call after stops change or the phone moves. */
    fun check(ctx: Context, at: Set<Long> = emptySet()) {
        val n = due(Repo.data.value, at) ?: return
        moveTo(n.level)
        // Old call cards would push this one off the screen. The stop the driver is at keeps its card, and so do later parts.
        val old = of(Repo.data.value).take(n.finished.number).flatMap { it.stops }.filter { it.visited }
        Reminders.done(ctx, old - n.finished.stops.last())
        val onScreen = Popup.showNextPart(ctx.applicationContext, n)
        Notes.nextPart(ctx, n, loud = !onScreen)
    }

    /** Opens Google Maps with part [number]. Earlier stops should be settled first. */
    fun start(ctx: Context, number: Int) {
        val d = Repo.data.value
        val part = of(d).getOrNull(number - 1) ?: return
        moveTo(2 * (number - 1))
        Repo.update { x -> x.copy(run = x.run?.let { it.copy(part = maxOf(it.part, number)) }) }
        Popup.closeNextPart(); Notes.cancelNextPart(ctx)
        link(d, part, Repo.settings.value.storePlace)?.let { openMaps(ctx, it) }
    }

    fun markDoneBefore(ctx: Context, number: Int) {
        val stops = notDoneBefore(Repo.data.value, number)
        val ids = stops.map { it.id }.toSet()
        Reminders.done(ctx, stops)
        Repo.update { d -> d.copy(stops = d.stops.map { if (it.id in ids) it.copy(visited = true) else it }) }
    }

    private fun moveTo(level: Int) = Repo.update { d -> d.copy(run = d.run?.let { it.copy(prompted = maxOf(it.prompted, level)) }) }
}

package app.deliverybuddy

import org.junit.Assert.*
import org.junit.Test

/** Drives made-up streets. Positions are meters along a straight road. */
class NeighborsTest {
    private val perMeter = 1 / 111_194.9
    private fun stop(id: Int, at: Int) = Stop(id.toLong(), "$id Main St", lat = 45 + at * perMeter, lon = -93.0)

    private inner class Drive(vararg at: Int, var open: Int = 99) {
        var stops = at.mapIndexed { i, m -> stop(i + 1, m) }
        val trail = Approach.Trail()
        var now = 0L
        val calls = mutableListOf<Int>()
        val done get() = stops.filter { it.visited }.map { it.id.toInt() }
        private var pos = -3000

        fun fix(m: Int, speed: Double) {
            pos = m; now += 4000
            val r = Approach.step(stops, trail, speed, now, 180_000, open) { Math.abs((it.lat!! - 45) / perMeter - m) }
            calls += r.fire.map { it.toInt() }
            stops = stops.map { it.copy(visited = it.id in r.visited, reminded = it.reminded || it.id in r.fire) }
        }
        fun to(m: Int): Drive { val dir = if (m > pos) 48 else -48; while (Math.abs(m - pos) > 48) fix(pos + dir, 12.0); fix(m, 0.0); return this }
        fun wait(seconds: Int): Drive { repeat(seconds / 4) { fix(pos, 0.0) }; return this }
        fun mark(id: Int) { stops = stops.map { if (it.id == id.toLong()) it.copy(visited = true) else it } }
    }

    @Test fun nextDoorIsNotDoneOnArrival() {
        for (gap in listOf(30, 60, 100, 149, 200, 290)) {
            val d = Drive(0, gap, 5000)
            d.to(0).wait(120)
            assertEquals("gap $gap", listOf(1), d.done); assertEquals("gap $gap", listOf(1, 2), d.calls)
        }
    }
    @Test fun aSlowFirstDeliveryDoesNotFinishTheNextDoorOne() { assertEquals(listOf(1), Drive(0, 100, 5000).to(0).wait(900).done) }

    @Test fun movingUpToTheNextDoorOneCounts() {
        for (gap in listOf(60, 100, 200, 290)) {
            val d = Drive(0, gap, 5000)
            d.to(0).wait(180).to(gap); assertEquals("gap $gap", listOf(1), d.done)
            d.wait(64); assertEquals("gap $gap", listOf(1, 2), d.done)
        }
    }
    @Test fun aRedLightBesideTheSecondOnTheWayToTheFirst() { assertEquals(listOf(1), Drive(0, -100, 5000).to(-100).wait(40).to(0).wait(120).done) }

    @Test fun twoOrdersAtOneAddress() {
        val d = Drive(0, 0, 0, 5000)
        d.to(0).wait(120); assertEquals(listOf(1), d.done); assertEquals(setOf(1, 2, 3), d.calls.toSet())
        d.wait(80); assertEquals(listOf(1, 2), d.done)
        d.wait(200); assertEquals(listOf(1, 2, 3), d.done)
    }

    @Test fun nothingStaysStuckAfterDrivingOff() {
        for (at in listOf(intArrayOf(0, 100, 5000), intArrayOf(0, 0, 0, 5000), intArrayOf(0, 80, 160, 5000), intArrayOf(0, 100, 1000))) {
            val d = Drive(*at); d.to(0).wait(60).to(at.last())
            assertEquals(at.toList().toString(), at.indices.map { it + 1 }, d.done); assertEquals(at.indices.map { it + 1 }, d.calls)
        }
    }
    /** The third stop is close enough that its call is due before the second counts as left behind. */
    @Test fun theStopAfterStillGetsItsCallInTime() {
        val d = Drive(0, 100, 1100); d.to(0).wait(60).to(400)
        assertEquals(listOf(1), d.done); assertEquals(listOf(1, 2, 3), d.calls)
    }
    @Test fun goingAroundTheBlockIsNotLeaving() {
        val d = Drive(0, 150, 5000); d.to(0).wait(60).to(-450).to(150); assertEquals(listOf(1), d.done)
        d.wait(64); assertEquals(listOf(1, 2), d.done)
    }
    @Test fun markDoneMovesOn() {
        val d = Drive(0, 100, 900); d.to(0).wait(8); d.mark(2); d.to(200); assertEquals(listOf(1, 2), d.done); assertTrue(3 in d.calls)
    }
    @Test fun finalStopNextDoor() {
        val d = Drive(-5000, 0, 100); d.to(-5000).to(0).wait(60); assertEquals(listOf(1, 2), d.done)
        d.to(100).wait(64); assertEquals(listOf(1, 2, 3), d.done)
        assertEquals(listOf(1, 2), Drive(0, 100).to(0).wait(40).to(3000).done)
    }

    @Test fun firstStopOfTheNextPartIsNeverDroppedFromIt() {
        for (gap in listOf(0, 100, 200, 350)) for (leave in listOf(false, true)) {
            val d = Drive(0, gap, 3000, open = 1)
            d.to(0).wait(600); if (leave) d.to(-1500)
            assertEquals("gap $gap", listOf(1), d.done); assertTrue(2 in d.calls)
            d.open = 3; d.wait(8); assertEquals("gap $gap, part started", listOf(1), d.done)
            d.to(gap).wait(200); assertEquals("gap $gap", listOf(1, 2), d.done)
        }
    }
    /** The driver carries on without tapping "Start next part": later calls still come, and only the unsure stop stays open. */
    @Test fun carryingOnWithoutStartingThePart() {
        val d = Drive(0, 100, 3000, 6000, open = 1); d.to(0).wait(60).to(3000).wait(8).to(6000)
        assertEquals(listOf(1, 3, 4), d.done); assertEquals(listOf(1, 2, 3, 4), d.calls)
    }

    @Test fun partPopupWhenParked() {
        val s = listOf(stop(1, 0).copy(visited = true), stop(2, 100), stop(3, 0))
        fun at(m: Int) = Approach.stoppedAt(s) { Math.abs((it.lat!! - 45) / perMeter - m) }
        assertEquals(setOf(1L, 3L), at(0))       // both orders at that address
        assertEquals(emptySet<Long>(), at(100))  // next door: wait until it's sure
    }
}

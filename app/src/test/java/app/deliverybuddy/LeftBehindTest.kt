package app.deliverybuddy

import org.junit.Assert.assertEquals
import org.junit.Test

class LeftBehindTest {
    @Test fun cardsGoOnceTheDriverLeavesADeliveredStop() {
        val stops = listOf(Stop(1, visited = true), Stop(2, visited = true), Stop(3, visited = true), Stop(4))
        // 1: delivered and left. 2: still parked there. 3: only driven past. 4: not done.
        val closest = mapOf(1L to 20.0, 2L to 20.0, 3L to 390.0, 4L to 100.0)
        val now = mapOf(1L to 600.0, 2L to 60.0, 3L to 700.0, 4L to 600.0)
        assertEquals(listOf(1L), Approach.leftBehind(stops, closest) { now[it.id]!! }.map { it.id })
    }
}

package jp.weatherflow.japan

import org.junit.Assert.*
import org.junit.Test

class DisplayRulesTest {
    @Test fun naganoRadarUsesCenteredValidTiles() {
        val win = windowFor(Position(36.65, 138.18))
        assertTrue(win.x in 0..1022)
        assertTrue(win.y in 0..1022)
        assertTrue(win.dotX in 0.25f..0.75f)
        assertTrue(win.dotY in 0.25f..0.75f)
    }
    @Test fun worldBoundariesNeverRequestInvalidNeighbors() {
        listOf(Position(90.0,180.0), Position(-90.0,-180.0)).forEach {
            val w = windowFor(it)
            assertTrue(w.x in 0..1022 && w.y in 0..1022)
            assertTrue(w.dotX in 0f..1f && w.dotY in 0f..1f)
        }
    }
    @Test fun nowcastUtcIsFormattedInJapanTime() {
        assertEquals("12/17 00:05", radarTime("20261216150500"))
    }
}

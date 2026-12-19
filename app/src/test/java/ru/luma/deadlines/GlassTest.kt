package ru.luma.deadlines

import org.junit.Assert.assertEquals
import org.junit.Test

class GlassTest {
    @Test fun activePrioritiesKeepDistinctOriginalColors() {
        assertEquals(Glass.HIGH_PRIORITY, cardGlass(1, false, false, false))
        assertEquals(Glass.CARD, cardGlass(0, false, false, false))
        assertEquals(Glass.LOW_PRIORITY, cardGlass(-1, false, false, false))
    }
    @Test fun completedDeletedAndSelectedPreserveTheirPreviousTones() {
        for (priority in -1..1) {
            assertEquals(Glass.CARD, cardGlass(priority, true, false, false))
            assertEquals(Glass.CARD, cardGlass(priority, false, true, false))
            assertEquals(Glass.SELECTED, cardGlass(priority, false, false, true))
        }
    }
}

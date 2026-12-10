package net.johnceo.sparklingmutuals.contest

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class MiriaContestFilterTest {
    @Test fun `HUD accepts a correction without lowering ticket evidence`() {
        ContestTracker.selectScope(null)
        try {
            org.junit.jupiter.api.Assertions.assertTrue(ContestTracker.observeScore("RARE", 4000))
            org.junit.jupiter.api.Assertions.assertFalse(ContestTracker.observeScore("UNCOMMON", 384))
            assertEquals(384, ContestTracker.hudPoints())
            assertEquals(4000, ContestTracker.currentPoints())
            org.junit.jupiter.api.Assertions.assertFalse(ContestTracker.isComplete())
            assertEquals("UNCOMMON", ContestTracker.hudTier())
            org.junit.jupiter.api.Assertions.assertFalse(ContestTracker.observeScore("UNCOMMON", 400))
        } finally {
            ContestTracker.selectScope("miria-test-reset")
            ContestTracker.selectScope(null)
        }
    }
    @Test fun `score reads the Miria section from tab`() {
        assertEquals("UNCOMMON" to 297, ContestTracker.scoreFrom(listOf(
            "Skills:", "Hunting 50: MAX", "§eMiria’s Contest:", "  §aUNCOMMON with 297", "Rare requires +703"
        )))
        assertEquals(null, ContestTracker.scoreFrom(listOf("Miria’s Contest:", "RARE with —", "Agatha’s Contest:", "RARE with 1000")))
    }
    @Test fun `Miria rows exclude Agatha when both are visible`() {
        assertEquals(listOf("UNCOMMON: 400", "Time Left: 4:00"), MiriaContestFilter.miriaLines(listOf(
            "Agatha's Contest", "RARE: 1000", "Time Left: 8:00", "§aMiria’s Contest:", "§bUNCOMMON: 400", "Time Left: 4:00")))
        assertEquals(emptyList<String>(), MiriaContestFilter.miriaLines(listOf("Agatha's Contest", "UNCOMMON: 400")))
    }
    @Test fun `truncated Miria section stops at another contest header`() {
        assertEquals(listOf("Time Left: 4:00"), MiriaContestFilter.miriaLines(listOf("Miria's Contest", "Time Left: 4:00", "Agatha's Contest", "RARE: 1000")))
    }
}

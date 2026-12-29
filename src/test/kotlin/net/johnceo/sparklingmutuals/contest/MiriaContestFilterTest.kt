package net.johnceo.sparklingmutuals.contest

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class MiriaContestFilterTest {
    @Test fun `corrected score updates HUD and qualifies for the basic ticket`() {
        ContestTracker.selectScope(null)
        try {
            org.junit.jupiter.api.Assertions.assertTrue(ContestTracker.observeScore("RARE", 4000))
            org.junit.jupiter.api.Assertions.assertFalse(ContestTracker.observeScore("UNCOMMON", 384))
            assertEquals(384, ContestTracker.hudPoints())
            assertEquals(4000, ContestTracker.currentPoints())
            org.junit.jupiter.api.Assertions.assertFalse(ContestTracker.isComplete())
            assertEquals("UNCOMMON", ContestTracker.hudTier())
            org.junit.jupiter.api.Assertions.assertFalse(ContestTracker.currentScoreQualifies(false, 9))
            org.junit.jupiter.api.Assertions.assertTrue(ContestTracker.currentScoreQualifies(false, 10))
            org.junit.jupiter.api.Assertions.assertFalse(ContestTracker.currentScoreQualifies(true, 10))
            org.junit.jupiter.api.Assertions.assertFalse(ContestTracker.observeScore("UNCOMMON", 272))
            org.junit.jupiter.api.Assertions.assertTrue(ContestTracker.currentScoreQualifies(false, 10))
            assertEquals(272, ContestTracker.hudPoints())
            org.junit.jupiter.api.Assertions.assertFalse(ContestTracker.observeScore("UNCOMMON", 400))
        } finally {
            ContestTracker.selectScope("miria-test-reset")
            ContestTracker.selectScope(null)
        }
    }
    @Test fun `new window rejects the previous score until a fresh observation arrives`() {
        ContestTracker.selectScope("miria-rollover-test")
        try {
            val newStart = java.time.LocalDateTime.of(2026, 12, 10, 13, 55)
            ContestTracker.rollWindow(newStart.minusSeconds(31))
            ContestTracker.observeScore("UNCOMMON", 557)
            ContestTracker.rollWindow(newStart)
            assertEquals(0, ContestTracker.hudPoints())
            assertEquals(null, ContestTracker.freshScoreFrom(listOf(
                "Miria's Contest 19m59s", "UNCOMMON with 557")))
            assertEquals(null, ContestTracker.freshScoreFrom(listOf(
                "Miria's Contest:", "UNCOMMON with 557")))
            assertEquals("COMMON" to 0, ContestTracker.freshScoreFrom(listOf(
                "Miria's Contest:", "COMMON with 0")))
            val fresh = ContestTracker.freshScoreFrom(listOf("Miria's Contest:", "COMMON with 71"))!!
            ContestTracker.observeScore(fresh.first, fresh.second)
            assertEquals(71, ContestTracker.hudPoints())
            assertEquals("UNCOMMON" to 557, ContestTracker.freshScoreFrom(listOf(
                "Miria's Contest:", "UNCOMMON with 557")))
        } finally {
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

package net.johnceo.sparklingmutuals.safari.resources

import net.johnceo.sparklingmutuals.config.WithOptionalSparklingChecks
import net.johnceo.sparklingmutuals.safari.SafariBiome
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class SafariFloorDropsTest {
    @Test fun `starting coin immediately hides remaining coins in Unique`() {
        val state = FloorDropState()
        val party = net.johnceo.sparklingmutuals.safari.PartySparklingState()
        val mode = net.johnceo.sparklingmutuals.safari.SafariMode.UNIQUE
        assertTrue(state.needed(FloorDropType.COIN, mode, party))
        assertFalse(state.needed(FloorDropType.COIN, mode, party, gimmiegoldCaptured = true))
        state.startingGrant(FloorDropType.COIN)
        assertFalse(state.needed(FloorDropType.COIN, mode, party))
        state.reset()
        assertTrue(state.needed(FloorDropType.COIN, mode, party))
    }

    @WithOptionalSparklingChecks
    @Test fun `unique coin markers stop after one pickup only when everyone has Gimmiegold`() {
        val state = FloorDropState()
        val party = net.johnceo.sparklingmutuals.safari.PartySparklingState()
        val mode = net.johnceo.sparklingmutuals.safari.SafariMode.UNIQUE
        val roster = setOf("a", "b")
        party.select(roster)
        assertTrue(party.accept(roster, roster.associateWith { setOf("Gimmiegold") }))
        assertTrue(state.needed(FloorDropType.COIN, mode, party))
        state.record("FLOOR DROP! Shining Coin", SafariBiome.HAUNTED)
        assertFalse(state.needed(FloorDropType.COIN, mode, party))
        assertTrue(party.accept(roster, mapOf("a" to setOf("Gimmiegold"), "b" to emptySet())))
        assertTrue(state.needed(FloorDropType.COIN, mode, party))
        party.reset()
        assertTrue(state.needed(FloorDropType.COIN, mode, party))
    }

    @Test fun `cavern full clear waits for held gems while unique follows pickups`() {
        val state = FloorDropState()
        state.visit(SafariBiome.CAVERN)
        assertTrue(state.enabled(SafariBiome.CAVERN, false, true))
        state.record("FLOOR DROP! Purple Gem", SafariBiome.CAVERN)
        state.record("FLOOR DROP! Purple Gem", SafariBiome.CAVERN)
        state.record("FLOOR DROP! Lime Gem", SafariBiome.CAVERN)
        assertTrue(state.enabled(SafariBiome.CAVERN, true, true))
        state.record("FLOOR DROP! Orange Gem", SafariBiome.CAVERN)
        assertTrue(state.enabled(SafariBiome.CAVERN, true, true))
        assertFalse(state.enabled(SafariBiome.CAVERN, false, true))
        state.inventory(listOf("Purple Gem" to 1, "Lime Gem" to 1, "Orange Gem" to 1))
        state.visit(null); state.visit(SafariBiome.CAVERN)
        assertFalse(state.enabled(SafariBiome.CAVERN, true, true))
        state.reset()
        assertTrue(state.enabled(SafariBiome.CAVERN, true, true))
    }
    @Test fun `icy unique runs hide drops immediately and full clears hide them after one pickaxe`() {
        val state = FloorDropState()
        state.visit(SafariBiome.ICY)
        assertFalse(state.enabled(SafariBiome.ICY, false, true))
        assertTrue(state.enabled(SafariBiome.ICY, true, true))
        state.record("FLOOR DROP! Icebreaker", SafariBiome.ICY)
        assertFalse(state.enabled(SafariBiome.ICY, true, true))
        state.record("FLOOR DROP! Icebreaker", SafariBiome.ICY)
        assertFalse(state.enabled(SafariBiome.ICY, true, true))
        assertFalse(state.enabled(SafariBiome.ICY, false, true))
    }
    @Test fun `forced choices last for the biome visit and then restore automatic rules`() {
        val state = FloorDropState()
        state.visit(SafariBiome.ICY)
        state.force(true)
        assertTrue(state.enabled(SafariBiome.ICY, false, false))
        state.visit(SafariBiome.CAVERN)
        assertTrue(state.enabled(SafariBiome.CAVERN, true, false))
        state.force(false)
        assertFalse(state.enabled(SafariBiome.CAVERN, true, true))
        state.visit(null)
        state.visit(SafariBiome.CAVERN)
        assertTrue(state.enabled(SafariBiome.CAVERN, true, false))
        state.inventory(listOf("§aPurple Gem" to 1, "Lime Gem" to 1, "Orange Gem" to 1))
        assertFalse(state.enabled(SafariBiome.CAVERN, true, true))
        state.force(true)
        assertTrue(state.enabled(SafariBiome.CAVERN, true, true))
        state.visit(SafariBiome.FOREST); state.visit(SafariBiome.CAVERN)
        assertFalse(state.enabled(SafariBiome.CAVERN, true, true))
    }
    @Test fun `forest and haunted remain under normal config control regardless of mode`() {
        val state = FloorDropState()
        for (biome in listOf(SafariBiome.FOREST, SafariBiome.HAUNTED)) for (fullClear in listOf(false, true)) {
            state.visit(biome)
            assertTrue(state.enabled(biome, fullClear, true))
            assertFalse(state.enabled(biome, fullClear, false))
        }
    }
    @Test fun `quoted chat and unrelated pickups do not satisfy floor drop requirements`() {
        val state = FloorDropState()
        state.visit(SafariBiome.ICY)
        state.record("Party > Friend: FLOOR DROP! Icebreaker", SafariBiome.ICY)
        state.record("You bought an Icebreaker", SafariBiome.ICY)
        state.record("FLOOR DROP! Icebreaker", SafariBiome.CAVERN)
        assertTrue(state.enabled(SafariBiome.ICY, true, true))
        state.visit(SafariBiome.CAVERN)
        state.record("Party > Friend: FLOOR DROP! Purple Gem", SafariBiome.CAVERN)
        state.record("FLOOR DROP! Lime Gem", SafariBiome.CAVERN)
        state.record("FLOOR DROP! Orange Gem", SafariBiome.CAVERN)
        assertTrue(state.enabled(SafariBiome.CAVERN, true, true))
    }
    @Test fun `one Icebreaker remains sufficient after consumption and biome changes`() {
        val state = FloorDropState()
        state.visit(SafariBiome.ICY)
        state.record("FLOOR DROP! Icebreaker", SafariBiome.ICY)
        state.inventory(listOf("§ficebreaker" to 1, "Diamond Pickaxe" to 2))
        assertFalse(state.enabled(SafariBiome.ICY, true, true))
        state.inventory(listOf("§fIcebreaker" to 1, "Icebreaker" to 1))
        assertFalse(state.enabled(SafariBiome.ICY, true, true))
        state.inventory(emptyList())
        state.visit(null); state.visit(SafariBiome.ICY)
        assertFalse(state.enabled(SafariBiome.ICY, true, true))
        state.reset()
        assertTrue(state.enabled(SafariBiome.ICY, true, true))
    }
    @Test fun `one inventory Icebreaker is enough without a pickup message`() {
        val state = FloorDropState()
        state.inventory(listOf("Icebreaker" to 0, "Diamond Pickaxe" to 2))
        assertTrue(state.enabled(SafariBiome.ICY, true, false))
        state.inventory(listOf("§fIcebreaker" to 1))
        assertFalse(state.enabled(SafariBiome.ICY, true, true))
        assertFalse(state.enabled(SafariBiome.ICY, false, true))
    }
}

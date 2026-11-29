package net.johnceo.sparklingmutuals.contest

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class TicketRewardCapacityTest {
    private fun lore(count: String) = listOf("Previous contests", "Daily Bonus claimed: 3/3", "You have $count unclaimed awards!")
    @Test fun `only real reward summary is evidence`() {
        assertEquals(26, TicketRewardCapacity.count("§bClaim your rewards!", lore("26")))
        assertEquals(1, TicketRewardCapacity.count("Claim your rewards!", lore("1").map { it.replace("awards", "award") }))
        assertEquals(0, TicketRewardCapacity.count("Claim your rewards!", lore("0")))
        assertNull(TicketRewardCapacity.count("Owned Safari Tickets", lore("28")))
        assertNull(TicketRewardCapacity.count("Claim your rewards!", listOf("You have 28 unclaimed awards!")))
        assertNull(TicketRewardCapacity.count("Claim your rewards!", lore("-1")))
        assertNull(TicketRewardCapacity.count("Claim your rewards!", lore("999999999999999")))
        assertNull(TicketRewardCapacity.count("Claim your rewards!", lore("26") + "You have 28 unclaimed awards!"))
    }
    @Test fun `near full warns once and full persists without chat spam`() {
        val state = TicketRewardCapacity()
        assertNull(state.observe(25))
        assertEquals(TicketRewardCapacity.Level.NEAR, state.observe(26))
        assertNull(state.observe(26)); assertNull(state.observe(27))
        assertEquals(TicketRewardCapacity.Level.FULL, state.observe(28))
        repeat(100) { assertNull(state.observe(28)); assertEquals(TicketRewardCapacity.Level.FULL, state.level) }
        assertNull(state.observe(27)); assertEquals(TicketRewardCapacity.Level.NEAR, state.level)
        assertNull(state.observe(25)); assertEquals(TicketRewardCapacity.Level.NONE, state.level)
        assertEquals(TicketRewardCapacity.Level.NEAR, state.observe(26))
        assertEquals(TicketRewardCapacity.Level.FULL, state.observe(28))
    }
    @Test fun `unknown and invalid data never clear full but scope reset does`() {
        val state = TicketRewardCapacity()
        assertEquals(TicketRewardCapacity.Level.FULL, state.observe(28))
        assertNull(state.observe(null)); assertNull(state.observe(-1))
        assertEquals(TicketRewardCapacity.Level.FULL, state.level)
        state.reset(); assertEquals(TicketRewardCapacity.Level.NONE, state.level)
        assertEquals(TicketRewardCapacity.Level.FULL, state.observe(28))
    }
}

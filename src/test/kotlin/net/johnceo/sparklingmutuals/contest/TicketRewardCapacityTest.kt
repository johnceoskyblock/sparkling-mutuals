package net.johnceo.sparklingmutuals.contest

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class TicketRewardCapacityTest {
    @org.junit.jupiter.api.Test fun `every editor preview resolves a panel style`() {
        net.johnceo.sparklingmutuals.hud.SafariHud.available
            .filter { it !in net.johnceo.sparklingmutuals.hud.SmallAlerts.titles.keys }
            .forEach { hud -> org.junit.jupiter.api.Assertions.assertTrue(
                net.johnceo.sparklingmutuals.config.AppearanceConfig.panels.containsKey(previewStyleId(hud)),hud.name) }
    }
    @org.junit.jupiter.api.Test fun `reward reminder position and scale survive reload`() {
        val layout=net.johnceo.sparklingmutuals.hud.SafariHud.TICKET_REWARDS.layout
        val saved=java.util.Properties()
        try {
            layout.reset();layout.scale=1.4f
            layout.move(120.0,75.0,640,360,180,34)
            layout.save(saved,"ticket_rewards")
            layout.reset();layout.load(saved,"ticket_rewards")
            org.junit.jupiter.api.Assertions.assertEquals(1.4f,layout.scale)
            val bounds=layout.bounds(640,360,180,34,0f)
            org.junit.jupiter.api.Assertions.assertEquals(120,bounds.x)
            org.junit.jupiter.api.Assertions.assertEquals(75,bounds.y)
            org.junit.jupiter.api.Assertions.assertTrue(net.johnceo.sparklingmutuals.hud.SafariHud.TICKET_REWARDS in net.johnceo.sparklingmutuals.hud.SafariHud.available)
        } finally { layout.reset() }
    }
    private fun lore(count: String) = listOf("Previous contests", "Daily Bonus claimed: 3/3", "You have $count unclaimed awards!")
    @Test fun `only real reward summary is evidence`() {
        assertEquals(26, TicketRewardCapacity.count("§bClaim your rewards!", lore("26")))
        assertEquals(1, TicketRewardCapacity.count("Claim your rewards!", lore("1").map { it.replace("awards", "award") }))
        assertEquals(0, TicketRewardCapacity.count("Claim your rewards!", lore("0")))
        val empty=listOf("Previous contests", "You don't have any rewards to claim!", "You will earn rewards if you", "accumulate at least 50 points in a", "contest.", "Daily Bonus claimed: 3/3")
        assertEquals(0, TicketRewardCapacity.count("Claim your rewards!", empty))
        assertNull(TicketRewardCapacity.count("Claim your rewards!", empty + "You have 1 unclaimed award!"))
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
    @Test fun `count grows once after each qualifying score contest and respects menu corrections`() {
        val state = TicketRewardCapacity()
        assertNull(state.finishContest(1, 5)) // unknown baseline must not be guessed
        state.observe(0)
        assertNull(state.finishContest(9, 49)); assertEquals(0, state.count)
        assertNull(state.finishContest(10, 0)); assertEquals(0, state.count)
        assertNull(state.finishContest(11, 50)); assertEquals(1, state.count)
        assertNull(state.finishContest(11, 99)); assertEquals(1, state.count)
        state.observe(26)
        assertNull(state.finishContest(12, 50)); assertEquals(27, state.count)
        assertEquals(TicketRewardCapacity.Level.FULL, state.finishContest(13, 50)); assertEquals(28, state.count)
        assertNull(state.finishContest(14, 50)); assertEquals(28, state.count)
        state.observe(3); assertEquals(3, state.count)
        assertNull(state.finishContest(14, 50)); assertEquals(3, state.count)
    }
}

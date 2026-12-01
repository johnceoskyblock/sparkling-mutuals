package net.johnceo.sparklingmutuals.contest

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class RewardPartyStatusTest {
 @Test fun `only current party member full status blocks and confirmed clear releases`() {
  val state=RewardPartyStatus(); val roster=setOf("a","b")
  state.observe("c",true,roster);assertTrue(state.full(roster).isEmpty())
  state.observe("b",true,roster);assertEquals(setOf("b"),state.full(roster))
  state.observe("b",false,roster);assertTrue(state.full(roster).isEmpty())
  state.observe("b",true,roster);assertTrue(state.full(setOf("a")).isEmpty())
 }
 @Test fun `only exact automatic party reports parse`() {
  assertEquals(true,RewardPartyStatus.parse("[SM] Miria rewards full (28/28)"))
  assertEquals(false,RewardPartyStatus.parse("[SM] Miria rewards available"))
  assertNull(RewardPartyStatus.parse("someone said [SM] Miria rewards full (28/28)"))
  assertNull(RewardPartyStatus.parse("ticket"))
 }
 @Test fun `local known count supersedes an old self report`() {
  val state=RewardPartyStatus();val roster=setOf("self","friend")
  state.observe("self",true,roster);state.observe("friend",true,roster)
  assertEquals(setOf("friend"),state.waiting(roster,"self",false))
  assertEquals(setOf("self","friend"),state.waiting(roster,"self",null))
  state.observe("self",false,roster);assertEquals(setOf("self","friend"),state.waiting(roster,"self",true))
 }
}

package net.johnceo.sparklingmutuals.contest
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
class RewardClaimMenuTest {
 @Test fun `only stable decreases after a verified baseline update the count`() {
  val s=RewardClaimMenu();assertNull(s.observe(1,28,28,true,0));assertNull(s.observe(1,28,28,true,1000))
  assertNull(s.observe(1,27,28,true,1100));assertNull(s.observe(1,27,28,true,2100))
  s.anchor(1,28,28,true,2200)
  assertNull(s.observe(1,27,28,true,2300));assertNull(s.observe(1,27,28,true,2700))
  assertEquals(27,s.observe(1,27,28,true,3300));s.anchor(1,27,27,true,3400);assertNull(s.observe(1,0,27,false,3500))
  assertNull(s.observe(1,0,27,true,3600));assertEquals(0,s.observe(1,0,27,true,4600))
 }
 @Test fun `loading or different menu cannot invent a decrease`() {
  val s=RewardClaimMenu();assertNull(s.observe(1,0,28,true,0));assertNull(s.observe(1,0,28,true,2000))
  assertNull(s.observe(1,28,28,true,3000));assertNull(s.observe(1,28,28,true,4000))
  assertNull(s.observe(2,0,28,true,5000));assertNull(s.observe(2,0,28,true,7000))
 }
 @Test fun `only claimable Miria contest heads count`() {
  assertTrue(RewardClaimMenu.isRewardHead(listOf("§7Miria's Contest", "Your score: 341 points!", "§eClick to claim reward!")))
  assertFalse(RewardClaimMenu.isRewardHead(listOf("Miria's Contest", "Claimed!")))
  assertFalse(RewardClaimMenu.isRewardHead(listOf("Agatha's Contest", "Click to claim reward!")))
 }
 @Test fun `an immediate click anchors a complete verified menu before it changes`() {
  val s=RewardClaimMenu();s.anchor(1,28,28,true,0)
  assertNull(s.observe(1,27,28,true,0));assertEquals(27,s.observe(1,27,28,true,1000))
  val unverified=RewardClaimMenu();unverified.anchor(1,27,28,true,0)
  assertNull(unverified.observe(1,26,28,true,0));assertNull(unverified.observe(1,26,28,true,1000))
 }
 @Test fun `individual claim confirmation decrements once after menu closes`() {
  val s=RewardClaimMenu();s.anchor(1,28,28,true,100,single=true);s.leaveMenu()
  assertEquals(27,s.confirmSingle(200,28));assertNull(s.confirmSingle(201,27))
  val rejected=RewardClaimMenu();rejected.anchor(1,27,28,true,100,single=true)
  assertNull(rejected.confirmSingle(200,28))
  val expired=RewardClaimMenu();expired.anchor(1,28,28,true,100,single=true)
  assertNull(expired.confirmSingle(15200,28))
 }
 @Test fun `confirmed bulk claim clears all only once even if menu closes`() {
  val s=RewardClaimMenu();s.anchor(1,28,28,true,100);s.leaveMenu()
  assertEquals(0,s.confirmBulk(200,28));assertNull(s.confirmBulk(201,0))
  val invalid=RewardClaimMenu();invalid.anchor(1,27,28,true,100);assertNull(invalid.confirmBulk(200,28))
  val late=RewardClaimMenu();late.anchor(1,28,28,true,100);assertNull(late.confirmBulk(15200,28))
 }
}

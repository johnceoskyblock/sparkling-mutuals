package net.johnceo.sparklingmutuals.contest
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class TicketRewardLedgerTest {
 @Test fun `saved profile counts and unfinished contest are isolated and resume once`() {
  val a=TicketRewardLedger();a.select("account.profileA");a.observeMenu(2,10,false);a.observeScore(10,50)
  val saved=a.export();val b=TicketRewardLedger();b.restore(saved);b.select("account.profileB")
  assertNull(b.count());b.observeMenu(0,10,false);assertNull(b.finish(10));assertEquals(0,b.count())
  b.select("account.profileA");assertEquals(2,b.count());assertNull(b.finish(10));assertEquals(3,b.count())
  assertNull(b.finish(10));assertEquals(3,b.count())
 }
 @Test fun `summary seen after contest end supersedes its pending increment`() {
  val a=TicketRewardLedger();a.select("p");a.observeMenu(4,10,false);a.observeScore(10,50)
  a.observeMenu(5,10,true);a.finish(10);assertEquals(5,a.count())
 }
 @Test fun `unknown and zero scores cannot invent rewards`() {
  val a=TicketRewardLedger();a.select("p");a.observeScore(10,50);a.finish(10);assertNull(a.count())
  a.observeMenu(0,11,false);a.observeScore(11,0);a.finish(11);assertEquals(0,a.count())
 }
 @Test fun `qualifying score before profile confirmation is retained when existing profile loads`() {
  val before=TicketRewardLedger();before.select("a.p");before.observeMenu(2,10,false)
  val after=TicketRewardLedger();after.restore(before.export());after.observeScore(10,50)
  after.select("a.p",promoteTemporary=true);after.advance(10,true);assertEquals(3,after.count())
 }
 @Test fun `score below fifty never earns a reward`() {
  val a=TicketRewardLedger();a.select("p");a.observeMenu(0,10,false);a.observeScore(10,49)
  a.advance(10,true);assertEquals(0,a.count())
  a.observeScore(11,50);a.advance(11,true);assertEquals(1,a.count())
 }
 @Test fun `previous pending contest completes before a new unscoped contest replaces it`() {
  val before=TicketRewardLedger();before.select("a.p");before.observeMenu(2,10,false);before.observeScore(10,50)
  val after=TicketRewardLedger();after.restore(before.export());after.observeScore(11,50)
  after.select("a.p",promoteTemporary=true);assertEquals(3,after.count())
  after.advance(11,true);assertEquals(4,after.count())
 }
 @Test fun `an unchanged open summary does not overwrite an earned reward`() {
  val observer=RewardSummaryObservation();val screen=Any()
  assertEquals(0,observer.observe(screen,0));assertNull(observer.observe(screen,0))
  assertEquals(1,observer.observe(screen,1));assertEquals(1,observer.observe(Any(),1))
 }
 @Test fun `an unknown baseline preserves a qualifying result until profile recovery`() {
  val before=TicketRewardLedger();before.select("a.p");before.observeMenu(2,10,false)
  val after=TicketRewardLedger();after.restore(before.export());after.observeScore(10,50);after.finish(10)
  after.select("a.p",promoteTemporary=true);after.advance(10,true);assertEquals(3,after.count())
 }
 @Test fun `a newly observed summary already includes past contests`() {
  val a=TicketRewardLedger();a.select("p");a.observeScore(10,50);a.finish(10)
  a.observeMenu(4,11,false);a.advance(11,false);assertEquals(4,a.count())
 }
 @Test fun `only Miria result and nearby contest boundary are accepted`() {
  assertEquals(494,RewardResultMessage.score("[NPC] Miria: You earned a total of §b494 §fpoints!"))
  assertNull(RewardResultMessage.score("Party > Troll: [NPC] Miria: You earned a total of 494 points!"))
  assertNull(RewardResultMessage.score("[NPC] Other: You earned a total of 494 points!"))
  val end=java.time.LocalDateTime.of(2026,12,1,13,34,36)
  assertEquals(ContestTracker.absoluteWindow(end),RewardResultMessage.window(end))
  val after=java.time.LocalDateTime.of(2026,12,1,13,35,5)
  assertEquals(ContestTracker.absoluteWindow(after)-1,RewardResultMessage.window(after))
  assertNull(RewardResultMessage.window(java.time.LocalDateTime.of(2026,12,1,13,40,0)))
 }
 @Test fun `a full to clear notification remains owed across restart until sent`() {
  val a=TicketRewardLedger();a.select("a.p");a.observeMenu(28,10,false);a.observeMenu(27,10,false)
  assertTrue(a.clearOwed());val b=TicketRewardLedger();b.restore(a.export());b.select("a.p")
  assertTrue(b.clearOwed());b.markClearSent();assertFalse(b.clearOwed())
  val c=TicketRewardLedger();c.restore(b.export());c.select("a.p");assertFalse(c.clearOwed())
 }
}

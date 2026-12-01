package net.johnceo.sparklingmutuals.partyfinder

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import net.johnceo.sparklingmutuals.safari.SafariMode

class FinderFlowTest {
 @Test fun `only a requested host invite may be automatically accepted`() {
  val f=FinderFlow();val r=FinderRequest("r","host","guest","Guest",1000,"invited","warp_doom",true,"Host")
  f.request(r)
  assertFalse(f.acceptInvite("Other",10,false));assertFalse(f.acceptInvite("Host",10,true))
  assertTrue(f.acceptInvite("Host",10,false));assertFalse(f.acceptInvite("Host",11,false))
  assertNull(f.joined("Other",12));assertEquals(SafariMode.SPARKLING,f.joined("Host",12)?.mode)
  assertNull(f.joined("Host",13))
 }
 @Test fun `expired and cancelled requests cannot accept or change mode`() {
  val f=FinderFlow();f.request(FinderRequest("r","host","guest","Guest",10,"pending","unique",false,"Host"))
  assertFalse(f.acceptInvite("Host",11,false));assertNull(f.joined("Host",11))
  f.reset();assertNull(f.joined("Host",1))
 }
 @Test fun `a command cancelled before sending permits a fresh matching invitation attempt`() {
  val f=FinderFlow();f.request(FinderRequest("r","host","guest","Guest",1000,"invited","full_clear",false,"Host"))
  assertTrue(f.acceptInvite("Host",10,false));f.notSent()
  assertTrue(f.acceptInvite("Host",11,false));f.reset()
  assertNull(f.joined("Host",12))
 }
 @Test fun `all finder modes map to appropriate gameplay mode`() {
  assertEquals(SafariMode.UNIQUE,FinderMode.UNIQUE.mode)
  assertEquals(SafariMode.FULL_CLEAR,FinderMode.FULL_CLEAR.mode)
  for(m in listOf(FinderMode.SPARKLING,FinderMode.WARP_DOOM,FinderMode.WARP_WUMPA))assertEquals(SafariMode.SPARKLING,m.mode)
 }
 @Test fun `server invitation banners are accepted without trusting player chat quotations`() {
  assertEquals("Host",FinderFlow.inviter("--------------------\\n[MVP+] Host has invited you to join their party!\\nYou have 60 seconds to accept.\\n--------------------"))
  assertNull(FinderFlow.inviter("Party > Troll: Host has invited you to join their party!"))
 }
 @Test fun `expected leader compares compact backend ids with dashed confirmed roster ids`() {
  assertTrue(FinderFlow.expectedLeader("123456781234123412341234567890ab","12345678-1234-1234-1234-1234567890ab"))
  assertFalse(FinderFlow.expectedLeader("123456781234123412341234567890ab","22345678-1234-1234-1234-1234567890ab"))
  assertFalse(FinderFlow.expectedLeader("bad",null))
 }
 @Test fun `outside party joins and pending invitations cannot exceed four seats`() {
  assertFalse(FinderFlow.hasInviteSeat(setOf("host","outside"),setOf("a","b")))
  assertTrue(FinderFlow.hasInviteSeat(setOf("host","a"),setOf("a","b")))
  assertFalse(FinderFlow.hasInviteSeat(setOf("host","a","b","c"),emptySet()))
 }
 @Test fun `manual acceptance of the requested host still applies the confirmed party mode`() {
  val f=FinderFlow();f.request(FinderRequest("r","host","guest","Guest",1000,"pending","unique",true,"Host"))
  assertTrue(f.joinNotice("Host",9));assertTrue(f.waitingForJoin)
  assertFalse(f.acceptInvite("Host",9,false))
  assertEquals(SafariMode.UNIQUE,f.joined("Host",10)?.mode)
  assertNull(f.joined("Host",11))
 }
 @Test fun `only actual Hypixel party invite and join text is recognized`() {
  assertEquals("Host",FinderFlow.inviter("[MVP+] Host has invited you to join their party!"))
  assertEquals("Host",FinderFlow.joinedHost("You have joined [MVP+] Host's party!"))
  assertNull(FinderFlow.inviter("Party > Troll: Host has invited you to join their party!"))
  assertNull(FinderFlow.joinedHost("Guild > Troll: You have joined Host's party!"))
 }
 @Test fun `matching active pending request can accept actual invite before acknowledgement`() {
  val f=FinderFlow();f.request(FinderRequest("r","host","guest","Guest",1000,"pending","unique",false,"Host"))
  assertFalse(f.acceptInvite("Other",10,false));assertFalse(f.acceptInvite("Host",10,true))
  assertTrue(f.acceptInvite("Host",10,false));assertFalse(f.acceptInvite("Host",11,false))
 }
 @Test fun `acknowledgement does not invalidate the queued accepted request`() {
  val f=FinderFlow();val pending=FinderRequest("r","host","guest","Guest",1000,"pending","unique",true,"Host")
  f.request(pending);assertTrue(f.acceptInvite("Host",10,false))
  f.request(pending.copy(status="invited"));assertTrue(f.matchesRequest(pending))
  f.request(pending.copy(host="other"));assertFalse(f.matchesRequest(pending))
  f.reset();assertFalse(f.matchesRequest(pending))
 }
}

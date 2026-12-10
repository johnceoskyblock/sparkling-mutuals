package net.johnceo.sparklingmutuals.partyfinder

import net.johnceo.sparklingmutuals.config.ConfigManager
import net.johnceo.sparklingmutuals.party.PartyRosterSignals
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class FinderJoinCardsTest {
 @TempDir lateinit var dir:Path
 @Test fun `cards default on and saved off survives reload`() {
  ConfigManager.init(dir);assertTrue(ConfigManager.finderJoinCards)
  val settings=net.johnceo.sparklingmutuals.config.SafariSettings.Party()
  assertNotNull(settings.partyFinder);assertTrue(settings.showJoinCards)
  ConfigManager.finderJoinCards=false;ConfigManager.save();ConfigManager.init(dir)
  assertFalse(ConfigManager.finderJoinCards)
 }
 @Test fun `lookup buttons use the IGN from a party join system message`() {
  assertEquals("Example_1", PartyRosterSignals.joinedPlayer("§a[MVP+] Example_1 joined the party."))
  assertNull(PartyRosterSignals.joinedPlayer("Party > Alex: Example_1 joined the party."))
  assertNull(PartyRosterSignals.joinedPlayer("Example_1 has left the party."))
 }
}

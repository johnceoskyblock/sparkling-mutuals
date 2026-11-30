package net.johnceo.sparklingmutuals.partyfinder

import net.johnceo.sparklingmutuals.config.ConfigManager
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
 @Test fun `existing members and duplicate roster updates do not repeat cards`() {
  val cards=FinderJoinCards();cards.start(setOf("host","existing"))
  assertEquals(setOf("new"),cards.observe(setOf("host","existing","new"),true))
  assertTrue(cards.observe(setOf("host","existing","new"),true).isEmpty())
  cards.observe(setOf("host","existing"),true)
  assertEquals(setOf("new"),cards.observe(setOf("host","existing","new"),true))
 }
 @Test fun `turning cards off does not queue old players for later and new parties get a clean baseline`() {
  val cards=FinderJoinCards();cards.start(setOf("host"))
  assertTrue(cards.observe(setOf("host","new"),false).isEmpty())
  assertTrue(cards.observe(setOf("host","new"),true).isEmpty())
  cards.reset();assertTrue(cards.observe(setOf("other","new"),true).isEmpty())
 }
}

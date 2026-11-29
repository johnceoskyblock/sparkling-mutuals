package net.johnceo.sparklingmutuals.safari.structures
import net.johnceo.sparklingmutuals.config.*
import net.johnceo.sparklingmutuals.safari.*
import net.johnceo.sparklingmutuals.safari.completion.SafariHelperRules
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
class HoneybugAlwaysOnTest {
 @TempDir lateinit var dir:Path
 @org.junit.jupiter.api.AfterEach fun restore(){SafariEspConfig.alwaysOnToggles["Honeybug"]=false}
 @Test fun `always on honeybug retains nest helpers when checks are no longer required`() {
  ConfigManager.init(dir)
  val run=SafariRun(0);val party=PartySparklingState()
  run.record(SafariCatch(SafariRoster.named("Honeybug")!!));run.updateNestEvidence(true,1,1,0)
  for(mode in SafariMode.entries){
   SafariEspConfig.alwaysOnToggles["Honeybug"]=false
   assertFalse(SafariHelperRules.showNests(mode,run,party),"baseline $mode")
   SafariEspConfig.alwaysOnToggles["Honeybug"]=true
   assertTrue(SafariHelperRules.showNests(mode,run,party),"always-on $mode")
  }
  assertEquals(1,run.count("Honeybug"));assertTrue(run.nestsResolved)
 }
 @Test fun `always on keeps physical nests after biome clear without resurrecting punched or empty sites`() {
  val survey=BeeNestSurvey();val sites=BeeNestSurvey.positions
  sites.forEach{survey.observe(it,if(it in sites.take(3))NestBlock.NEST else NestBlock.HIVE)}
  survey.punch(sites[0]);survey.acceptResolved(sites[1]);survey.acceptPartyClear()
  assertTrue(survey.waypoints(true).isEmpty())
  assertEquals(listOf(NestWaypoint(sites[2],true)),survey.waypoints(true,ignoreBiomeClear=true))
 }
}

package net.johnceo.sparklingmutuals.safari.completion

import java.util.Properties
import net.johnceo.sparklingmutuals.api.ApiFailure
import net.johnceo.sparklingmutuals.api.ApiFailureKind
import net.johnceo.sparklingmutuals.commands.PartyCommand
import net.johnceo.sparklingmutuals.commands.PartyCommandKind
import net.johnceo.sparklingmutuals.safari.SafariBiome
import net.johnceo.sparklingmutuals.safari.SafariCatch
import net.johnceo.sparklingmutuals.safari.SafariMode
import net.johnceo.sparklingmutuals.safari.SafariRun
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class SafariPersonalBestTest {
    @Test fun `best PB commands rank saved records in every mode and label the winning category`() {
        val bests = SafariPersonalBests().apply { load(Properties().apply {
            setProperty("pb.solo.doomspiralMillis", "45000")
            setProperty("pb.party.friend.name", "Friend")
            setProperty("pb.party.friend.times.duo.DoomspiralMillis", "32000")
            setProperty("pb.party.friend.times.solo.DoomspiralMillis", "12000")
            setProperty("pb.party.friend.times.solo.WumpaMillis", "36000")
            setProperty("pb.forestMillis", "28000")
            setProperty("pb.party.friend.times.unique.ForestMillis", "30000")
            setProperty("pb.uniqueParty.forestMillis", "40000")
        }) }
        for (target in listOf("doom", "wumpa", "forest", "cavern", "icy", "haunted")) {
            val request = PartyCommand.fromChat("Party > Friend: !pbs $target BEST")!!
            assertTrue(request.command.bestPb)
            assertFalse(request.command.trackedPlayer)
            assertTrue(SafariMode.entries.all(request.command::allowed))
            assertEquals("!pb $target best", request.command.text)
            val message = bests.bestResponse(request.command.pbName!!, "Me")
            assertTrue(request.command.matchesResponse(message), message)
        }
        assertEquals("Player with Best Doomspiral PB: Friend at 0:32.000 (Duo)", bests.bestResponse("Doomspiral", "Me"))
        assertEquals("Player with Best Forest PB: Me at 0:28.000 (Full Clear)", bests.bestResponse("Forest", "Me"))
        val expectations = mapOf(
            "doom solo best" to "Doomspiral Solo PB: Me at 0:45.000 (Solo)",
            "doom duo best" to "Doomspiral Duo PB: Friend at 0:32.000 (Duo)",
            "wumpa solo best" to "Wumpa Solo PB: Friend at 0:36.000 (Solo)",
            "forest solo best" to "Forest Solo PB: Friend at 0:30.000 (Unique Run)",
            "forest party best" to "Forest Party Unique Run PB: Me at 0:40.000 (Party Unique Run)",
            "cavern party best" to "Cavern Party Unique Run PB: Not recorded yet"
        )
        for ((args, expected) in expectations) {
            val command = PartyCommand.fromChat("Party > Friend: !pbs $args")!!.command
            val species = requireNotNull(command.pbName)
            val reply = bests.bestResponse(species, "Me", requireNotNull(command.bestCategory))
            assertEquals("Player with Best $expected", reply)
            assertTrue(command.matchesResponse(reply))
            assertFalse(command.matchesResponse(bests.bestResponse(species, "Me")))
        }
        assertEquals(
            PartyCommand.fromChat("Party > Friend: !pb doom best duo")!!.token,
            PartyCommand.fromChat("Party > Friend: !pb doom duo best")!!.token
        )
        assertNull(PartyCommand.fromChat("Party > Friend: !pb doom best party"))
        assertNull(PartyCommand.fromChat("Party > Friend: !pb cavern duo best"))
    }

    @Test fun `legacy identities migrate to UUIDs and survive account swaps and name changes`() {
        val local = "1".repeat(32)
        val teammate = "2".repeat(32)
        val bests = SafariPersonalBests().apply { load(Properties().apply {
            setProperty("pb.solo.doomspiralMillis", "39000")
            setProperty("pb.player.$local.solo.doomspiralMillis", "40000")
            setProperty("pb.party.friend.name", "Friend")
            setProperty("pb.party.friend.times.solo.DoomspiralMillis", "31000")
            setProperty("pb.party.$teammate.name", "Friend")
            setProperty("pb.party.$teammate.times.solo.DoomspiralMillis", "37000")
            setProperty("pb.party.gone.name", "Gone")
            setProperty("pb.party.gone.times.duo.WumpaMillis", "30000")
        }) }
        assertTrue(bests.usePlayer(local, "Me", local))
        assertEquals(39000L, bests.time("Doomspiral"))
        assertEquals(setOf("Friend", "Gone"), bests.pendingPlayerNames().toSet())
        assertTrue(bests.resolvePlayer("Friend", teammate))
        assertTrue(bests.resolvePlayer("Gone", null))
        assertTrue(bests.rememberParty(mapOf(teammate to "Renamed")))
        assertFalse(bests.resolvePlayer("Friend", null), "a late invalid-name result must not delete a UUID record")
        val saved = Properties().also(bests::save)
        assertEquals("31000", saved.getProperty("pb.party.$teammate.times.solo.DoomspiralMillis"))
        assertFalse(saved.stringPropertyNames().any { it.startsWith("pb.party.friend.") || it.startsWith("pb.party.gone.") })
        assertFalse(saved.containsKey("pb.solo.doomspiralMillis"))
        val restored = SafariPersonalBests().apply { load(saved) }
        assertEquals("Renamed's Doomspiral Observed PB: 0:31.000", restored.trackedResponse("Renamed", "Doomspiral"))
        restored.usePlayer("3".repeat(32), "Alt", local)
        assertNull(restored.time("Doomspiral"))
        restored.usePlayer(local, "Me", local)
        assertEquals(39000L, restored.time("Doomspiral"))
    }

    @Test fun `only a conclusive missing player response drops a pending name`() {
        val uuid = "1".repeat(32)
        val result = PersonalBestPlayers.resolve(listOf("Found", "Gone", "Offline", "Later")) { name ->
            when (name) {
                "Found" -> uuid
                "Gone" -> throw ApiFailure(ApiFailureKind.PLAYER_NOT_FOUND, "Player does not exist")
                "Offline" -> throw ApiFailure.unavailable()
                else -> fail("Do not keep making requests during an outage")
            }
        }
        assertEquals(mapOf("Found" to uuid, "Gone" to null), result)
    }

    @Test fun `Doomspiral uses a 31 second minimum for personal and observed PBs`() {
        val bests = SafariPersonalBests()
        val run = soloRun(1000)
        val capture = "CAPTURE! You caught a Doomspiral!"
        val shared = "LOOT SHARE! You received a Doomspiral Shard from Friend catching a Doomspiral!"
        assertNull(bests.captureFeedback(capture, run, 31999, "Me"))
        assertNull(bests.captureFeedback(shared, run, 31999, "Me"))
        assertNull(bests.newBest(capture, run, 31999))
        assertNotNull(bests.captureFeedback(capture, run, 32000, "Me"))
        assertNotNull(bests.captureFeedback(shared, run, 32000, "Me"))
        assertEquals(31000L, bests.time("Doomspiral"))
        assertTrue(bests.trackedResponse("Friend", "Doomspiral").endsWith("0:31.000"))
        assertNull(bests.recordBiome(SafariBiome.FOREST, run, 25999))
        assertNotNull(bests.recordBiome(SafariBiome.FOREST, run, 26000))
        assertNotNull(bests.captureFeedback("CAPTURE! You caught a Wumpa!", run, 26000, "Me"))
        assertEquals(25000L, bests.time("Wumpa"))
    }

    @Test fun `named self boss queries reuse personal records instead of worse observed records`() {
        val bests=SafariPersonalBests()
        bests.load(Properties().apply {
            setProperty("pb.solo.wumpaMillis","48913")
            setProperty("pb.duo.wumpaMillis","45000")
            setProperty("pb.solo.doomspiralMillis","31000")
            setProperty("pb.party._cj.name","_cj")
            setProperty("pb.party._cj.times.solo.WumpaMillis","54234")
        })
        assertEquals("_cj's Wumpa Observed PB: 0:54.234",bests.trackedResponse("_cj","Wumpa"))
        for (species in listOf("Wumpa","Doomspiral")) for (duo in listOf(false,true)) {
            val reply=bests.trackedResponse("_CJ",species,duo,localName="_cj")
            assertEquals(bests.response("_cj",species,duo),reply)
            val command=PartyCommand.fromChat("Party > Friend: !pb ${if(species=="Wumpa") "wumpa" else "doom"} _cj${if(duo) " duo" else ""}")!!.command
            assertTrue(command.matchesResponse(reply),reply)
        }
        assertEquals("_cj's Wumpa Observed PB: 0:54.234",bests.trackedResponse("_cj","Wumpa",localName="Other"))
    }
    private fun soloRun(start: Long) = SafariRun(start).apply {
        inventoryEvidence(listOf("Soothing Incense" to 4))
        SafariBiome.ICY.critters.filter { it.name != "Wumpa" }.forEach { record(SafariCatch(it)) }
    }
    @Test fun `new best notice is only produced for your own faster capture`() {
        val bests = SafariPersonalBests()
        val run = soloRun(1000)
        assertNull(bests.newBest("LOOT SHARE! You received a Doomspiral Shard from Other catching a Doomspiral!", run, 2000))
        assertNull(bests.newBest("Party > Other: CAPTURE! You caught a Wumpa!", run, 2000))
        assertEquals("[SM] New Doomspiral record (PB: 1:01.000)", bests.newBest("CAPTURE! You caught a Doomspiral!", run, 62000))
        assertNull(bests.newBest("CAPTURE! You caught a Doomspiral!", run, 62000))
        assertNull(bests.newBest("CAPTURE! You caught a Doomspiral!", run, 63000))
        assertEquals("[SM] New Wumpa record (PB: 1:02.000)", bests.newBest("CAPTURE! You caught a Wumpa!", run, 63000))
        assertEquals(61000L, bests.time("Doomspiral"))
        assertEquals(62000L, bests.time("Wumpa"))
    }
    @Test fun `only own exact successful captures set independent personal bests`() {
        val bests = SafariPersonalBests()
        val run = soloRun(1000)
        assertFalse(bests.record("LOOT SHARE! You received a Wumpa Shard from Test catching a Wumpa!", run, 2000))
        assertFalse(bests.record("Party > Test: CAPTURE! You caught a Doomspiral!", run, 2000))
        assertFalse(bests.record("CAPTURE! You caught a DoomspiralFake!", run, 2000))
        assertTrue(bests.record("§aCAPTURE! You caught a Doomspiral and gained a Shard!", run, 90500))
        assertTrue(bests.record("CAPTURE! You caught a Wumpa!", run, 121000))
        assertEquals(89500L, bests.time("Doomspiral"))
        assertEquals(120000L, bests.time("Wumpa"))
        assertFalse(bests.record("CAPTURE! You caught a Doomspiral!", run, 100000))
        assertTrue(bests.record("CAPTURE! You caught a Doomspiral!", soloRun(200000), 260000))
        assertEquals(60000L, bests.time("Doomspiral"))
    }
    @Test fun `personal bests survive configuration reload`() {
        val bests = SafariPersonalBests()
        bests.record("CAPTURE! You caught a Wumpa!", soloRun(1000), 63250)
        val properties = Properties()
        bests.save(properties)
        val restored = SafariPersonalBests()
        restored.load(properties)
        assertEquals(62250L, restored.time("Wumpa"))
        assertEquals("Player's Wumpa PB: 1:02.250", restored.response("Player", "Wumpa"))
        assertEquals("Player's Doomspiral PB: Not recorded yet", restored.response("Player", "Doomspiral"))
    }
    @Test fun `pb party commands are case insensitive and coordinate separately for each responder`() {
        val doom = PartyCommand.fromChat("Party > [VIP] Test: !PB DoOm")!!.command.forResponder("Player")
        val wumpa = PartyCommand.fromChat("Party > Test: !pB WuMpA")!!.command.forResponder("Player")
        assertEquals(PartyCommandKind.PB_DOOM, doom.kind)
        assertEquals(PartyCommandKind.PB_WUMPA, wumpa.kind)
        assertTrue(doom.matchesResponse("Player's Doomspiral PB: 1:02.250"))
        assertFalse(doom.matchesResponse("Player's Wumpa PB: 1:02.250"))
        assertTrue(wumpa.matchesResponse("Player's Wumpa PB: Not recorded yet"))
        assertFalse(doom.matchesResponse("Other's Doomspiral PB: 1:02.250"))
        assertFalse(wumpa.matchesResponse("Other's Wumpa PB: Not recorded yet"))
        assertEquals(PartyCommand(PartyCommandKind.TICKETS, "Test"),
            PartyCommand.fromChat("Party > Requester: !tickets Test")!!.command.forResponder("Player"))
        assertTrue(PartyCommand.fromChat("Party > Test: !pb doom extra")!!.command.trackedPlayer)
        assertNull(PartyCommand.fromChat("Party > Test: !pb doom invalid-name"))
    }
}

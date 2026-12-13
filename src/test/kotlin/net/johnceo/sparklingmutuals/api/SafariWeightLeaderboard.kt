package net.johnceo.sparklingmutuals.api

import com.google.gson.GsonBuilder
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption

/** Builds a public ranking from privately supplied roster and verified profile snapshots. */
object SafariWeightLeaderboard {
    data class Entry(val rank: Int, val player: String, val weight: Double)
    data class Ranking(val eligible: Int, val scored: Int, val entries: List<Entry>)

    private val uuidPattern = Regex("[0-9a-f]{32}")
    private val namePattern = Regex("[A-Za-z0-9_]{1,16}")

    internal fun build(roster: JsonObject, profiles: (String) -> JsonObject?): Ranking {
        val seen = mutableSetOf<String>()
        val scores = roster.getAsJsonObject("players").entrySet().mapNotNull { (_, value) ->
            val player = value.asJsonObject
            if (player.get("manual_excluded")?.asBoolean == true || player.get("tracked")?.asBoolean == false) {
                return@mapNotNull null
            }
            val uuid = player.get("id")?.asString?.replace("-", "")?.lowercase() ?: return@mapNotNull null
            val name = player.get("name")?.asString ?: return@mapNotNull null
            if (!uuidPattern.matches(uuid) || !namePattern.matches(name) || !seen.add(uuid)) return@mapNotNull null
            val response = profiles(uuid) ?: return@mapNotNull null
            val weight = try {
                val profileId = CloudProfiles.selectedProfileId(response) ?: return@mapNotNull null
                val member = CloudProfiles.member(response, uuid, profileId) ?: return@mapNotNull null
                SafariProfile.from(member).safariWeight
            } catch (_: ApiFailure) {
                null
            } catch (_: IllegalStateException) {
                null
            } catch (_: NumberFormatException) {
                null
            }
            weight?.takeIf { it.isFinite() && it >= 0.0 }?.let { Entry(0, name, it) }
        }
        val entries = scores.sortedWith(compareByDescending<Entry> { it.weight }.thenBy { it.player.lowercase() }
            .thenBy { it.player })
            .take(1000).mapIndexed { index, entry -> entry.copy(rank = index + 1) }
        return Ranking(seen.size, scores.size, entries)
    }

    @JvmStatic
    fun main(args: Array<String>) {
        require(args.size == 3) { "Supply the roster export, profile snapshot directory, and a new output file." }
        val roster = read(Path.of(args[0]))
        val snapshots = Path.of(args[1])
        require(Files.isDirectory(snapshots)) { "Profile snapshot directory does not exist." }
        val ranking = build(roster) { uuid ->
            val file = snapshots.resolve("$uuid.json")
            if (Files.isRegularFile(file)) read(file) else null
        }
        require(ranking.scored > 0) { "No eligible player had a usable profile snapshot." }
        Files.writeString(Path.of(args[2]), GsonBuilder().setPrettyPrinting().create().toJson(ranking),
            StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)
        println("Ranked ${ranking.entries.size} of ${ranking.eligible} eligible players (${ranking.scored} scored).")
    }

    private fun read(file: Path): JsonObject = Files.newBufferedReader(file).use {
        JsonParser.parseReader(it).asJsonObject
    }
}

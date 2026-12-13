package net.johnceo.sparklingmutuals.api

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import java.util.Locale
import net.johnceo.sparklingmutuals.safari.SafariBiome
import net.johnceo.sparklingmutuals.safari.SafariRoster

/** One player's Safari stats from their selected SkyBlock profile, for `/sparkling`. */
data class SafariProfile(val discoveries: Set<String>, val tickets: Map<String, Long>, val huntingXp: Double?,
    val essence: Long?, val totalCaptured: Long?, val runs: Long? = null, val catches: Long? = null,
    val biomeCaptures: Map<SafariBiome, Long> = emptyMap(),
    val bestiaryCaptures: Map<String, Long>? = null) {
    /** Roster names of the discovered sparklings, in roster order. */
    val caught get() = SafariRoster.all.filter { key(it.name) in discoveries }.map { it.name }
    internal val duplicateSparklings get() = totalCaptured?.let { (it - caught.size).coerceAtLeast(0L) }
    val missing get() = SafariRoster.all.filter { key(it.name) !in discoveries }.map { it.name }
    val huntingLevel get() = huntingXp?.let(::levelFromXp)
    val totalCritterCaptures get() = biomeCaptures.takeIf { it.isNotEmpty() }?.values?.sum()

    val safariWeight: Double?
        get() {
            val captures = bestiaryCaptures ?: return null
            val sparklings = totalCaptured ?: return null
            val xp = huntingXp ?: return null
            val bestiaryWeight = SPAWNS_PER_RUN.entries.sumOf { (species, spawns) ->
                (captures[species] ?: 0L) / spawns
            }
            return bestiaryWeight + sparklings * 5.0 + if (xp >= hunting50Xp) 100.0 else 0.0
        }

    companion object {
        private val SPAWNS_PER_RUN = mapOf(
            "Foxtrot" to 7.0, "Bluebird" to 5.64, "Honeybug" to 4.5, "Treefrog" to 4.5,
            "Woodchucker" to 4.5, "Fluffling" to 2.0, "Hideonfloor" to 2.0, "Parakeet" to 2.87, "Macaw" to 0.97,
            "Cavernfish" to 6.0, "Flitter" to 7.0, "Shyworm" to 6.0, "Driftling" to 4.5,
            "Chuckwalla" to 3.0, "Rockmite" to 5.0, "Scrappy" to 3.0, "Snoozle" to 2.5, "Gemzie" to 3.0,
            "Strongarm" to 6.0, "Tepid" to 7.0, "Polaris" to 3.0, "Shuddersquid" to 4.5,
            "Billygoat" to 3.0, "Mantis Shrimp" to 4.5, "Nozzlenose" to 3.0, "Troodon" to 3.0, "Wumpa" to 1.0,
            "Areita" to 4.5, "Bloodbat" to 4.5, "Duplico" to 3.0, "Gazer" to 4.0,
            "Litterbug" to 6.0, "Solsnatcher" to 6.0, "Gimmiegold" to 4.5,
            "Hideonwall" to 3.0, "Hideyho" to 1.0, "Doomspiral" to 1.0,
        )

        val TICKET_TIERS = listOf("basic", "economy", "premium", "first_class")
        fun key(name: String) = name.uppercase(java.util.Locale.ROOT).replace(' ', '_')
        /** A critter's bestiary id (`mantis_shrimp_1`). */
        fun bestiaryId(name: String) = key(name).lowercase(java.util.Locale.ROOT) + "_1"
        /** One of each per run, so the highest of their bestiary kills is the number of runs. */
        private val ONCE_A_RUN = listOf("Doomspiral", "Wumpa", "Hideyho")

        /** Hypixel omits these fields before the first Sparkling. A valid member is still required by the caller. */
        fun discoveriesFrom(member: JsonObject): Set<String> {
            val safari = member.get("safari")?.takeUnless { it.isJsonNull } ?: return emptySet()
            if (!safari.isJsonObject) throw ApiFailure.malformedData()
            val discoveries = safari.asJsonObject.get("discovered_sparkling_critters")
                ?.takeUnless { it.isJsonNull } ?: return emptySet()
            if (!discoveries.isJsonArray || discoveries.asJsonArray.any {
                !it.isJsonPrimitive || !it.asJsonPrimitive.isString
            }) throw ApiFailure.malformedData()
            return discoveries.asJsonArray.map { it.asString }.toSet()
        }

        fun from(member: JsonObject): SafariProfile {
            fun at(path: String): JsonElement? = path.split('.').fold(member as JsonElement?) { node, step ->
                node?.takeIf { it.isJsonObject }?.asJsonObject?.get(step) }
            fun number(path: String) = at(path)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }
            val discoveries = discoveriesFrom(member)
            val tickets = TICKET_TIERS.associateWith { number("safari.tickets.$it")?.asLong ?: 0L }
            // Bestiary kills of the Safari critters are your own catches.
            val kills = at("bestiary.kills")?.takeIf { it.isJsonObject }?.asJsonObject
            fun kills(name: String) = kills?.get(bestiaryId(name))?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asLong ?: 0L
            val bestiaryCaptures = kills?.let { SafariRoster.all.associate { it.name to kills(it.name) } }
            // ShinyHunter's profile card reads the Safari counters, separate from bestiary kills.
            val biomeCaptures = SafariBiome.entries.mapNotNull { biome ->
                val count = number("safari.biome_captures.${biome.name.lowercase(Locale.ROOT)}")
                    ?.asString?.toLongOrNull()?.takeIf { it >= 0 } ?: return@mapNotNull null
                biome to count
            }.toMap()
            return SafariProfile(discoveries, tickets, number("player_data.experience.SKILL_HUNTING")?.asDouble,
                number("currencies.essence.SAFARI.current")?.asLong,
                number("safari.total_captured_sparkling_critters")?.asLong ?: 0L.takeIf { discoveries.isEmpty() },
                kills?.let { ONCE_A_RUN.maxOf(::kills) }, bestiaryCaptures?.values?.sum(), biomeCaptures, bestiaryCaptures)
        }

        /** SkyBlock's shared skill table, levels 1-60. */
        private val perLevel = longArrayOf(
            50, 125, 200, 300, 500, 750, 1000, 1500, 2000, 3500,
            5000, 7500, 10000, 15000, 20000, 30000, 50000, 75000, 100000, 200000,
            300000, 400000, 500000, 600000, 700000, 800000, 900000, 1000000, 1100000, 1200000,
            1300000, 1400000, 1500000, 1600000, 1700000, 1800000, 1900000, 2000000, 2100000, 2200000,
            2300000, 2400000, 2500000, 2600000, 2750000, 2900000, 3100000, 3400000, 3700000, 4000000,
            4300000, 4600000, 4900000, 5200000, 5500000, 5800000, 6100000, 6400000, 6700000, 7000000)

        private val hunting50Xp = perLevel.take(50).sum().toDouble()

        /** Fractional level; past 60 each level costs the last plus a slope from 600k that doubles every ten (SkyHanni's overflow). */
        fun levelFromXp(xp: Double): Double {
            var level = 0
            var remaining = maxOf(0.0, xp)
            for (need in perLevel) {
                if (remaining < need) return level + remaining / need
                remaining -= need; level++
            }
            var slope = 600_000L
            var need = 7_000_000L + slope
            while (remaining >= need) {
                remaining -= need; level++
                if (level % 10 == 0) slope *= 2
                need += slope
            }
            return level + remaining / need
        }
    }
}

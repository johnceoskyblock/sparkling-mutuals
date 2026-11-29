package net.johnceo.sparklingmutuals.safari.completion

import java.util.Properties
import java.util.Locale
import net.johnceo.sparklingmutuals.history.HistoryAccountId
import net.johnceo.sparklingmutuals.safari.SafariBiome
import net.johnceo.sparklingmutuals.safari.SafariRules
import net.johnceo.sparklingmutuals.safari.SafariRun

enum class BiomePbType(val label: String) { FULL_CLEAR("Full Clear"), UNIQUE("Unique Run") }

enum class BossPbCategory(val label: String) {
    SOLO("Solo"), DUO("Duo"), OBSERVED_SOLO("Observed Solo"), OBSERVED_DUO("Observed Duo")
}

enum class PbBestCategory(val label: String) {
    ALL(""), SOLO("Solo"), DUO("Duo"), PARTY("Party Unique Run")
}

/** Only the player's successful CAPTURE messages can improve a personal best. */
class SafariPersonalBests {
    data class CaptureFeedback(val notice: String, val changed: Boolean, val species: String, val category: BossPbCategory)
    private data class PartyBest(var name: String, val times: MutableMap<String, Long> = linkedMapOf())
    private data class Best(val name: String, val time: Long, val category: String)
    private val partyBests = linkedMapOf<String, PartyBest>()
    private val currentNames = mutableMapOf<String, String>()
    private val personalBests = linkedMapOf<String, MutableMap<String, Long>>()
    private var activePlayer = ""
    internal var loadRevision = 0
        private set
    private val ign = Regex("^[A-Za-z0-9_]{1,16}$")
    private val sharedBoss = Regex("^LOOT SHARE! .*\\bfrom\\s+([A-Za-z0-9_]{1,16})\\s+catching a (?:SPARKLING )?(Doomspiral|Wumpa)(?![A-Za-z]).*$")
    private fun playerKey(name: String) = name.lowercase(Locale.ROOT)
    private fun improve(times: MutableMap<String, Long>, key: String, elapsed: Long): Boolean {
        if (!validTime(key, elapsed) || elapsed >= (times[key] ?: Long.MAX_VALUE)) return false
        times[key] = elapsed
        return true
    }
    private fun observed(name: String): PartyBest? {
        val key = playerKey(name)
        return currentNames[key]?.let(partyBests::get)
            ?: partyBests[key] ?: partyBests.values.singleOrNull { it.name.equals(name, true) }
    }
    private fun observedOrAdd(name: String) = observed(name)
        ?: partyBests.getOrPut(playerKey(name)) { PartyBest(name) }

    @Synchronized fun rememberParty(players: Map<String, String>): Boolean {
        var changed = false
        players.forEach { (uuid, name) ->
            if (bindPlayer(uuid, name)) changed = true
        }
        return changed
    }

    private fun bindPlayer(rawUuid: String, name: String): Boolean {
        val uuid = HistoryAccountId.normalize(rawUuid) ?: return false
        if (!ign.matches(name)) return false
        val key = playerKey(name)
        val previous = partyBests[uuid]
        val legacy = partyBests.remove(key)
        val record = previous ?: PartyBest(name).also { partyBests[uuid] = it }
        val changed = legacy != null || previous == null || record.name != name
        if (!record.name.equals(name, true)) currentNames.remove(playerKey(record.name), uuid)
        currentNames[key] = uuid
        record.name = name
        legacy?.times?.forEach { (category, time) -> improve(record.times, category, time) }
        return changed
    }

    @Synchronized internal fun usePlayer(rawUuid: String, name: String, legacyOwner: String): Boolean {
        val uuid = HistoryAccountId.normalize(rawUuid) ?: return false
        activePlayer = uuid
        val bound = bindPlayer(uuid, name)
        if (legacyOwner.isNotEmpty() && legacyOwner != uuid) return bound
        val legacy = personalBests.remove("") ?: return bound
        val times = personalBests.getOrPut(uuid) { linkedMapOf() }
        legacy.forEach { (category, time) -> improve(times, category, time) }
        return true
    }

    @Synchronized internal fun pendingPlayerNames() = partyBests.filterKeys { HistoryAccountId.normalize(it) == null }.values.map { it.name }

    @Synchronized internal fun resolvePlayer(name: String, uuid: String?): Boolean {
        val key = playerKey(name)
        if (partyBests[key]?.name != name) return false
        return if (uuid == null) partyBests.remove(key) != null else bindPlayer(uuid, name)
    }

    @Synchronized internal fun hasObservedName(player: String) = observed(player) != null

    @Synchronized fun trackedResponse(player: String, species: String, duo: Boolean = false, localName: String? = null,
        resolvedUuid: String? = null): String {
        // A player's own boss PB is authoritative; the observed table can predate their personal record.
        if (species in setOf("Wumpa", "Doomspiral") && player.equals(localName, true))
            return response(localName!!, species, duo)
        val record = if (resolvedUuid == null) observed(player) else partyBests[HistoryAccountId.normalize(resolvedUuid)]
        val biome = SafariBiome.entries.any { it.label == species }
        val key = if (biome) "${if (duo) "uniqueParty" else "unique"}.$species" else "${if (duo) "duo" else "solo"}.$species"
        val category = if (biome) " Unique Run${if (duo) " Party" else ""}" else if (duo) " Duo" else ""
        val name = if (resolvedUuid != null) player else record?.name ?: player
        return "$name's $species Observed$category PB: ${record?.times?.get(key)?.let(::formatTime) ?: "Not recorded yet"}"
    }

    @Synchronized fun bestResponse(species: String, localName: String, filter: PbBestCategory = PbBestCategory.ALL): String {
        fun candidates(name: String, times: Map<String, Long>) = times.asSequence().mapNotNull { (key, time) ->
            if (!key.substringAfterLast('.').equals(species, true)) return@mapNotNull null
            val category = when (key.substringBefore('.', "")) {
                "solo" -> "Solo"
                "duo" -> "Duo"
                "unique" -> "Unique Run"
                "uniqueParty" -> "Party Unique Run"
                "" -> "Full Clear"
                else -> return@mapNotNull null
            }
            val matches = when (filter) {
                PbBestCategory.ALL -> true
                PbBestCategory.SOLO -> category == "Solo" || category == "Unique Run"
                PbBestCategory.DUO, PbBestCategory.PARTY -> category == filter.label
            }
            if (matches) Best(name, time, category) else null
        }
        val best = sequence {
            partyBests.values.forEach { yieldAll(candidates(it.name, it.times)) }
            personalBests.forEach { (uuid, times) ->
                val name = if (uuid == activePlayer) localName else partyBests[uuid]?.name
                if (name != null) yieldAll(candidates(name, times))
            }
        }.minWithOrNull(compareBy<Best>({ it.time }, { playerKey(it.name) }, { it.category }))
        return bestPrefix(species, filter) + (best?.let { "${it.name} at ${formatTime(it.time)} (${it.category})" } ?: "Not recorded yet")
    }

    /** Observed unique biomes stop at the party's final required unique capture. */
    @Synchronized fun recordObservedUnique(biome: SafariBiome, run: SafariRun, now: Long): Boolean {
        if (run.endedAt != null || now < run.startedAt || biome in run.observedUniqueClears ||
            biome.critters.any { run.count(it.name) == 0 && !run.uniqueUnavailable(it.name) }) return false
        run.observedUniqueClears.add(biome)
        val elapsed = now - run.startedAt
        if (elapsed < MINIMUM) return false
        var changed = false
        val catchers = run.catchers(biome)
        for (player in catchers.filter(ign::matches)) {
            val solo = catchers.size == 1 && biome.critters.all { run.playerCount(it.name, player) > 0 || run.uniqueUnavailable(it.name) }
            val key = "${if (solo) "unique" else "uniqueParty"}.${biome.label}"
            if (improve(observedOrAdd(player).times, key, elapsed)) changed = true
        }
        return changed
    }
    private fun soloEligible(species: String, run: SafariRun) = if (species == "Doomspiral") run.hadFourIncense
        else SafariBiome.ICY.critters.filter { it.name != "Wumpa" }.all { run.personalCount(it.name) > 0 }
    /** Every boss capture reports elapsed time alongside the best time for its category. */
    @Synchronized fun captureFeedback(raw: String, run: SafariRun, now: Long, localName: String): CaptureFeedback? {
        if (run.endedAt != null || now < run.startedAt) return null
        val text = SafariRules.strip(raw)
        val own = capture.matchEntire(text)
        val shared = if (own == null) sharedBoss.matchEntire(text) else null
        val species = own?.groupValues?.get(1) ?: shared?.groupValues?.get(2) ?: return null
        val name = if (own != null) localName else shared!!.groupValues[1]
        if (!ign.matches(name)) return null
        val elapsed = now - run.startedAt
        if (!validTime(species, elapsed)) return null
        val record = observedOrAdd(name)
        val solo = if (own != null) soloEligible(species, run) else species == "Doomspiral" ||
            SafariBiome.ICY.critters.filter { it.name != "Wumpa" }.all { run.playerCount(it.name, name) > 0 }
        val key = "${if (solo) "solo" else "duo"}.$species"
        val previousObserved = record.times[key]
        val previous = if (own != null) time(species, duo = !solo) else previousObserved
        var changed = improve(record.times, key, elapsed)
        if (own != null && record(text, run, now)) changed = true
        val category = if (own != null) {
            if (solo) BossPbCategory.SOLO else BossPbCategory.DUO
        } else {
            if (solo) BossPbCategory.OBSERVED_SOLO else BossPbCategory.OBSERVED_DUO
        }
        val newBest = previous == null || elapsed < previous
        val best = minOf(elapsed, previous ?: elapsed)
        val notice = "[SM] ${record.name} caught $species in ${formatTime(elapsed)} — ${category.label}" +
            (if (newBest) ", new record" else "") + " ${pbSuffix(best)}"
        return CaptureFeedback(notice, changed, species, category)
    }
    private val activeTimes get() = personalBests.getOrPut(activePlayer) { linkedMapOf() }
    @Synchronized fun partyTime(biome: String) = personalBests[activePlayer]?.get("uniqueParty.${playerKey(biome)}")
    @Volatile var biomeType = BiomePbType.FULL_CLEAR
        private set
    fun selectBiomeType(type: BiomePbType) { biomeType = type }
    fun toggleBiomeType(): BiomePbType {
        biomeType = if (biomeType == BiomePbType.FULL_CLEAR) BiomePbType.UNIQUE else BiomePbType.FULL_CLEAR
        return biomeType
    }
    private val capture = Regex("^CAPTURE! You caught a (?:SPARKLING )?(Doomspiral|Wumpa)(?![A-Za-z]).*$")
    private fun personalKey(species: String, type: BiomePbType, duo: Boolean): String {
        val name = playerKey(species)
        return when {
            isBoss(species) -> "${if (duo) "duo" else "solo"}.$name"
            type == BiomePbType.UNIQUE -> "unique.$name"
            else -> name
        }
    }
    @Synchronized fun time(species: String, type: BiomePbType = BiomePbType.FULL_CLEAR, duo: Boolean = false) =
        personalBests[activePlayer]?.get(personalKey(species, type, duo))

    @Synchronized fun record(raw: String, run: SafariRun, now: Long): Boolean {
        val species = capture.matchEntire(SafariRules.strip(raw))?.groupValues?.get(1) ?: return false
        if (run.endedAt != null || now < run.startedAt) return false
        val elapsed = now - run.startedAt
        return improve(activeTimes, personalKey(species, BiomePbType.FULL_CLEAR, !soloEligible(species, run)), elapsed)
    }
    fun newBest(raw: String, run: SafariRun, now: Long): String? {
        val species = capture.matchEntire(SafariRules.strip(raw))?.groupValues?.get(1) ?: return null
        val previousSolo = time(species)
        if (!record(raw, run, now)) return null
        val soloImproved = time(species) != previousSolo
        val label = if (soloImproved) "" else " Duo"
        return newRecord("$species$label", time(species, duo = !soloImproved)!!)
    }
    fun recordUnique(biome: SafariBiome, run: SafariRun, now: Long): String? {
        if (run.endedAt != null || now < run.startedAt || biome in run.uniqueBiomeClears ||
            biome.critters.any { run.personalCount(it.name) == 0 && !run.uniqueUnavailable(it.name) }) return null
        run.uniqueBiomeClears.add(biome)
        return recordBiome(biome, run, now, BiomePbType.UNIQUE)
    }
    /**
     * The party's Unique Run PB: from run start until every critter of the biome is secured by anyone (loot shares
     * count), or proven absent. Checked after each catch and after each scan, since a scan proving Snoozle or Rockmite
     * absent can be what finishes the biome. Teammates' catches count in whatever order they come relative to your own
     * travel; catches made before this client entered never reach it, so a biome worked before you arrived can't
     * complete here.
     */
    @Synchronized fun recordPartyUnique(biome: SafariBiome, run: SafariRun, now: Long): String? {
        if (run.endedAt != null || now < run.startedAt || biome in run.partyUniqueClears ||
            biome.critters.any { run.count(it.name) == 0 && !run.uniqueUnavailable(it.name) }) return null
        run.partyUniqueClears.add(biome)
        if (run.catches.none { it.critter.biome == biome && !it.personal }) return null
        val elapsed = now - run.startedAt
        if (!improve(activeTimes, "uniqueParty.${playerKey(biome.label)}", elapsed)) return null
        return newRecord("${biome.label} Party ${BiomePbType.UNIQUE.label}", elapsed)
    }
    @Synchronized fun recordBiome(biome: SafariBiome, run: SafariRun, now: Long, type: BiomePbType = BiomePbType.FULL_CLEAR): String? {
        if (run.endedAt != null || now < run.startedAt) return null
        val elapsed = now - run.startedAt
        if (!improve(activeTimes, personalKey(biome.label, type, false), elapsed)) return null
        return newRecord("${biome.label} ${type.label}", elapsed)
    }
    private fun newRecord(category: String, millis: Long) = "[SM] New $category record ${pbSuffix(millis)}"
    private fun pbSuffix(millis: Long) = "(PB: ${formatTime(millis)})"
    private fun formatTime(millis: Long) = java.lang.String.format(java.util.Locale.ROOT, "%d:%02d.%03d", millis / 60000, millis / 1000 % 60, millis % 1000)
    @Synchronized fun load(properties: Properties) {
        loadRevision++
        partyBests.clear()
        currentNames.clear()
        activePlayer = ""
        personalBests.clear()
        val keys = properties.stringPropertyNames()
        fun read(key: String) = properties.getProperty("${key}Millis")?.toLongOrNull()?.takeIf { validTime(key, it) }
        for (key in keys.filter { it.startsWith("pb.party.") && it.endsWith(".name") }) {
            val name = properties.getProperty(key)
            if (!ign.matches(name)) continue
            val savedId = key.removePrefix("pb.party.").removeSuffix(".name")
            val id = HistoryAccountId.normalize(savedId) ?: playerKey(name)
            val prefix = "pb.party.$savedId."
            val record = partyBests.getOrPut(id) { PartyBest(name) }
            // Older observations have no capture attribution: Doom is assumed solo; Wumpa stays assisted.
            read(prefix + "doomspiral")?.let { improve(record.times, "solo.Doomspiral", it) }
            read(prefix + "wumpa")?.let { improve(record.times, "duo.Wumpa", it) }
            val timesPrefix = prefix + "times."
            for (timeKey in keys.filter { it.startsWith(timesPrefix) && it.endsWith("Millis") }) {
                val categoryKey = timeKey.removeSuffix("Millis")
                read(categoryKey)?.let { improve(record.times, categoryKey.removePrefix(timesPrefix), it) }
            }
        }
        biomeType = BiomePbType.entries.firstOrNull { it.name == properties.getProperty("pb.biomeType") } ?: BiomePbType.FULL_CLEAR
        fun loadPersonal(prefix: String, id: String) {
            fun store(category: String, time: Long?) {
                if (time != null) improve(personalBests.getOrPut(id) { linkedMapOf() }, category, time)
            }
            for (name in listOf("doomspiral", "wumpa")) {
                store("solo.$name", read(prefix + "solo.$name"))
                store("duo.$name", read(prefix + "duo.$name") ?: read(prefix + name))
            }
            for (biome in SafariBiome.entries) for (category in listOf("", "unique.", "uniqueParty.")) {
                val timeKey = category + playerKey(biome.label)
                store(timeKey, read(prefix + timeKey))
            }
        }
        loadPersonal("pb.", "")
        val owners = keys.asSequence().filter { it.startsWith("pb.player.") }
            .map { it.removePrefix("pb.player.").substringBefore('.') }.distinct()
        for (id in owners) HistoryAccountId.normalize(id)?.let { uuid ->
            loadPersonal("pb.player.$id.", uuid)
        }
    }
    @Synchronized fun save(properties: Properties) {
        partyBests.forEach { (key, value) ->
            val prefix = "pb.party.$key."
            properties.setProperty("${prefix}name", value.name)
            value.times.forEach { (category, time) -> properties.setProperty("${prefix}times.${category}Millis", time.toString()) }
        }
        personalBests.forEach { (uuid, times) ->
            val prefix = if (uuid.isEmpty()) "pb." else "pb.player.$uuid."
            times.forEach { (category, time) -> properties.setProperty("${prefix}${category}Millis", time.toString()) }
        }
        properties.setProperty("pb.biomeType", biomeType.name)
    }
    @Synchronized fun response(player: String, species: String, duo: Boolean = false): String {
        val formatted = time(species, biomeType, duo)?.let(::formatTime) ?: "Not recorded yet"
        val biome = SafariBiome.entries.any { it.label == species }
        val type = if (biome) " ${biomeType.label}" else if (duo) " Duo" else ""
        // In Unique mode the party's time for the biome rides along when there is one.
        val party = if (biome && biomeType == BiomePbType.UNIQUE) partyTime(species)?.let { " | Party PB: ${formatTime(it)}" } ?: "" else ""
        return "$player's $species$type PB: $formatted$party"
    }

    companion object {
        private const val MINIMUM = 25_000L
        private const val DOOMSPIRAL_MINIMUM = 31_000L
        private fun validTime(key: String, millis: Long): Boolean {
            val minimum = if (key.substringAfterLast('.').equals("Doomspiral", true)) DOOMSPIRAL_MINIMUM else MINIMUM
            return millis >= minimum
        }
        private fun isBoss(species: String) = species == "Doomspiral" || species == "Wumpa"
        internal fun bestPrefix(species: String, filter: PbBestCategory): String {
            val category = if (filter.label.isEmpty()) "" else " ${filter.label}"
            return "Player with Best $species$category PB: "
        }
    }
}

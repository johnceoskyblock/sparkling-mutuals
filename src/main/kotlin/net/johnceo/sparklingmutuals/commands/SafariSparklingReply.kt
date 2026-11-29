package net.johnceo.sparklingmutuals.commands

import net.johnceo.sparklingmutuals.api.SafariProfile
import net.johnceo.sparklingmutuals.history.RunHistory
import net.johnceo.sparklingmutuals.history.SafariSessionStats
import net.johnceo.sparklingmutuals.history.SparklingEntry
import net.johnceo.sparklingmutuals.history.SparklingLog

internal object SafariSparklingReply {
    private const val RATES_PREFIX = "Session sparklings: "
    private val captureCounts = Regex("""Total: (?:[0-9]+|N/A), Unique: [0-9]+, Duplicate: (?:[0-9]+|N/A)""", RegexOption.IGNORE_CASE)
    private val sessionRates = Regex("""$RATES_PREFIX[0-9]+(?: \([0-9]+\.[0-9] runs/sparkling\))?""", RegexOption.IGNORE_CASE)

    fun captures(ign: String, profile: SafariProfile): String =
        "$ign: Total: ${profile.totalCaptured ?: "N/A"}, Unique: ${profile.caught.size}, Duplicate: ${profile.duplicateSparklings ?: "N/A"}"

    fun matchesCaptures(ign: String, body: String) = body.substringBefore(": ").equals(ign, true) &&
        captureCounts.matches(body.substringAfter(": ", ""))

    private fun formatCritterCount(ign: String, critter: String, count: Int) =
        "$ign has caught $count ${if (count == 1) critter else "${critter}s"}"

    fun critterCount(ign: String, critter: String, history: List<SparklingEntry> = SparklingLog.entries): String {
        val count = history.count { it.critter.equals(critter, true) && SparklingLog.isPersonal(it, ign) }
        return formatCritterCount(ign, critter, count)
    }

    fun matchesCritterCount(ign: String, critter: String, body: String): Boolean {
        val prefix = "$ign has caught "
        if (!body.startsWith(prefix, true)) return false
        val count = body.substring(prefix.length).substringBefore(' ').toIntOrNull() ?: return false
        return count >= 0 && body.equals(formatCritterCount(ign, critter, count), true)
    }

    fun currentRates() = rates(RunHistory.currentSessionStats())

    fun rates(stats: SafariSessionStats): String = RATES_PREFIX + stats.sparklings +
        stats.formattedRunsPerSparkling?.let { " ($it runs/sparkling)" }.orEmpty()

    fun matchesRates(body: String): Boolean = sessionRates.matches(body)
}

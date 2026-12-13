package net.johnceo.sparklingmutuals.contest

import net.johnceo.sparklingmutuals.compat.*
import java.time.LocalTime
import java.time.Instant
import java.time.ZoneId
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import net.johnceo.sparklingmutuals.config.ContestConfig
import net.johnceo.sparklingmutuals.hud.BannerKind
import net.johnceo.sparklingmutuals.hud.SafariBanners
import net.johnceo.sparklingmutuals.hud.SkyblockSidebar
import net.johnceo.sparklingmutuals.party.PartyManager
import net.johnceo.sparklingmutuals.safari.SafariEntryPresence
import net.johnceo.sparklingmutuals.safari.SafariIsland
import net.johnceo.sparklingmutuals.safari.automation.SafariDowntime
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.PlayerInfo
import net.minecraft.world.level.GameType
import net.minecraft.client.resources.sounds.SimpleSoundInstance
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier

object ContestTracker {

    private const val FIRST_START_MINUTE = 15
    private const val WINDOW_SECONDS = 1200
    private const val END_GAP_SECONDS = 30
    private const val STALE_GUARD_SECONDS = 10
    private const val MAX_SOUND_COPIES = 20

    private val TIER_ROW = Regex("""^\s*([A-Za-z]+)\s+with\s+(\S+)""")

    private var selectedTicketMode = ContestConfig.ticketMode
    private val ticketNotices = ContestTicketState()

    private val downtime = ContestDowntimeState()
    private val waiting = linkedSetOf<String>()
    private val partyTickets = ContestPartyTickets()
    private var contestStartedAt = 0L

    fun bypassPartyContest() {
        if (contestWaiting().isNotEmpty()) clearPartyContest()
    }

    fun clearPartyContest() { waiting.clear() }
    fun confirmPartyTicket(id: String, receivedAt: Long) {
        if (receivedAt >= contestStartedAt) waiting.remove(id)
    }

    internal fun clearPartyTicketReports() = partyTickets.clear()

    internal fun recordPartyTicket(client: Minecraft, id: String, receivedAt: Long, teammates: Set<String>) {
        val self = client.player?.uuid?.toString() ?: return
        val window = absoluteWindow(java.time.LocalDateTime.now())
        val receivedWindow = absoluteWindow(Instant.ofEpochMilli(receivedAt).atZone(ZoneId.systemDefault()).toLocalDateTime())
        if (receivedWindow != window) return
        partyTickets.update(self, window, teammates)
        partyTickets.confirm(id, window, teammates)
    }

    private fun otherMembers(self: String) = PartyManager.withLocal(self).orEmpty()
        .map(SafariEntryPresence::normalize).filter { it != SafariEntryPresence.normalize(self) }

    fun contestWaiting(): List<String> {
        val self = Minecraft.getInstance().player?.uuid?.toString() ?: return emptyList()
        if (!ContestConfig.autoContestDowntime || (PartyManager.hasInfo && !PartyManager.isLeader(self)) || betweenContests() ||
            windowKey != absoluteWindow(java.time.LocalDateTime.now())) return emptyList()
        if (!PartyManager.hasInfo) return waiting.toList()
        val others = otherMembers(self)
        return waiting.filter { it in others }
    }

    private var tickCounter = 0
    private var windowKey = -1L
    private var secondsIntoWindow = 0
    private var complete = false
    private var completedWindow = -1L
    private var points = -1
    private var latestScore: Pair<String, Int>? = null
    private var previousWindowScore: Int? = null
    private var tier = ""
    private var scope: String? = null

    private val warnedMinutes = linkedSetOf<Int>()
    private data class Progress(val window: Long, val seconds: Int, val complete: Boolean,
        val completedWindow: Long, val points: Int, val tier: String, val warnings: Set<Int>, val ticketMode: Int, val latestScore: Pair<String, Int>?,
        val previousWindowScore: Int?)
    private val retained = mutableMapOf<String, Progress>()

    /** Completion and sidebar evidence belong to one player/profile, including while tracking is disabled. */
    fun selectScope(owner: String?, now: java.time.LocalDateTime = java.time.LocalDateTime.now()) {
        if (scope == owner) return
        val currentWindow = absoluteWindow(now)
        scope?.takeIf { windowKey == currentWindow }?.let {
            retained[it] = Progress(windowKey, secondsIntoWindow, complete, completedWindow, points, tier,
                warnedMinutes.toSet(), selectedTicketMode, latestScore, previousWindowScore)
        }
        retained.entries.removeIf { it.value.window != currentWindow }
        scope = owner
        complete = false; completedWindow = -1L; windowKey = -1L
        points = -1; tier = ""; latestScore = null; previousWindowScore = null; tickCounter = 0; warnedMinutes.clear()
        owner?.let(retained::get)?.let { saved ->
            windowKey = saved.window; secondsIntoWindow = saved.seconds
            complete = saved.complete; completedWindow = saved.completedWindow
            points = saved.points; tier = saved.tier; latestScore = saved.latestScore; warnedMinutes.addAll(saved.warnings)
            previousWindowScore = saved.previousWindowScore
            selectedTicketMode = saved.ticketMode
        }
    }

    fun onClientTick(client: Minecraft) {
        if (client.player == null || client.level == null) return

        if (++tickCounter < 10) return
        tickCounter = 0

        rollWindow()
        if (selectedTicketMode != ContestConfig.ticketMode) {
            selectedTicketMode = ContestConfig.ticketMode
            complete = false; completedWindow = -1L; warnedMinutes.clear()
        }
        val self = client.player!!.uuid.toString()
        val leader = PartyManager.isLeader(self)
        val others = otherMembers(self)
        val skyblock = SkyblockSidebar.inSkyblock(client)
        if ((PartyManager.hasInfo && !leader) || !ContestConfig.autoContestDowntime || betweenContests()) clearPartyContest()
        if (PartyManager.hasInfo) waiting.retainAll(others.toSet())
        if (downtime.poll(windowKey, secondsIntoWindow, ContestConfig.autoContestDowntime,
                skyblock, others.isNotEmpty(), leader)) {
            waiting.addAll(others)
            contestStartedAt = System.currentTimeMillis()
            PartyManager.sendPartyChat(client, "New Contest Started!")
        }
        if (skyblock) {
            if (!betweenContests()) readContestScore(client)
            announceTicket(client)
            if (PartyManager.hasInfo) {
                val teammates = others.toSet()
                val window = windowKey
                partyTickets.update(self, window, teammates)
                if (partyTickets.shouldAnnounce() && partyReadyInCanyon(client, window)) {
                    SafariBanners.fire(BannerKind.CONTEST_PARTY_READY,
                        visible = { partyReadyInCanyon(client, window) }, onStart = partyTickets::markShown)
                }
            }
        }
        if (ContestConfig.trackContest) maybeWarn(client)
    }

    private fun partyReadyInCanyon(client: Minecraft, window: Long): Boolean {
        val self = client.player?.uuid?.toString() ?: return false
        if (client.level == null || !PartyManager.hasInfo || betweenContests() || windowKey != window ||
            window != absoluteWindow(java.time.LocalDateTime.now()) || SafariIsland.onIsland ||
            !(SafariIsland.currentMode.equals("foraging_3", true) || SkyblockSidebar.areaName(client).equals("Torrhus Canyon", true))) return false
        return partyTickets.ready(window, otherMembers(self).toSet(), isComplete())
    }

    /** The contest window a time of day falls in. */
    fun windowAt(time: LocalTime): Long =
        (Math.floorMod(time.toSecondOfDay() - FIRST_START_MINUTE * 60, 86400) / WINDOW_SECONDS).toLong()

    internal fun rollWindow(time: java.time.LocalDateTime = java.time.LocalDateTime.now()) {
        val now = time.toLocalTime()
        val shifted = Math.floorMod(
            now.toSecondOfDay() - FIRST_START_MINUTE * 60,
            86400
        )
        val key = absoluteWindow(time)

        secondsIntoWindow = shifted % WINDOW_SECONDS

        if (key == windowKey) return

        val first = windowKey == -1L
        clearPartyContest()
        previousWindowScore = latestScore?.second.takeIf { key == windowKey + 1 }
        windowKey = key
        complete = false
        warnedMinutes.clear()
        points = -1
        latestScore = null
        tier = ""

        if (!first) {
            println("Sparkling Mutuals: Contest window rolled at $now")
        }
    }

    fun secondsToEnd(): Int =
        max(0, WINDOW_SECONDS - END_GAP_SECONDS - secondsIntoWindow)

    fun secondsToNextStart(): Int =
        WINDOW_SECONDS - secondsIntoWindow

    fun betweenContests(): Boolean =
        secondsToEnd() == 0

    private fun readContestScore(client: Minecraft) {
        val sidebar = freshScoreFrom(SkyblockSidebar.lines(client))
        val observation = sidebar ?: run {
            // Use the server's listed Tab entries in the same order as the overlay.
            val tab = client.connection?.listedOnlinePlayers.orEmpty()
                .sortedWith(compareBy<PlayerInfo> { it.gameMode == GameType.SPECTATOR }
                    .thenByDescending { it.tabListOrder }
                    .thenBy { it.team?.name.orEmpty() }
                    .thenBy(String.CASE_INSENSITIVE_ORDER) { it.profile.name })
                .map { it.tabListDisplayName?.string ?: it.profile.name }
            freshScoreFrom(tab)
        } ?: return
        observeScore(observation.first, observation.second)

        if (!complete && currentScoreQualifies(ContestConfig.firstClassTicket, secondsIntoWindow)) {
            complete = true
            completedWindow = windowKey
            val player = client.player ?: return
            SafariDowntime.ticketEarned(player.name.string)
            println("Sparkling Mutuals: Contest complete — ${observation.first} with ${observation.second}")
        }
    }
    private fun announceTicket(client: Minecraft) {
        if (!ContestConfig.announceTicket || !complete || completedWindow != windowKey || betweenContests()) return
        val player = client.player ?: return
        val firstClass = ContestConfig.firstClassTicket
        val key = "${player.uuid}.${ContestConfig.ticketMode}"
        val saved = ContestConfig.ticketAnnouncements
        if (saved[key] == windowKey) return
        val (currentTier, currentPoints) = latestScore ?: return
        if (ticketNotices.claim(player.uuid.toString(), windowKey, currentTier, secondsIntoWindow, firstClass, currentPoints) {
                PartyManager.sendPartyChat(client, ContestConfig.ticketMessage(firstClass))
            }) {
            saved.entries.removeIf { it.value < windowKey - 2 }
            saved[key] = windowKey
            runCatching { ContestConfig.save() }.onFailure {
                org.slf4j.LoggerFactory.getLogger("sparkling-mutuals/contest").warn("Could not save ticket announcement", it)
            }
        }
    }
    internal fun currentScoreQualifies(firstClass: Boolean, elapsed: Int): Boolean =
        elapsed >= STALE_GUARD_SECONDS && latestScore?.let { (bracket, score) ->
            ContestTicketState.earned(bracket, firstClass, score)
        } == true

    /** Keep peak evidence separate from the latest visible score. */
    internal fun observeScore(observedTier: String, observedPoints: Int): Boolean {
        if (observedPoints < 0) return false
        latestScore = observedTier to observedPoints
        if (observedPoints < points) return false
        tier = observedTier; points = observedPoints
        return true
    }

    private fun maybeWarn(client: Minecraft) {
        if (
            complete ||
            !ContestConfig.contestWarnEnabled ||
            betweenContests() ||
            !SkyblockSidebar.inSkyblock(client)
        ) {
            return
        }

        val remaining = secondsToEnd()
        val due = ContestConfig.warningMinutes().filter { remaining <= it * 60 && it !in warnedMinutes }
        if (due.isEmpty()) return
        warnedMinutes.addAll(due)
        // Banner warnings own their sound/title; the tracker still retains warning state.
        // SafariBanners samples the same configured thresholds once per contest.
    }

    private fun playSound(client: Minecraft) {
        val id = Identifier.tryParse(ContestConfig.contestSound.trim()) ?: return
        val sound = BuiltInRegistries.SOUND_EVENT
            .getOptional(id)
            .orElse(null)
            ?: run {
                println(
                    "Sparkling Mutuals: Unknown contest sound ${ContestConfig.contestSound}"
                )
                return
            }

        val wanted = max(0f, ContestConfig.contestSoundVolume / 100f)
        val copies = min(MAX_SOUND_COPIES, ceil(wanted.toDouble()).toInt())

        for (i in 0 until copies) {
            val gain = min(1f, wanted - i)

            client.soundManager.play(
                //? if >=26.4 {
                /*SimpleSoundInstance.forUI(net.minecraft.core.Holder.direct(sound), 1.0f, gain)
                *///? } else {
                SimpleSoundInstance.forUI(sound, 1.0f, gain)
                //? }
            )
        }
    }

    private fun showTitle(client: Minecraft, remaining: Int) {
        client.gui.smSetTimes(5, 60, 15)
        client.gui.smSetTitle(Component.literal("§c§lINCOMPLETE!"))
        client.gui.smSetSubtitle(
            Component.literal(
                "§e${formatRemaining(remaining)} left to reach ${if (ContestConfig.firstClassTicket) "Legendary" else "Uncommon"}"
            )
        )
    }

    /**
     * Completion belongs to the observed profile and contest window; ticket detection continues with the HUD off.
     */
    /** Warp cycles require only the Basic ticket, independently of the announcer's ticket mode. */
    fun hasUncommon(): Boolean = windowKey == absoluteWindow(java.time.LocalDateTime.now()) &&
        currentScoreQualifies(false, secondsIntoWindow)

    fun isComplete(): Boolean = selectedTicketMode == ContestConfig.ticketMode &&
        completeFor(complete, completedWindow, absoluteWindow(java.time.LocalDateTime.now()))
    fun completeFor(complete: Boolean, seenWindow: Long, currentWindow: Long) = complete && seenWindow == currentWindow

    /** The contest a completion belongs to, read together with it: unique across days, null while incomplete. */
    fun completedWindow(): Long? = if (isComplete()) completedWindow else null
    fun absoluteWindow(time: java.time.LocalDateTime): Long =
        Math.floorDiv(time.toEpochSecond(java.time.ZoneOffset.UTC) - FIRST_START_MINUTE * 60, WINDOW_SECONDS.toLong())

    fun currentTier(): String = tier
    fun hudTier(): String = latestScore?.first.orEmpty()

    fun currentPoints(): Int = points
    fun hudPoints(): Int = latestScore?.second ?: if (isActive()) 0 else -1
    internal fun rewardScoreObservation(expectedScope: String): Pair<Long,Int>? =
        if(scope.equals(expectedScope, ignoreCase = true) && windowKey==absoluteWindow(java.time.LocalDateTime.now()) && secondsIntoWindow>=STALE_GUARD_SECONDS && points>=50)
            windowKey to points else null

    fun isActive(): Boolean =
        windowKey != -1L && !betweenContests()

    fun secondsIntoWindow(): Int = secondsIntoWindow

    fun formatRemaining(seconds: Int): String =
        String.format("%d:%02d", seconds / 60, seconds % 60)

    internal fun freshScoreFrom(lines: List<String>): Pair<String, Int>? =
        scoreFrom(lines)?.takeUnless { latestScore == null && it.second == previousWindowScore && it.second > 0 }

    internal fun scoreFrom(lines: List<String>): Pair<String, Int>? =
        MiriaContestFilter.miriaLines(lines).firstNotNullOfOrNull { line ->
            val match = TIER_ROW.find(line) ?: return@firstNotNullOfOrNull null
            val bracket = match.groupValues[1]
            val score = parseInt(match.groupValues[2])
            if (isTierName(bracket) && score >= 0) bracket to score else null
        }

    private fun isTierName(word: String): Boolean {
        val upper = word.uppercase()
        return upper == "COMMON" || upper in ContestTicketState.earnedTiers
    }

    private fun parseInt(token: String): Int {
        var text = token.trim().lowercase().replace(",", "")

        val scale = when {
            text.endsWith("k") -> {
                text = text.dropLast(1)
                1000.0
            }
            text.endsWith("m") -> {
                text = text.dropLast(1)
                1_000_000.0
            }
            else -> 1.0
        }

        return try {
            round(text.toDouble() * scale).toInt()
        } catch (_: NumberFormatException) {
            -1
        }
    }
}

package net.johnceo.sparklingmutuals.safari.completion

import java.util.concurrent.CompletableFuture
import net.johnceo.sparklingmutuals.api.ApiFailure
import net.johnceo.sparklingmutuals.api.ApiFailureKind
import net.johnceo.sparklingmutuals.api.HypixelApi
import net.johnceo.sparklingmutuals.config.ConfigManager
import net.johnceo.sparklingmutuals.history.HistoryAccountId
import net.johnceo.sparklingmutuals.party.PartyManager
import net.minecraft.client.Minecraft
import org.slf4j.LoggerFactory

/** Bind online players immediately and finish resolving old name-only records off the client thread. */
internal object PersonalBestPlayers {
    private val logger = LoggerFactory.getLogger("sparkling-mutuals/personal-bests")
    private var lookupRunning = false
    private var nextLookup = 0L
    private var savePending = false
    private var nextSave = 0L

    fun tick(client: Minecraft) {
        val bests = ConfigManager.personalBests
        val now = System.currentTimeMillis()
        val local = HistoryAccountId.active(client)
        if (local != null) {
            if (bests.usePlayer(local, client.user.name, ConfigManager.historyOwnerUuid)) savePending = true
            if (PartyManager.hasInfo) {
                val members = PartyManager.getMembers().toSet()
                val online = client.connection?.onlinePlayers.orEmpty()
                    .filter { it.profile.id.toString() in members }
                    .associate { it.profile.id.toString() to it.profile.name }
                if (bests.rememberParty(online)) savePending = true
            }
        }
        if (savePending && now >= nextSave) {
            runCatching { ConfigManager.savePersonalBests() }
                .onSuccess { savePending = false }
                .onFailure {
                    nextSave = now + 60_000
                    logger.warn("Could not save migrated personal bests", it)
                }
        }
        if (lookupRunning || now < nextLookup) return
        nextLookup = now + 60_000
        val names = bests.pendingPlayerNames().take(32)
        if (names.isEmpty()) return
        val revision = bests.loadRevision
        lookupRunning = true
        CompletableFuture.supplyAsync { resolve(names, HypixelApi::getPlayerUuid) }.whenComplete { results, error ->
            client.execute {
                lookupRunning = false
                nextLookup = System.currentTimeMillis() + 60_000
                if (error != null || bests.loadRevision != revision) return@execute
                results.forEach { (name, uuid) ->
                    if (bests.resolvePlayer(name, uuid)) savePending = true
                }
            }
        }
    }

    /** Null is returned only for a definitive unknown IGN. An outage leaves pending records intact. */
    internal fun resolve(names: List<String>, lookup: (String) -> String): Map<String, String?> = buildMap {
        for (name in names) {
            try {
                val uuid = HistoryAccountId.normalize(lookup(name)) ?: break
                put(name, uuid)
            } catch (failure: ApiFailure) {
                if (failure.kind != ApiFailureKind.PLAYER_NOT_FOUND) break
                put(name, null)
            } catch (_: Exception) {
                break
            }
        }
    }
}

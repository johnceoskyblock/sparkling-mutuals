package net.johnceo.sparklingmutuals.commands

import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents
import net.johnceo.sparklingmutuals.LocalChat
import net.johnceo.sparklingmutuals.api.ApiProvider
import net.johnceo.sparklingmutuals.api.HypixelApi
import net.johnceo.sparklingmutuals.config.BiomeObjectiveConfig
import net.johnceo.sparklingmutuals.config.ConfigManager
import net.johnceo.sparklingmutuals.config.SafariEspConfig
import net.johnceo.sparklingmutuals.history.HistoryAccountId
import net.johnceo.sparklingmutuals.party.PartyManager
import net.johnceo.sparklingmutuals.safari.SafariAssist
import net.johnceo.sparklingmutuals.safari.SafariMode
import net.johnceo.sparklingmutuals.safari.SafariRun
import net.johnceo.sparklingmutuals.safari.SafariTracking
import net.johnceo.sparklingmutuals.safari.completion.SafariFullClear
import net.minecraft.client.Minecraft

object PartyCommands {
    private data class Pending(val request: PartyRequest, val roster: List<String>, val election: ResponderElection, val chatCursor: Long,
        val mode: SafariMode = SafariFullClear.mode, val run: SafariRun? = null, val world: Any? = null,
        val provider: ApiProvider = HypixelApi.provider,
        var task: Future<*>? = null, var chunks: List<String>? = null)
    private val pending = mutableMapOf<String, Pending>()
    private val recent = mutableMapOf<String, Long>()
    private val requests = mutableMapOf<String, PartyRequest>()
    private val history = PartyResponseHistory()
    private data class QueuedReply(val token: String, val body: String, val roster: List<String>, val mode: SafariMode,
        val cursor: Long, val part: Int, val command: PartyCommand, val run: SafariRun?, val world: Any?, val provider: ApiProvider)
    private val replies = ArrayDeque<QueuedReply>()
    private var sentReplyAt = 0L
    private val executor = Executors.newSingleThreadExecutor { Thread(it, "Sparkling Mutuals lookups").apply { isDaemon = true } }

    fun register() {
        // React to the server echo only: /pc and /p chat work without double-processing local messages.
        ClientReceiveMessageEvents.GAME.register { message, overlay ->
            if (!overlay) Minecraft.getInstance().execute { receive(message.string) }
        }
    }

    private fun receive(text: String) {
        if (HotspotToggle.fromParty(text) { message -> Minecraft.getInstance().player?.sendSystemMessage(message) }) return
        val chat = PartyChat.parse(text) ?: return
        val client = Minecraft.getInstance()
        PartyCommand.requestedMode(chat.body)?.let { mode ->
            SafariFullClear.select(mode)
            SafariFullClear.modeLines().forEach { client.player?.sendSystemMessage(LocalChat.component(it)) }
            return
        }
        PartyCommand.requestedSparklingCheck(chat.body)?.let { (target, enabled) ->
            val postClear = target == PartyCommand.POST_CLEAR_CHECKS
            val label = if (postClear) "Sparkling checks after biome completion" else "$target Sparkling check"
            fun set(value: Boolean) = if (postClear) SafariEspConfig.setRemainingChecks(value)
                else BiomeObjectiveConfig.setCheck(target, value)
            if (set(enabled)) {
                try {
                    ConfigManager.saveSettings()
                } catch (error: IOException) {
                    set(!enabled)
                    org.slf4j.LoggerFactory.getLogger(PartyCommands::class.java).warn("Could not save $label", error)
                    client.player?.sendSystemMessage(LocalChat.component("[SM] Could not save the setting."))
                    return
                }
            }
            val state = if (enabled) "on" else "off"
            client.player?.sendSystemMessage(LocalChat.component("[SM] $label $state in Unique mode."))
            return
        }
        if (!ConfigManager.partyCommandsEnabled) return
        val now = System.currentTimeMillis()
        val senderUuid = client.connection?.getPlayerInfoIgnoreCase(chat.sender)?.profile?.id?.toString()
        history.record(chat.body, senderUuid, chat.sender)
        // Keep actual result bodies; a different result for the same command cannot cancel ours.
        val parsed = PartyCommand.fromChat(text) ?: return
        val responderCommand = parsed.command.forResponder(client.player?.name?.string ?: return)
        val request = parsed.copy(command = if (responderCommand.kind == PartyCommandKind.MISSING_RUN && responderCommand.biome == null)
            responderCommand.copy(biome = SafariTracking.ledger.current?.biomeAtThirtySeconds ?: return) else responderCommand)
        if (!request.command.allowed() || !request.command.answerable()) return
        // Bind run-scoped commands to the run they were asked in; every later stage rechecks it.
        val run = SafariTracking.ledger.current
        val world = client.level
        if (!stillFor(request.command, run, world)) return
        val provider = HypixelApi.provider
        val chatCursor = history.cursor
        if (now - (recent[request.token] ?: 0) < 10_000) return
        recent[request.token] = now
        requests[request.token] = request
        pending.remove(request.token)?.task?.cancel(false)
        val connection = client.connection ?: return
        val mode = SafariFullClear.mode
        PartyManager.withPartyInfo {
            if (client.connection !== connection || !ConfigManager.partyCommandsEnabled ||
                requests[request.token] !== request || mode != SafariFullClear.mode || !stillFor(request.command, run, world) ||
                !stillUsing(request.command, provider)) return@withPartyInfo
            val local = client.player?.uuid?.toString() ?: return@withPartyInfo
            val roster = PartyManager.withLocal(local)?.toList() ?: return@withPartyInfo
            if (request.command.kind == PartyCommandKind.MUTUALS) SafariLookup.selectParty(roster.toSet(), provider)
            pending[request.token] = Pending(request, roster, ResponderElection(local, roster, now), chatCursor, mode, run, world, provider)
        }
    }

    private fun stillFor(command: PartyCommand, run: SafariRun?, world: Any?) =
        (!command.requiresHistoryAccount || HistoryAccountId.selected(Minecraft.getInstance()) != null) &&
            SafariMissingReply.holds(command, run, SafariTracking.ledger.current, SafariAssist.inSafari,
            world, Minecraft.getInstance().level)

    private fun stillUsing(command: PartyCommand, provider: ApiProvider) =
        !command.requiresApiKey || provider == HypixelApi.provider

    private fun sameParty(client: Minecraft, roster: List<String>) =
        client.player?.uuid?.toString()?.let(PartyManager::withLocal) == roster.toSet()

    fun onClientTick(client: Minecraft) {
        val player = client.player
        if (player == null || client.connection == null) { reset(); return }
        val localName = player.name.string
        if (!ConfigManager.partyCommandsEnabled) { cancelPending(); return }
        val now = System.currentTimeMillis()
        if (replies.isNotEmpty()) {
            val reply = replies.first()
            if (reply.mode != SafariFullClear.mode || !stillFor(reply.command, reply.run, reply.world) || !stillUsing(reply.command, reply.provider) ||
                !sameParty(client, reply.roster) ||
                history.otherHelpResponder(reply.command, reply.cursor, reply.roster, localName) ||
                history.alreadyAnswered(reply.command, reply.body, reply.cursor, reply.roster)) replies.removeFirst()
            else if (reply.part == 0 || now - sentReplyAt >= 1500) {
                replies.removeFirst()
                PartyManager.sendPartyChat(client, "${reply.body}")
                sentReplyAt = now
            }
        }
        recent.entries.removeIf { now - it.value > 40_000 && it.key !in pending }
        requests.keys.retainAll(recent.keys)
        val iterator = pending.entries.iterator()
        while (iterator.hasNext()) {
            val (token, state) = iterator.next()
            if (state.mode != SafariFullClear.mode || !state.request.command.allowed() || !stillFor(state.request.command, state.run, state.world) ||
                !stillUsing(state.request.command, state.provider) ||
                state.election.expired(now) || !sameParty(client, state.roster) ||
                history.otherHelpResponder(state.request.command, state.chatCursor, state.roster, localName)) {
                state.task?.cancel(false)
                iterator.remove(); continue
            }
            val chunks = state.chunks
            if (chunks != null && state.election.canPublish(now)) {
                chunks.forEachIndexed { part, body ->
                    if (!history.alreadyAnswered(state.request.command, body, state.chatCursor, state.roster))
                        replies.addLast(QueuedReply(token, body, state.roster, state.mode, state.chatCursor, part, state.request.command, state.run, state.world, state.provider))
                }
                iterator.remove()
            } else if (state.election.shouldStartLookup(now)) {
                val connection = client.connection
                val key = state.provider.key
                // Run and history commands read client-thread state before any lookup work.
                val localReply = when {
                    state.request.command.kind == PartyCommandKind.MISSING_RUN -> SafariMissingReply.current(state.request.command.biome, state.run)
                    state.request.command.isSince -> SafariSinceReply.current(state.request.command)
                    state.request.command.kind == PartyCommandKind.DYE -> state.request.command.dyeResult(net.johnceo.sparklingmutuals.history.Achievements.emeraldDyes)
                    state.request.command.kind == PartyCommandKind.PROFIT -> SafariProfitReply.current(state.request.command.profitPeriod)
                    state.request.command.kind == PartyCommandKind.RATES -> SafariSparklingReply.currentRates()
                    state.request.command.kind == PartyCommandKind.SPARKLING_CRITTER -> state.request.command.sparklingCritterResult()
                    state.request.command.encounter != null -> state.request.command.encounterResult()
                    else -> null
                }
                state.task = executor.submit {
                    // Network calls stay off the client thread; the shared cache is key-scoped.
                    val result = PartyLookupResult.fetch(state.request.command, key) {
                        localReply ?: SafariLookup.run(state.request.command, state.roster, localName)
                    }
                    client.execute {
                        if (pending[token] === state &&
                            client.connection === connection && ConfigManager.partyCommandsEnabled && state.mode == SafariFullClear.mode && state.request.command.allowed() &&
                            stillFor(state.request.command, state.run, state.world) && stillUsing(state.request.command, state.provider) && sameParty(client, state.roster)) {
                            if (result.successful) {
                                state.chunks = PartyReplyChunks.split(result.partyMessage!!)
                                state.election.lookupReady(System.currentTimeMillis())
                            } else {
                                pending.remove(token)
                                // Commands are one-shot: report failure locally and wait for a new request.
                                client.player?.sendSystemMessage(LocalChat.component(result.text))
                            }
                        }
                    }
                }
            }
        }
    }

    private fun cancelPending() {
        pending.values.forEach { it.task?.cancel(false) }
        pending.clear()
        replies.clear()
    }
    fun reset() { cancelPending(); recent.clear(); requests.clear(); history.clear(); sentReplyAt = 0 }
}

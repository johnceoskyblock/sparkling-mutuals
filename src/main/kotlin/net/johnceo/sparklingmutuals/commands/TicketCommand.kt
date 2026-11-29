package net.johnceo.sparklingmutuals.commands

import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.builder.RequiredArgumentBuilder
import java.util.concurrent.Executors
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource
import net.johnceo.sparklingmutuals.LocalChat
import net.johnceo.sparklingmutuals.api.ApiFailure
import net.johnceo.sparklingmutuals.api.HypixelApi
import net.minecraft.client.Minecraft

/** Local counterpart to !ticket; shares its profile lookup and result formatting. */
object TicketCommand {
    private val executor = Executors.newSingleThreadExecutor {
        Thread(it, "Sparkling Mutuals /ticket").apply { isDaemon = true }
    }

    internal fun request(name: String?, self: String) = PartyCommand(PartyCommandKind.TICKETS, name ?: self)

    internal fun <S> command(lookup: (S, String?) -> Int): LiteralArgumentBuilder<S> =
        LiteralArgumentBuilder.literal<S>("ticket")
            .executes { lookup(it.source, null) }
            .then(RequiredArgumentBuilder.argument<S, String>("player", StringArgumentType.word())
                .executes { lookup(it.source, StringArgumentType.getString(it, "player")) })

    fun command() = command<FabricClientCommandSource> { source, name ->
        val client = Minecraft.getInstance()
        val player = client.player
        if (player == null) 0 else {
            val connection = client.connection
            val provider = HypixelApi.provider
            val request = request(name, player.name.string)
            source.sendFeedback(LocalChat.component("[SM] Looking up tickets for ${request.ign}..."))
            executor.submit {
                val result = runCatching { SafariLookup.run(request, emptyList()) }
                client.execute {
                    if (client.player === player && client.connection === connection && HypixelApi.provider == provider) {
                        result.onSuccess { source.sendFeedback(LocalChat.component("[SM] $it")) }
                            .onFailure {
                                source.sendError(LocalChat.component("[SM] " + request.failureResult(
                                    (it as? ApiFailure)?.message ?: "Lookup failed. Try again.")))
                            }
                    }
                }
            }
            1
        }
    }
}
